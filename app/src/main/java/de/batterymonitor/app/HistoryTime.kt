package de.batterymonitor.app

import java.time.Instant
import java.time.ZoneId
import kotlin.math.min

/**
 * BM2 3.8.1 uses the E7 receipt clock, rounds it down to the last odd
 * local minute, and assigns newest-first slots at 120 s intervals.
 * This is an estimate, not the physical sample/event timestamp.
 */
internal fun historyOemAnchorMillis(at: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
    val minute = Instant.ofEpochMilli(at).atZone(zone).withSecond(0).withNano(0)
    val odd = if (minute.minute % 2 == 0) minute.minusMinutes(1) else minute
    return odd.toInstant().toEpochMilli()
}

/**
 * Correct a join only if the previous newest estimate would be too late.
 * Preserve old acquisition batches where possible. If the previous batch
 * cannot fit at 120 s exactly, interpolate its estimates toward the fresh
 * anchor; never change the sample identity, observation times or raw values.
 * Expand the correction window if necessary to avoid squeezing a slot into
 * less than half its nominal interval. This is a conservative presentation
 * policy, not a measured firmware clock frequency.
 */
internal fun reconcileHistoryJoin(
    existingNewestFirst: List<StoredHistoryPoint>,
    targetNewestMillis: Long,
): Map<Long, Long> {
    val newest = existingNewestFirst.firstOrNull() ?: return emptyMap()
    if (newest.timeMillis <= targetNewestMillis) return emptyMap()
    var count = 0
    fun includeBatch() {
        val seen = existingNewestFirst[count].firstSeenAtMillis
        do { count++ } while (count < existingNewestFirst.size &&
            existingNewestFirst[count].firstSeenAtMillis == seen)
    }
    includeBatch()
    while (count < existingNewestFirst.size) {
        val boundary = existingNewestFirst[count]
        val slotDistance = (newest.slotKeyMillis - boundary.slotKeyMillis) / HISTORY_SLOT_MILLIS
        if (targetNewestMillis - boundary.timeMillis >= slotDistance * (HISTORY_SLOT_MILLIS / 2)) break
        includeBatch()
    }
    val boundary = existingNewestFirst.getOrNull(count)
    val delta = targetNewestMillis - newest.timeMillis
    return buildMap {
        for (i in 0 until count) {
            val p = existingNewestFirst[i]
            val proposed = if (boundary == null) p.timeMillis + delta else {
                val numerator = (p.slotKeyMillis - boundary.slotKeyMillis).toDouble()
                val denominator = (newest.slotKeyMillis - boundary.slotKeyMillis).toDouble()
                boundary.timeMillis + (numerator / denominator *
                    (targetNewestMillis - boundary.timeMillis)).toLong()
            }
            val corrected = min(p.timeMillis, proposed)
            if (corrected != p.timeMillis) put(p.slotKeyMillis, corrected)
        }
    }
}

/**
 * Old databases only recorded completion time, not E7 receipt. Reconstruct
 * each previously acquired batch from first_seen_at, then resolve overlapping
 * time estimates at the joins. This is best-effort migration, not an exact
 * reconstruction of the historical OEM timestamps.
 */
internal fun legacyHistoryEstimates(
    pointsNewestFirst: List<StoredHistoryPoint>,
    zone: ZoneId = ZoneId.systemDefault(),
): Map<Long, Long> {
    val chronological = pointsNewestFirst.sortedBy { it.slotKeyMillis }
    val projected = ArrayList<StoredHistoryPoint>(chronological.size)
    val indices = HashMap<Long, Int>(chronological.size)
    var from = 0
    while (from < chronological.size) {
        val seen = chronological[from].firstSeenAtMillis
        var until = from + 1
        while (until < chronological.size && chronological[until].firstSeenAtMillis == seen) until++
        val batch = chronological.subList(from, until)
        val anchor = historyOemAnchorMillis(seen, zone)
        val newestKey = batch.last().slotKeyMillis
        val firstEstimate = anchor - (newestKey - batch.first().slotKeyMillis)
        if (projected.isNotEmpty()) {
            val previous = projected.last()
            val target = firstEstimate - (batch.first().slotKeyMillis - previous.slotKeyMillis)
            for ((key, estimate) in reconcileHistoryJoin(projected.asReversed(), target)) {
                val idx = indices.getValue(key)
                projected[idx] = projected[idx].copy(timeMillis = estimate)
            }
        }
        for (p in batch) {
            indices[p.slotKeyMillis] = projected.size
            projected.add(p.copy(timeMillis = anchor - (newestKey - p.slotKeyMillis)))
        }
        from = until
    }
    return projected.associate { it.slotKeyMillis to it.timeMillis }
}

/** Detect impossible stored v4 estimates; do not re-anchor a valid history. */
internal fun historyEstimatesNeedRepair(points: List<StoredHistoryPoint>): Boolean {
    val valid = points.filterNot { isHistoryFramingWord(it.rawValue) }.sortedBy { it.slotKeyMillis }
    return valid.any { it.timeMillis > it.firstSeenAtMillis } ||
        valid.zipWithNext().any { (older, newer) -> newer.timeMillis <= older.timeMillis }
}
