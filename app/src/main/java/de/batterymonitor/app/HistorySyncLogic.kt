package de.batterymonitor.app

import de.batterymonitor.app.protocol.HistorySample
import kotlin.math.min

private const val HISTORY_OVERLAP_CONFIRM_SAMPLES = 6

data class StoredHistoryPoint(
    val deviceAddress: String,
    val deviceSerial: String?,
    val generation: Int,
    val timeMillis: Long,
    val voltage: Float,
    val estimatedSoc: Float?,
    val socCurveFingerprint: String?,
    val unknownNibble: Int,
    val secondaryRaw: Int,
    val secondaryVoltage: Float,
    val startVoltage: Float?,
    val startRating: Int?,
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

    if (latestGeneration == null) {
        return newGenerationPlan(
            samplesNewestFirst = samplesNewestFirst,
            generation = 1,
            syncAtMillis = syncAtMillis,
            resetDetected = false,
            reason = "first_sync",
        )
    }

    if (existingNewestFirst.isEmpty()) {
        return HistoryMergePlan(
            generation = latestGeneration.generation,
            newGeneration = false,
            resetDetected = false,
            reason = "first_samples_after_empty_sync",
            overlap = null,
            anchorMillis = syncAtMillis,
            samplesToInsert = samplesNewestFirst.map { sample ->
                sample to (syncAtMillis - sample.slotIndex * HISTORY_SLOT_MILLIS)
            },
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
    val overlapSlot = samplesNewestFirst[overlap.newIndex].slotIndex
    val anchor = newestKnown.timeMillis + overlapSlot * HISTORY_SLOT_MILLIS
    val inserts = samplesNewestFirst
        .take(overlap.newIndex)
        .map { sample -> sample to (anchor - sample.slotIndex * HISTORY_SLOT_MILLIS) }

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
    samplesToInsert = samplesNewestFirst.map { sample ->
        sample to (syncAtMillis - sample.slotIndex * HISTORY_SLOT_MILLIS)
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
        val expectedIndices = samplesNewestFirst.indices.filter {
            samplesNewestFirst[it].slotIndex == expectedNewSamples
        }
        val matches = expectedIndices.mapNotNull(::matchAt)
        return matches.singleOrNull()
    }

    val candidates = buildList {
        for (newIndex in samplesNewestFirst.indices) {
            if (samplesNewestFirst[newIndex].rawValue != existingNewestFirst.first().rawValue) continue
            matchAt(newIndex)?.let(::add)
        }
    }
    if (candidates.isEmpty()) return null
    val bestLength = candidates.maxOf { it.length }
    val best = candidates.filter { it.length == bestLength }
    // A flat battery trace can produce the same raw four-byte sample many times.
    // Without count-delta guidance, an ambiguous overlap is safer to treat as a
    // new generation than to silently attach samples to the wrong timestamp.
    return best.singleOrNull()
}
