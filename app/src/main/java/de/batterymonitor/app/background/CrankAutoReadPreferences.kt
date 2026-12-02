package de.batterymonitor.app.background

import android.content.Context

/** BM2 status 4 is a charging indication, not guaranteed proof of engine running. */
internal fun chargingEdge(previousCharging: Boolean?, status: Int): Boolean =
    status == 4 && previousCharging != true

internal object CrankAutoReadPreferences {
    private const val OBSERVED = "crank_auto_observed_at"
    private const val SEEN = "crank_auto_seen"
    private const val CHARGING = "crank_auto_charging"
    private const val PENDING = "crank_auto_pending"

    @Synchronized
    fun observe(context: Context, address: String, status: Int, receivedAtMillis: Long): Boolean {
        if (receivedAtMillis <= 0L || System.currentTimeMillis() - receivedAtMillis !in 0L..30_000L) return false
        val p = BackgroundScanReceiver.devicePreferences(context, address)
        if (receivedAtMillis <= p.getLong(OBSERVED, 0L)) return false
        val last: Boolean? = if (p.getBoolean(SEEN, false)) p.getBoolean(CHARGING, false) else null
        val newlyCharging = chargingEdge(last, status)
        p.edit().putLong(OBSERVED, receivedAtMillis)
            .putBoolean(SEEN, true).putBoolean(CHARGING, status == 4)
            .putBoolean(PENDING, newlyCharging || p.getBoolean(PENDING, false)).apply()
        return newlyCharging
    }

    @Synchronized
    fun isPending(context: Context, address: String): Boolean =
        BackgroundScanReceiver.devicePreferences(context, address).getBoolean(PENDING, false)

    @Synchronized
    fun markAttemptStarted(context: Context, address: String): Boolean {
        val p = BackgroundScanReceiver.devicePreferences(context, address)
        if (!p.getBoolean(PENDING, false)) return false
        p.edit().putBoolean(PENDING, false).commit()
        return true
    }

    @Synchronized
    fun restorePending(context: Context, address: String) {
        BackgroundScanReceiver.devicePreferences(context, address).edit().putBoolean(PENDING, true).apply()
    }
}
