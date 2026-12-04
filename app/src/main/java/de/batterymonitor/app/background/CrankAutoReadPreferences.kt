package de.batterymonitor.app.background

import android.content.Context
import android.content.SharedPreferences
import de.batterymonitor.app.StoredHistoryPoint
import de.batterymonitor.app.ble.BROADCAST_INDICATOR_MS
import de.batterymonitor.app.protocol.ReAdvertisement
import kotlin.math.roundToInt

internal const val CRANK_LEASE_MS = 90_000L

/** Compare the saved start register, NOT live charging status or live voltage. */
internal fun crankSignature(voltage: Float, rating: Int): String? {
    if (!voltage.isFinite() || voltage <= 0f || voltage > 20f || rating !in 0..15) return null
    return "${(voltage * 100f).roundToInt()}:$rating"
}

internal fun isNewCrankEvidence(previous: String?, observed: String?): Boolean =
    observed != null && observed != previous

internal fun historyStartSignature(start: StoredHistoryPoint): String =
    "${start.generation}:${start.timeMillis}:${start.rawValue}"

/** A queued observation is acknowledged only by the E6 attempt that consumed it. */
internal data class CrankReadQueue(
    val revision: Long = 0L,
    val pending: Boolean = false,
    val lastAttemptMillis: Long = 0L,
    val leaseId: Long = 0L,
    val leaseUntilMillis: Long = 0L,
) {
    fun enqueue() = copy(revision = revision + 1, pending = true)

    fun active(nowMillis: Long): Boolean =
        leaseId > 0L && leaseUntilMillis - nowMillis in 1L..CRANK_LEASE_MS

    /** Retry on the next fresh advertisement, not on a fixed timer or a cached packet. */
    fun reserve(nowMillis: Long, observedAtMillis: Long): CrankReadQueue? {
        if (!pending || active(nowMillis) || observedAtMillis <= lastAttemptMillis ||
            observedAtMillis <= 0L || nowMillis - observedAtMillis !in 0L..BROADCAST_INDICATOR_MS) return null
        return copy(leaseId = leaseId + 1, leaseUntilMillis = nowMillis + CRANK_LEASE_MS,
            lastAttemptMillis = nowMillis)
    }

    fun release(id: Long, nowMillis: Long) = if (leaseId == id && leaseUntilMillis > 0L)
        copy(leaseUntilMillis = 0L, lastAttemptMillis = maxOf(lastAttemptMillis, nowMillis))
        else this

    fun acknowledge(attemptRevision: Long) =
        if (revision == attemptRevision) copy(pending = false) else this
}

internal object CrankAutoReadPreferences {
    private const val OBSERVED = "crank_auto_observed_at"
    private const val SIGNATURE = "crank_auto_start_signature"
    private const val HISTORY_START = "crank_auto_history_start"
    private const val PENDING = "crank_auto_pending"
    private const val REVISION = "crank_auto_revision"
    private const val LAST_ATTEMPT = "crank_auto_last_attempt"
    private const val LEASE_ID = "crank_auto_lease_id"
    private const val LEASE_UNTIL = "crank_auto_lease_until"

    private fun queue(p: SharedPreferences): CrankReadQueue {
        val revision = p.getLong(REVISION, 0L)
        // Do not carry over an old status-4-only pending flag after upgrade.
        return CrankReadQueue(revision, revision > 0L && p.getBoolean(PENDING, false),
            p.getLong(LAST_ATTEMPT, 0L), p.getLong(LEASE_ID, 0L), p.getLong(LEASE_UNTIL, 0L))
    }

    private fun SharedPreferences.Editor.write(q: CrankReadQueue) = putLong(REVISION, q.revision)
        .putBoolean(PENDING, q.pending).putLong(LAST_ATTEMPT, q.lastAttemptMillis)
        .putLong(LEASE_ID, q.leaseId).putLong(LEASE_UNTIL, q.leaseUntilMillis)

    @Synchronized
    fun observe(context: Context, address: String, adv: ReAdvertisement, receivedAtMillis: Long): Boolean {
        if (receivedAtMillis <= 0L || System.currentTimeMillis() - receivedAtMillis !in 0L..30_000L) return false
        val p = BackgroundScanReceiver.devicePreferences(context, address)
        if (receivedAtMillis <= p.getLong(OBSERVED, 0L)) return false
        val signature = crankSignature(adv.savedCrankVoltage, adv.crankStatus)
        val changed = isNewCrankEvidence(p.getString(SIGNATURE, null), signature)
        val editor = p.edit().putLong(OBSERVED, receivedAtMillis)
        // The first valid saved value is one catch-up opportunity, not proof of a new engine start.
        if (changed) editor.putString(SIGNATURE, signature).write(queue(p).enqueue())
        editor.apply()
        return changed
    }

    @Synchronized
    fun observeHistoryStart(context: Context, address: String, start: StoredHistoryPoint) {
        if (start.eventType != 2 || !start.deviceAddress.equals(address, true)) return
        val p = BackgroundScanReceiver.devicePreferences(context, address)
        val signature = historyStartSignature(start)
        if (!isNewCrankEvidence(p.getString(HISTORY_START, null), signature)) return
        p.edit().putString(HISTORY_START, signature).write(queue(p).enqueue()).apply()
    }

    @Synchronized
    fun isPending(context: Context, address: String): Boolean =
        queue(BackgroundScanReceiver.devicePreferences(context, address)).pending

    @Synchronized
    fun isActive(context: Context, address: String): Boolean =
        queue(BackgroundScanReceiver.devicePreferences(context, address)).active(System.currentTimeMillis())

    @Synchronized
    fun reserve(context: Context, address: String): Long? {
        val p = BackgroundScanReceiver.devicePreferences(context, address)
        val next = queue(p).reserve(System.currentTimeMillis(), p.getLong(OBSERVED, 0L)) ?: return null
        return next.leaseId.takeIf { p.edit().write(next).commit() }
    }

    @Synchronized
    fun ownsReservation(context: Context, address: String, id: Long): Boolean {
        val q = queue(BackgroundScanReceiver.devicePreferences(context, address))
        return q.leaseId == id && q.active(System.currentTimeMillis())
    }

    @Synchronized
    fun release(context: Context, address: String, id: Long) {
        val p = BackgroundScanReceiver.devicePreferences(context, address)
        val q = queue(p)
        if (q.leaseId == id) p.edit().write(q.release(id, System.currentTimeMillis())).apply()
    }

    /** Called at the actual E6 request, including requests sharing a History GATT session. */
    @Synchronized
    fun beginRead(context: Context, address: String): Long? {
        val p = BackgroundScanReceiver.devicePreferences(context, address)
        val q = queue(p)
        if (!q.pending) return null
        p.edit().write(q.copy(lastAttemptMillis = System.currentTimeMillis())).apply()
        return q.revision
    }

    /** Only a durable complete curve or a normal connected zero-byte completion resolves the observation. */
    @Synchronized
    fun completeRead(context: Context, address: String, revision: Long?) {
        if (revision == null) return
        val p = BackgroundScanReceiver.devicePreferences(context, address)
        val q = queue(p)
        if (q.pending && q.revision == revision) p.edit().write(q.acknowledge(revision)).commit()
    }
}
