package de.batterymonitor.app

import de.batterymonitor.app.protocol.HistorySample
import kotlin.math.min

internal const val HISTORY_SLOT_MILLIS = 120_000L
private const val HISTORY_OVERLAP_CONFIRM_SAMPLES = 6

data class StoredHistoryPoint(
    val deviceAddress: String,
    val generation: Int,
    val timeMillis: Long,
    val voltage: Float,
    val unknownNibble: Int,
    val secondaryRaw: Int,
    val secondaryVoltage: Float,
    val eventType: Int,
    val rawValue: Long,
    val firstSeenAtMillis: Long,
    val lastSeenAtMillis: Long,
)

internal data class HistoryGenerationMeta(
    val generation: Int,
    val lastDeviceCount: Int?,
    val lastSyncAtMillis: Long,
)

internal data class HistoryOverlap(
    val newIndex: Int,
    val length: Int,
)

internal data class HistoryMergePlan(
    val generation: Int,
    val newGeneration: Boolean,
    val resetDetected: Boolean,
    val reason: String,
    val overlap: HistoryOverlap?,
    val anchorMillis: Long,
    val samplesToInsert: List<Pair<HistorySample, Long>>,
)

internal fun planHistoryMerge(
    samplesNewestFirst: List<HistorySample>,
    existingNewestFirst: List<StoredHistoryPoint>,
    latestGeneration: HistoryGenerationMeta?,
    deviceCount: Int,
    syncAtMillis: Long,
): HistoryMergePlan {
    require(deviceCount >= 0)
    if (samplesNewestFirst.isEmpty()) {
        val generation = latestGeneration?.generation ?: 1
        return HistoryMergePlan(
            generation = generation,
            newGeneration = latestGeneration == null,
            resetDetected = false,
            reason = if (latestGeneration == null) "first_empty_sync" else "empty_sync",
            overlap = null,
            anchorMillis = syncAtMillis,
            samplesToInsert = emptyList(),
        )
    }

    if (latestGeneration == null || existingNewestFirst.isEmpty()) {
        val generation = (latestGeneration?.generation ?: 0) + if (latestGeneration == null) 1 else 0
        return newGenerationPlan(
            samplesNewestFirst = samplesNewestFirst,
            generation = generation.coerceAtLeast(1),
            syncAtMillis = syncAtMillis,
            resetDetected = false,
            reason = "first_sync",
        )
    }

    val previousCount = latestGeneration.lastDeviceCount
    if (previousCount != null && deviceCount < previousCount) {
        return newGenerationPlan(
            samplesNewestFirst,
            latestGeneration.generation + 1,
            syncAtMillis,
            resetDetected = true,
            reason = "device_count_decreased",
        )
    }

    val overlap = findHistoryOverlap(
        samplesNewestFirst = samplesNewestFirst,
        existingNewestFirst = existingNewestFirst,
        expectedNewSamples = previousCount
            ?.takeIf { deviceCount > it }
            ?.let { deviceCount - it },
    )

    if (overlap == null) {
        return newGenerationPlan(
            samplesNewestFirst,
            latestGeneration.generation + 1,
            syncAtMillis,
            resetDetected = true,
            reason = "no_confirmed_overlap",
        )
    }

    val newestKnown = existingNewestFirst.first()
    val anchor = newestKnown.timeMillis + overlap.newIndex * HISTORY_SLOT_MILLIS
    val inserts = samplesNewestFirst
        .take(overlap.newIndex)
        .mapIndexed { index, sample -> sample to (anchor - index * HISTORY_SLOT_MILLIS) }

    return HistoryMergePlan(
        generation = latestGeneration.generation,
        newGeneration = false,
        resetDetected = false,
        reason = if (overlap.newIndex == 0) "no_new_samples" else "confirmed_overlap",
        overlap = overlap,
        anchorMillis = anchor,
        samplesToInsert = inserts,
    )
}

private fun newGenerationPlan(
    samplesNewestFirst: List<HistorySample>,
    generation: Int,
    syncAtMillis: Long,
    resetDetected: Boolean,
    reason: String,
): HistoryMergePlan = HistoryMergePlan(
    generation = generation,
    newGeneration = true,
    resetDetected = resetDetected,
    reason = reason,
    overlap = null,
    anchorMillis = syncAtMillis,
    samplesToInsert = samplesNewestFirst.mapIndexed { index, sample ->
        sample to (syncAtMillis - index * HISTORY_SLOT_MILLIS)
    },
)

internal fun findHistoryOverlap(
    samplesNewestFirst: List<HistorySample>,
    existingNewestFirst: List<StoredHistoryPoint>,
    expectedNewSamples: Int? = null,
): HistoryOverlap? {
    if (samplesNewestFirst.isEmpty() || existingNewestFirst.isEmpty()) return null

    val required = min(
        HISTORY_OVERLAP_CONFIRM_SAMPLES,
        min(samplesNewestFirst.size, existingNewestFirst.size),
    ).coerceAtLeast(1)

    fun matchAt(newIndex: Int): HistoryOverlap? {
        if (newIndex !in samplesNewestFirst.indices) return null
        var matched = 0
        val max = min(samplesNewestFirst.size - newIndex, existingNewestFirst.size)
        while (
            matched < max &&
            samplesNewestFirst[newIndex + matched].rawValue == existingNewestFirst[matched].rawValue
        ) {
            matched++
        }
        return if (matched >= required) HistoryOverlap(newIndex, matched) else null
    }

    if (expectedNewSamples != null) {
        matchAt(expectedNewSamples)?.let { return it }
        return null
    }

    var best: HistoryOverlap? = null
    for (newIndex in samplesNewestFirst.indices) {
        if (samplesNewestFirst[newIndex].rawValue != existingNewestFirst.first().rawValue) continue
        val candidate = matchAt(newIndex) ?: continue
        if (best == null || candidate.length > best.length) best = candidate
    }
    return best
}
