package de.batterymonitor.app.background

/** Pure timestamp policy shared by the receiver and its regression tests. */
internal object BackgroundScanTimestamps {
    fun receivedAtMillis(timestampNanos: Long, nowElapsedNanos: Long, nowMillis: Long): Long? {
        if (timestampNanos <= 0L || timestampNanos > nowElapsedNanos) return null
        return (nowMillis - (nowElapsedNanos - timestampNanos) / 1_000_000L).takeIf { it > 0L }
    }

    fun isNewer(
        observedNanos: Long,
        receivedAtMillis: Long,
        bootCount: Int,
        previousNanos: Long,
        previousMillis: Long,
        previousBootCount: Int,
    ): Boolean {
        if (previousMillis <= 0L) return true
        if (bootCount >= 0 && previousBootCount >= 0) {
            if (bootCount != previousBootCount) return bootCount > previousBootCount
            if (observedNanos > 0L && previousNanos > 0L) return observedNanos > previousNanos
        }
        return receivedAtMillis > previousMillis
    }
}
