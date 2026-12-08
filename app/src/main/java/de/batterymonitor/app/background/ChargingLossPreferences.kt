package de.batterymonitor.app.background

import android.content.Context
import android.content.SharedPreferences
import de.batterymonitor.app.ble.BROADCAST_INDICATOR_MS

internal const val CHARGING_LOSS_WAIT_MS = 30_000L

/** A rising charging observation arms the next falling edge; cold noncharging never arms it. */
internal data class ChargingLossState(
    val lastStatus: Int = 0,
    val lastObservedAt: Long = 0L,
    val pendingSince: Long = 0L,
    val attempted: Boolean = false,
) {
    fun observe(status: Int, at: Long, enabled: Boolean): ChargingLossState {
        val prior = if (enabled) this else clear()
        if (status !in 1..4 || at <= 0L || at <= prior.lastObservedAt) return prior
        val since = when {
            !enabled || status == 4 -> 0L
            prior.lastStatus == 4 -> at
            else -> prior.pendingSince
        }
        return prior.copy(lastStatus = status, lastObservedAt = at, pendingSince = since,
            attempted = if (since != prior.pendingSince) false else prior.attempted)
    }

    fun due(at: Long): Boolean =
        pendingSince > 0L && lastStatus in 1..3 && at - pendingSince >= CHARGING_LOSS_WAIT_MS

    fun canOpenGatt(now: Long): Boolean = !attempted && due(now) &&
        now - lastObservedAt in 0L..BROADCAST_INDICATOR_MS

    fun clear() = copy(pendingSince = 0L, attempted = false)
}

/** Shared per-device edge state across passive scans, UI, background jobs and F5. */
internal object ChargingLossPreferences {
    private const val STATUS = "charging_loss_status"
    private const val OBSERVED = "charging_loss_observed"
    private const val PENDING = "charging_loss_since"
    private const val ATTEMPTED = "charging_loss_attempted"

    private fun prefs(context: Context, address: String) = BackgroundScanReceiver.devicePreferences(context, address)

    private fun read(p: SharedPreferences) = ChargingLossState(p.getInt(STATUS, 0),
        p.getLong(OBSERVED, 0L), p.getLong(PENDING, 0L), p.getBoolean(ATTEMPTED, false))

    private fun write(p: SharedPreferences, s: ChargingLossState) {
        p.edit().putInt(STATUS, s.lastStatus).putLong(OBSERVED, s.lastObservedAt)
            .putLong(PENDING, s.pendingSince).putBoolean(ATTEMPTED, s.attempted).apply()
    }

    @Synchronized
    fun observe(context: Context, address: String, status: Int, at: Long): ChargingLossState {
        val p = prefs(context, address)
        val old = read(p)
        if (System.currentTimeMillis() - at !in 0L..30_000L) return old
        val next = old.observe(status, at, NotificationSettings.load(context).insufficientChargingEnabled)
        if (next != old) write(p, next)
        return next
    }

    @Synchronized
    fun canOpenGatt(context: Context, address: String, now: Long = System.currentTimeMillis()): Boolean =
        NotificationSettings.load(context).insufficientChargingEnabled &&
            read(prefs(context, address)).canOpenGatt(now)

    /** At most one dedicated GATT attempt per observed falling edge. A fresh F5
     * from an existing connection can still resolve the pending check if it failed. */
    @Synchronized
    fun claim(context: Context, address: String): Long? {
        val now = System.currentTimeMillis()
        if (!canOpenGatt(context, address, now)) return null
        val p = prefs(context, address)
        write(p, read(p).copy(attempted = true))
        return now
    }

    @Synchronized
    fun consume(context: Context, address: String, since: Long): Boolean {
        val p = prefs(context, address)
        val s = read(p)
        if (since <= 0L || s.pendingSince != since) return false
        write(p, s.clear())
        return true
    }

    @Synchronized
    fun clearPending(context: Context, address: String) {
        val p = prefs(context, address)
        write(p, read(p).clear())
    }
}
