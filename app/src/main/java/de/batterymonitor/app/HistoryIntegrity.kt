package de.batterymonitor.app

import kotlin.math.abs

/** The captured FF FF FE prefix is a history header, not a sample. */
internal fun isHistoryFramingWord(raw: Long): Boolean = (raw ushr 8) == 0xFFFFFEL

/** A zero start field has no confirmed voltage meaning; retain secondary_raw. */
internal fun historyStartVoltage(eventType: Int, secondaryRaw: Int): Float? =
    (secondaryRaw / 100f).takeIf { eventType == 2 && secondaryRaw in 1..0xFFF }

/**
 * Non-destructive projection of previously stored corrupt generations.
 * Do not suppress normal overlapping or repeated traces. Only a generation
 * containing an actual header word can qualify, and only if its entire
 * remaining sequence (including start and stop) is reproduced byte-for-byte
 * in the immediately following generation, within one history slot in
 * reconstructed time and observation time. No fuzzy voltage comparisons.
 */
internal fun visibleStoredHistory(points: List<StoredHistoryPoint>): List<StoredHistoryPoint> {
    val corrupt = points.filter { isHistoryFramingWord(it.rawValue) }
    val valid = points.filterNot { isHistoryFramingWord(it.rawValue) }
    if (corrupt.isEmpty()) return valid
    val byGeneration = valid.groupBy { it.deviceAddress to it.generation }
    val hide = mutableSetOf<Pair<String, Int>>()

    for (key in corrupt.map { it.deviceAddress to it.generation }.distinct()) {
        val older = byGeneration[key]?.sortedBy { it.timeMillis } ?: continue
        val newerKey = key.first to (key.second + 1)
        val newer = byGeneration[newerKey]?.sortedBy { it.timeMillis } ?: continue
        if (older.size < 6 || newer.size < older.size ||
            older.none { it.eventType == 2 } || older.none { it.eventType == 3 }) continue
        // Never hide an interrupted, gapped or partially matching generation.
        if (older.zipWithNext().any { (a, b) -> b.timeMillis - a.timeMillis != HISTORY_SLOT_MILLIS }) continue
        val previousSeen = older.maxOf { it.lastSeenAtMillis }
        val firstTime = older.first().timeMillis
        val matches = (0..newer.size - older.size).filter { offset ->
            val shift = newer[offset].timeMillis - firstTime
            if (abs(shift) >= HISTORY_SLOT_MILLIS) return@filter false
            older.indices.all { i ->
                val old = older[i]
                val new = newer[offset + i]
                new.rawValue == old.rawValue &&
                    new.timeMillis - old.timeMillis == shift &&
                    new.firstSeenAtMillis - previousSeen in 0 until HISTORY_SLOT_MILLIS &&
                    // Avoid hiding the only copy of richer historical metadata.
                    (old.estimatedSoc == null || old.estimatedSoc == new.estimatedSoc) &&
                    (old.socCurveFingerprint == null || old.socCurveFingerprint == new.socCurveFingerprint) &&
                    (old.startRating == null || old.startRating == new.startRating)
            }
        }
        if (matches.size == 1) hide += key
    }
    // A chain of independently corrupt generations is ambiguous. Keep the
    // earlier valid rows instead of suppressing all evidence in such a chain.
    val safeHide = hide.filterNot { (address, generation) ->
        (address to (generation + 1)) in hide ||
            (address to (generation - 1)) in hide
    }.toSet()
    return valid.filterNot { (it.deviceAddress to it.generation) in safeHide }
}
