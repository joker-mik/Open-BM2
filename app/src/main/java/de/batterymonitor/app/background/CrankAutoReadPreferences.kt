package de.batterymonitor.app.background

import android.content.Context
import android.content.SharedPreferences
import de.batterymonitor.app.HistorySyncMode
import de.batterymonitor.app.ble.BROADCAST_INDICATOR_MS
import de.batterymonitor.app.protocol.ReAdvertisement

internal const val CRANK_LEASE_MS = 90_000L

/** Exactly one automatic E6 observation per detected charging phase.
 * A later E3 slot or changing saved start value must not re-arm it. */
internal data class CrankReadQueue(
    val revision: Long = 0L,
    val pending: Boolean = false,
    val lastAttemptMillis: Long = 0L,
    val leaseId: Long = 0L,
    val leaseUntilMillis: Long = 0L,
    val charging: Boolean? = null,
) {
    fun observeStatus(status: Int, mode: HistorySyncMode = HistorySyncMode.CHARGING): CrankReadQueue = when {
        mode != HistorySyncMode.CHARGING -> copy(charging = null, pending = false)
        status !in 1..4 -> this
        status == 4 && charging != true ->
            copy(charging = true, revision = revision + 1, pending = true, lastAttemptMillis = 0L)
        status == 4 -> this
        else -> copy(charging = false, pending = false)
    }

    fun active(nowMillis: Long): Boolean =
        leaseId > 0L && leaseUntilMillis - nowMillis in 1L..CRANK_LEASE_MS

    /** Retry only during the same charging phase on a new fresh broadcast. */
    fun reserve(nowMillis: Long, observedAtMillis: Long): CrankReadQueue? {
        if (charging != true || !pending || active(nowMillis) || observedAtMillis <= lastAttemptMillis ||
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
    // New keys deliberately discard the previous signature/history-based queue.
    private const val OBSERVED = "crank_charge_observed_at"
    private const val ADV_OBSERVED = "crank_charge_adv_at"
    private const val CHARGING = "crank_charge_status"
    private const val PENDING = "crank_charge_pending"
    private const val REVISION = "crank_charge_revision"
    private const val LAST_ATTEMPT = "crank_charge_last_attempt"
    private const val LEASE_ID = "crank_charge_lease_id"
    private const val LEASE_UNTIL = "crank_charge_lease_until"

    private fun prefs(context: Context, address: String) = BackgroundScanReceiver.devicePreferences(context, address)

    private fun queue(p: SharedPreferences): CrankReadQueue = CrankReadQueue(
        p.getLong(REVISION, 0L), p.getBoolean(PENDING, false),
        p.getLong(LAST_ATTEMPT, 0L), p.getLong(LEASE_ID, 0L), p.getLong(LEASE_UNTIL, 0L),
        p.getInt(CHARGING, -1).let { if (it < 0) null else it == 1 },
    )

    private fun SharedPreferences.Editor.write(q: CrankReadQueue) = putLong(REVISION, q.revision)
        .putBoolean(PENDING, q.pending).putLong(LAST_ATTEMPT, q.lastAttemptMillis)
        .putLong(LEASE_ID, q.leaseId).putLong(LEASE_UNTIL, q.leaseUntilMillis)
        .putInt(CHARGING, when (q.charging) { true -> 1; false -> 0; null -> -1 })

    private fun motorStartMode(context: Context) =
        HistorySyncPreferences.configuration(context).mode == HistorySyncMode.CHARGING

    @Synchronized
    fun resetForModeChange(context: Context, address: String) {
        val p = prefs(context, address)
        val old = queue(p)
        p.edit().write(old.copy(pending = false, charging = null, lastAttemptMillis = 0L))
            .remove(OBSERVED).remove(ADV_OBSERVED).apply()
    }

    @Synchronized
    fun observe(context: Context, address: String, adv: ReAdvertisement, receivedAtMillis: Long) {
        observeStatus(context, address, adv.status, receivedAtMillis, advertisement = true)
    }

    /** F5 may also see the end of a charge phase while advertising is suspended. */
    @Synchronized
    fun observeStatus(context: Context, address: String, status: Int, at: Long, advertisement: Boolean = false) {
        if (status !in 1..4 || at <= 0L || System.currentTimeMillis() - at !in 0L..30_000L) return
        val p = prefs(context, address)
        val old = queue(p)
        val mode = HistorySyncPreferences.configuration(context).mode
        val editor = p.edit()
        if (mode != HistorySyncMode.CHARGING) {
            val cleared = old.observeStatus(status, mode)
            if (cleared != old) editor.write(cleared).apply()
            return
        }
        if (advertisement && at > p.getLong(ADV_OBSERVED, 0L)) {
            editor.putLong(ADV_OBSERVED, if (status == 4) at else 0L)
        }
        if (at > p.getLong(OBSERVED, 0L)) {
            editor.putLong(OBSERVED, at).write(old.observeStatus(status))
        }
        editor.apply()
    }

    @Synchronized
    fun isPending(context: Context, address: String): Boolean =
        motorStartMode(context) && queue(prefs(context, address)).let { it.pending && it.charging == true }

    @Synchronized
    fun isActive(context: Context, address: String): Boolean =
        queue(prefs(context, address)).active(System.currentTimeMillis())

    @Synchronized
    fun reserve(context: Context, address: String): Long? {
        if (!motorStartMode(context)) return null
        val p = prefs(context, address)
        val next = queue(p).reserve(System.currentTimeMillis(), p.getLong(ADV_OBSERVED, 0L)) ?: return null
        return next.leaseId.takeIf { p.edit().write(next).commit() }
    }

    @Synchronized
    fun ownsReservation(context: Context, address: String, id: Long): Boolean {
        val q = queue(prefs(context, address))
        return motorStartMode(context) && q.leaseId == id && q.active(System.currentTimeMillis()) && q.pending && q.charging == true
    }

    @Synchronized
    fun release(context: Context, address: String, id: Long) {
        val p = prefs(context, address)
        val q = queue(p)
        if (q.leaseId == id) p.edit().write(q.release(id, System.currentTimeMillis())).apply()
    }

    /** Called at the actual E6 request, including requests sharing a History GATT session. */
    @Synchronized
    fun beginRead(context: Context, address: String): Long? {
        if (!motorStartMode(context)) return null
        val p = prefs(context, address)
        val q = queue(p)
        if (!q.pending || q.charging != true) return null
        p.edit().write(q.copy(lastAttemptMillis = System.currentTimeMillis())).apply()
        return q.revision
    }

    /** A locally saved curve or a normal connected zero-byte completion resolves the phase. */
    @Synchronized
    fun completeRead(context: Context, address: String, revision: Long?) {
        if (revision == null) return
        val p = prefs(context, address)
        val q = queue(p)
        if (q.pending && q.revision == revision) p.edit().write(q.acknowledge(revision)).commit()
    }
}
