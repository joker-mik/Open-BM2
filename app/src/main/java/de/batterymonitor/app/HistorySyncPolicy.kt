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
            if (value == null) CHARGING else entries.firstOrNull { it.storedValue == value } ?: NEVER
    }
}

internal enum class HistorySyncReason {
    REACHABLE,
    CHARGING_STARTED,
    CHARGING_ENDED,
    BUFFER_SAFETY,
}

internal enum class AutomaticCrankRead { NONE, BEFORE_HISTORY, AFTER_HISTORY }

internal fun automaticHistoryReasonAllowed(mode: HistorySyncMode, reason: HistorySyncReason?, safetyEnabled: Boolean): Boolean =
    when (mode) {
        HistorySyncMode.NEVER -> false
        HistorySyncMode.ALWAYS -> reason == HistorySyncReason.REACHABLE || reason == HistorySyncReason.CHARGING_ENDED
        HistorySyncMode.CHARGING -> reason == HistorySyncReason.CHARGING_STARTED ||
            reason == HistorySyncReason.CHARGING_ENDED || (reason == HistorySyncReason.BUFFER_SAFETY && safetyEnabled)
    }

/** ALWAYS follows the OEM history -> optional E6 order. CHARGING prioritizes
 * a one-shot E6 only at charging start. Buffer protection is a full catch-up. */
internal fun automaticCrankRead(mode: HistorySyncMode, reason: HistorySyncReason?, crankPending: Boolean): AutomaticCrankRead =
    when (mode) {
        HistorySyncMode.NEVER -> AutomaticCrankRead.NONE
        HistorySyncMode.ALWAYS -> if (automaticHistoryReasonAllowed(mode, reason, false))
            AutomaticCrankRead.AFTER_HISTORY else AutomaticCrankRead.NONE
        HistorySyncMode.CHARGING -> when (reason) {
            HistorySyncReason.CHARGING_STARTED -> if (crankPending) AutomaticCrankRead.BEFORE_HISTORY else AutomaticCrankRead.NONE
            HistorySyncReason.BUFFER_SAFETY -> if (crankPending) AutomaticCrankRead.BEFORE_HISTORY else AutomaticCrankRead.AFTER_HISTORY
            else -> AutomaticCrankRead.NONE
        }
    }

/** State of an explicitly requested complete history download. */
internal enum class HistoryManualSyncPhase {
    IDLE,
    CONNECTING,
    READING,
    SUCCESS,
    ERROR,
}

// The handbook specifies *up to* 35 days at 2-minute intervals; exact firmware
// wrap and reserved slots have not been verified. This is an estimate, not a promise.
internal const val HISTORY_ESTIMATED_CAPACITY_SAMPLES = 35 * 24 * 30 // 25,200
internal const val HISTORY_ESTIMATED_SAMPLE_INTERVAL_MS = 2L * 60_000L
internal const val HISTORY_BUFFER_SAFETY_SAMPLES = HISTORY_ESTIMATED_CAPACITY_SAMPLES * 80 / 100 // 20,160
internal const val HISTORY_AUTO_ALWAYS_INTERVAL_MS = 15L * 60_000L
internal const val HISTORY_CONTACT_GAP_MS = 90_000L
internal const val HISTORY_AUTO_MIN_RETRY_MS = 60_000L

/** Edge timestamps distinguish a new transition from retries of an old one.
 * Both Advertising and F5 use the same ordered state. */
internal data class HistoryChargingEdges(
    val charging: Boolean? = null,
    val observedAt: Long = 0L,
    val startAt: Long = 0L,
    val endAt: Long = 0L,
    val attemptedEdgeAt: Long = 0L,
) {
    fun observe(status: Int, at: Long, mode: HistorySyncMode = HistorySyncMode.CHARGING): HistoryChargingEdges {
        if (status !in 1..4 || at <= 0L || at <= observedAt) return this
        val next = status == 4
        return copy(charging = next, observedAt = at,
            startAt = if (mode != HistorySyncMode.CHARGING || !next) 0L else if (charging != true) at else startAt,
            endAt = if (mode == HistorySyncMode.NEVER) 0L else if (!next && charging == true) at else endAt)
    }

    fun edgeAt(reason: HistorySyncReason?): Long = when (reason) {
        HistorySyncReason.CHARGING_STARTED -> startAt.takeIf { charging == true } ?: 0L
        HistorySyncReason.CHARGING_ENDED -> endAt.takeIf { charging == false } ?: 0L
        else -> 0L
    }

    fun isNew(reason: HistorySyncReason?): Boolean =
        edgeAt(reason).let { it > 0L && it != attemptedEdgeAt }

    fun markAttempt(reason: HistorySyncReason?): HistoryChargingEdges =
        edgeAt(reason).takeIf { it > 0L }?.let { copy(attemptedEdgeAt = it) } ?: this

    /** A later edge cannot be erased by the commit of an older download. */
    fun coveredThrough(at: Long): HistoryChargingEdges = copy(
        startAt = if (startAt <= at) 0L else startAt,
        endAt = if (endAt <= at) 0L else endAt,
    )
}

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
        ?.let { it > HISTORY_BUFFER_SAFETY_SAMPLES } ?: true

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
    newChargeEdge: Boolean = false,
    pendingReachability: Boolean = false,
): HistorySyncReason? {
    if (mode == HistorySyncMode.NEVER) return null
    val edge = when {
        mode == HistorySyncMode.CHARGING && charging && pendingChargeStart -> HistorySyncReason.CHARGING_STARTED
        !charging && pendingChargeEnd -> HistorySyncReason.CHARGING_ENDED
        else -> null
    }
    val lastAttempt = lastAttemptMillis ?: 0L
    if (lastAttempt > 0L && nowMillis - lastAttempt in 0L until HISTORY_AUTO_MIN_RETRY_MS &&
        !(newChargeEdge && edge != null)) return null
    if (edge != null) return edge
    return when (mode) {
        HistorySyncMode.NEVER -> null
        HistorySyncMode.ALWAYS -> {
            val newArrival = lastSeenMillis == null || nowMillis - lastSeenMillis > HISTORY_CONTACT_GAP_MS
            if (pendingReachability || newArrival || lastAttempt == 0L || nowMillis - lastAttempt >= HISTORY_AUTO_ALWAYS_INTERVAL_MS) {
                HistorySyncReason.REACHABLE
            } else null
        }
        HistorySyncMode.CHARGING -> when {
            safetyEnabled && historyBufferSafetyReached(nowMillis, lastSuccessMillis) ->
                HistorySyncReason.BUFFER_SAFETY
            else -> null
        }
    }
}
