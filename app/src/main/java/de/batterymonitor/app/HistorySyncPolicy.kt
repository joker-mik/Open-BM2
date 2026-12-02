package de.batterymonitor.app

/**
 * Automatic history policy. "Charging" refers to the device-reported electrical
 * status 4; this is deliberately not described as proof that an engine is running.
 */
internal enum class HistorySyncMode(val storedValue: String) {
    ALWAYS("always"),
    NEVER("never"),
    CHARGING("charging");

    companion object {
        fun fromStored(value: String?): HistorySyncMode =
            entries.firstOrNull { it.storedValue == value } ?: NEVER
    }
}

internal enum class HistorySyncReason {
    REACHABLE,
    CHARGING_STARTED,
    CHARGING_ENDED,
    BUFFER_SAFETY,
}

/** State of an explicitly requested complete history download. */
internal enum class HistoryManualSyncPhase {
    IDLE,
    CONNECTING,
    READING,
    SUCCESS,
    PARTIAL,
    ERROR,
}

// The handbook specifies *up to* 35 days at 2-minute intervals; exact firmware
// wrap and reserved slots have not been verified. This is an estimate, not a promise.
internal const val HISTORY_ESTIMATED_CAPACITY_SAMPLES = 35 * 24 * 30 // 25,200
internal const val HISTORY_ESTIMATED_SAMPLE_INTERVAL_MS = 2L * 60_000L
internal const val HISTORY_BUFFER_SAFETY_SAMPLES = HISTORY_ESTIMATED_CAPACITY_SAMPLES * 80 / 100 // 20,160
internal const val HISTORY_AUTO_ALWAYS_INTERVAL_MS = 15L * 60_000L
internal const val HISTORY_AUTO_MIN_RETRY_MS = 60_000L

/** Approximation based on elapsed time since the latest completed sync. */
internal fun estimatedUnknownHistorySamples(nowMillis: Long, lastSuccessMillis: Long?): Long? {
    val last = lastSuccessMillis?.takeIf { it > 0L } ?: return null
    if (nowMillis <= last) return 0L
    return (nowMillis - last) / HISTORY_ESTIMATED_SAMPLE_INTERVAL_MS
}

/**
 * The count is a time-based approximation, not a remotely read E7 count.
 * Only up to one device buffer can still be present after a long offline gap.
 */
internal data class HistoryPendingEstimate(
    val stillOnDeviceAtMost: Long,
    val mayHaveOverwrittenOldData: Boolean,
)

internal fun estimatedPendingHistory(
    nowMillis: Long,
    lastSuccessMillis: Long?,
): HistoryPendingEstimate? {
    val elapsedSlots = estimatedUnknownHistorySamples(nowMillis, lastSuccessMillis) ?: return null
    return HistoryPendingEstimate(
        stillOnDeviceAtMost = elapsedSlots.coerceAtMost(HISTORY_ESTIMATED_CAPACITY_SAMPLES.toLong()),
        mayHaveOverwrittenOldData = elapsedSlots > HISTORY_ESTIMATED_CAPACITY_SAMPLES,
    )
}

internal fun historyBufferSafetyReached(nowMillis: Long, lastSuccessMillis: Long?): Boolean =
    estimatedUnknownHistorySamples(nowMillis, lastSuccessMillis)
        ?.let { it >= HISTORY_BUFFER_SAFETY_SAMPLES } ?: true

internal fun historySyncReason(
    mode: HistorySyncMode,
    nowMillis: Long,
    lastSeenMillis: Long?,
    lastAttemptMillis: Long?,
    lastSuccessMillis: Long?,
    charging: Boolean,
    pendingChargeStart: Boolean,
    pendingChargeEnd: Boolean,
    safetyEnabled: Boolean,
): HistorySyncReason? {
    if (mode == HistorySyncMode.NEVER) return null
    val lastAttempt = lastAttemptMillis ?: 0L
    if (lastAttempt > 0L && nowMillis - lastAttempt < HISTORY_AUTO_MIN_RETRY_MS) return null
    return when (mode) {
        HistorySyncMode.NEVER -> null
        HistorySyncMode.ALWAYS -> {
            val newArrival = lastSeenMillis == null || nowMillis - lastSeenMillis > 90_000L
            if (newArrival || lastAttempt == 0L || nowMillis - lastAttempt >= HISTORY_AUTO_ALWAYS_INTERVAL_MS) {
                HistorySyncReason.REACHABLE
            } else null
        }
        HistorySyncMode.CHARGING -> when {
            !charging && pendingChargeEnd -> HistorySyncReason.CHARGING_ENDED
            charging && pendingChargeStart -> HistorySyncReason.CHARGING_STARTED
            safetyEnabled && historyBufferSafetyReached(nowMillis, lastSuccessMillis) ->
                HistorySyncReason.BUFFER_SAFETY
            else -> null
        }
    }
}
