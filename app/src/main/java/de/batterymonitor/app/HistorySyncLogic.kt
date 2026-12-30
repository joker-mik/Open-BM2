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
    // Database identity in the device's slot sequence, NOT a wall-clock
    // estimate. Once stored, this key does not change when time is corrected.
    val slotKeyMillis: Long = timeMillis,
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
    val estimatedAnchorMillis: Long = anchorMillis,
    val timeCorrections: Map<Long, Long> = emptyMap(),
)

internal fun planHistoryMerge(
    samplesNewestFirst: List<HistorySample>,
    existingNewestFirst: List<StoredHistoryPoint>,
    latestGeneration: HistoryGenerationMeta?,
    deviceCount: Int?,
    syncAtMillis: Long,
    // A real E7 receipt is supplied by the live reader. The default retains
    // a conservative estimate for legacy/import callers with no E7 timestamp.
    estimatedAnchorMillis: Long = historyOemAnchorMillis(syncAtMillis),
): HistoryMergePlan {
    require(deviceCount == null || deviceCount >= 0)
    require(estimatedAnchorMillis <= syncAtMillis)
    if (samplesNewestFirst.isEmpty()) {
        val generation = latestGeneration?.generation ?: 1
        return HistoryMergePlan(
            generation = generation,
            newGeneration = latestGeneration == null,
            resetDetected = false,
            reason = if (latestGeneration == null) "first_empty_sync" else "empty_sync",
            overlap = null,
            anchorMillis = estimatedAnchorMillis,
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
            estimatedAnchorMillis = estimatedAnchorMillis,
        )
    }

    if (existingNewestFirst.isEmpty()) {
        return HistoryMergePlan(
            generation = latestGeneration.generation,
            newGeneration = false,
            resetDetected = false,
            reason = "first_samples_after_empty_sync",
            overlap = null,
            anchorMillis = estimatedAnchorMillis,
            samplesToInsert = samplesNewestFirst.map { sample ->
                sample to (estimatedAnchorMillis - sample.slotIndex * HISTORY_SLOT_MILLIS)
            },
        )
    }

    val previousCount = latestGeneration.lastDeviceCount
    if (previousCount != null && deviceCount != null && deviceCount < previousCount) {
        return newGenerationPlan(
            samplesNewestFirst,
            latestGeneration.generation + 1,
            syncAtMillis,
            resetDetected = true,
            reason = "device_count_decreased",
            estimatedAnchorMillis = estimatedAnchorMillis,
        )
    }

    val overlap = findHistoryOverlap(
        samplesNewestFirst = samplesNewestFirst,
        existingNewestFirst = existingNewestFirst,
        expectedNewSamples = if (previousCount != null && deviceCount != null && deviceCount > previousCount) {
            deviceCount - previousCount
        } else null,
    )

    if (overlap == null) {
        return newGenerationPlan(
            samplesNewestFirst,
            latestGeneration.generation + 1,
            syncAtMillis,
            resetDetected = true,
            reason = "no_confirmed_overlap",
            estimatedAnchorMillis = estimatedAnchorMillis,
        )
    }

    val newestKnown = existingNewestFirst.first()
    val overlapSlot = samplesNewestFirst[overlap.newIndex].slotIndex
    val anchor = newestKnown.slotKeyMillis + overlapSlot * HISTORY_SLOT_MILLIS
    val inserts = samplesNewestFirst
        .take(overlap.newIndex)
        .map { sample -> sample to (anchor - sample.slotIndex * HISTORY_SLOT_MILLIS) }
    // Never move old points on an unchanged download. For a new prefix,
    // reconcile only a contradictory join to the freshly anchored sequence.
    // The overlap and all inserts are identified by stable slot keys.
    val targetPreviousNewest = estimatedAnchorMillis - overlapSlot * HISTORY_SLOT_MILLIS
    val corrections = if (inserts.isNotEmpty()) {
        reconcileHistoryJoin(existingNewestFirst, targetPreviousNewest)
    } else emptyMap()

    return HistoryMergePlan(
        generation = latestGeneration.generation,
        newGeneration = false,
        resetDetected = false,
        reason = if (overlap.newIndex == 0) "no_new_samples" else "confirmed_overlap",
        overlap = overlap,
        anchorMillis = anchor,
        samplesToInsert = inserts,
        estimatedAnchorMillis = estimatedAnchorMillis,
        timeCorrections = corrections,
    )
}

private fun newGenerationPlan(
    samplesNewestFirst: List<HistorySample>,
    generation: Int,
    syncAtMillis: Long,
    resetDetected: Boolean,
    reason: String,
    estimatedAnchorMillis: Long,
): HistoryMergePlan = HistoryMergePlan(
    generation = generation,
    newGeneration = true,
    resetDetected = resetDetected,
    reason = reason,
    overlap = null,
    anchorMillis = estimatedAnchorMillis,
    samplesToInsert = samplesNewestFirst.map { sample ->
        sample to (estimatedAnchorMillis - sample.slotIndex * HISTORY_SLOT_MILLIS)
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
            samplesNewestFirst[newIndex + matched].rawValue == existingNewestFirst[matched].rawValue &&
            (samplesNewestFirst[newIndex + matched].slotIndex - samplesNewestFirst[newIndex].slotIndex).toLong() *
                HISTORY_SLOT_MILLIS == existingNewestFirst[0].slotKeyMillis - existingNewestFirst[matched].slotKeyMillis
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
        matches.singleOrNull()?.let { return it }
        // A count snapshot may disagree with the actual E3 stream. Do not
        // create a duplicate generation solely because the count hint failed.
        // Fall back only to a full, unambiguous raw/slot sequence match.
    }

    val candidates = buildList {
        for (newIndex in samplesNewestFirst.indices) {
            if (samplesNewestFirst[newIndex].rawValue != existingNewestFirst.first().rawValue) continue
            val candidate = matchAt(newIndex) ?: continue
            if (expectedNewSamples != null &&
                (candidate.length < HISTORY_OVERLAP_CONFIRM_SAMPLES ||
                    candidate.length != min(samplesNewestFirst.size - newIndex, existingNewestFirst.size))) continue
            add(candidate)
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

// E7 counts physical slots, including empty ones. Check the newest 32 old
// slots as well as the new prefix. A full ring can advance at constant count.
private const val CHECK_SLOTS = 32
internal fun historyDownloadCount(total: Int, meta: HistoryGenerationMeta?, now: Long): Int {
    val old = meta?.lastDeviceCount ?: return total
    if (old <= CHECK_SLOTS || old > total || total >= 25_200) return total
    val elapsed = now - meta.lastSyncAtMillis
    val delta = total - old
    if (elapsed < 0 || elapsed / HISTORY_SLOT_MILLIS > delta + 2L) return total
    return delta + CHECK_SLOTS
}

internal class HistoryPrefixMismatch : Exception()

/** Never let a short response start a new generation or update slot counts
 * unless the entire expected overlap matches in this database transaction. */
internal fun verifiedHistoryPrefix(
    incoming: List<HistorySample>, existing: List<StoredHistoryPoint>,
    meta: HistoryGenerationMeta?, total: Int, requested: Int,
): Boolean {
    val old = meta?.lastDeviceCount ?: return false
    val delta = total - old
    if (delta < 0 || requested != delta + CHECK_SLOTS || existing.size < CHECK_SLOTS ||
        incoming.size != requested || incoming.indices.any { incoming[it].slotIndex != it }) return false
    val head = existing.first().slotKeyMillis
    return (0 until CHECK_SLOTS).all { i ->
        existing[i].rawValue == incoming[delta + i].rawValue &&
            head - existing[i].slotKeyMillis == i * HISTORY_SLOT_MILLIS
    }
}
