package de.batterymonitor.app

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class HistoryTimeTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private fun time(value: String) = Instant.parse(value).toEpochMilli()
    @Test fun oddLocalMinuteAtE7NotE3Completion() {
        assertEquals(time("2026-12-09T15:49:00Z"), historyOemAnchorMillis(time("2026-12-09T15:50:35Z"), zone))
        assertEquals(time("2026-12-09T15:51:00Z"), historyOemAnchorMillis(time("2026-12-09T15:51:42Z"), zone))
        assertEquals(time("2026-12-09T15:59:00Z"), historyOemAnchorMillis(time("2026-12-09T16:00:00Z"), zone))
        assertEquals(time("2026-12-09T15:59:00Z"), historyOemAnchorMillis(time("2026-12-09T16:00:00Z"), ZoneId.of("UTC")))
        assertEquals(time("2026-12-09T15:50:00Z"), historyOemAnchorMillis(time("2026-12-09T15:50:35Z"), ZoneId.of("Asia/Kathmandu")))
    }

    @Test fun legacyBatchesReconstructTheThreeDecember12TripBoundariesWithoutLosingSlots() {
        // Relative/anonymized values from the six acquisition batches in the
        // reported CSV. Keep exact counts and offsets, not device identifiers.
        val base = time("2026-12-09T15:51:06Z") + 164L
        val seen = listOf(
            base, time("2026-12-09T16:29:56Z") + 152L,
            time("2026-12-10T12:42:26Z") + 955L,
            time("2026-12-12T10:51:05Z") + 186L,
            time("2026-12-12T14:42:51Z") + 931L,
            time("2026-12-13T10:47:09Z") + 631L,
        )
        val sizes = listOf(20, 19, 607, 1386, 116, 603)
        val rows = mutableListOf<StoredHistoryPoint>()
        for ((batch, size) in sizes.withIndex()) repeat(size) {
            val key = base + (rows.size - 19) * HISTORY_SLOT_MILLIS
            rows += StoredHistoryPoint("test", null, 1, key, 12.5f, null, null,
                1, 0x111, 2.73f, null, null, 1, rows.size.toLong(), seen[batch], seen[batch])
        }
        val migrated = legacyHistoryEstimates(rows.asReversed(), zone)
        assertEquals(2751, migrated.size)
        assertTrue(rows.all { migrated.getValue(it.slotKeyMillis) <= it.firstSeenAtMillis })
        assertTrue(rows.zipWithNext().all { (a, b) ->
            migrated.getValue(a.slotKeyMillis) < migrated.getValue(b.slotKeyMillis)
        })
        val boundaries = listOf(
            "2026-12-12T10:55:06Z" to "2026-12-12T10:49:00Z",
            "2026-12-12T11:13:06Z" to "2026-12-12T11:07:00Z",
            "2026-12-12T14:25:06Z" to "2026-12-12T14:19:00Z",
            "2026-12-12T14:49:06Z" to "2026-12-12T14:43:00Z",
            "2026-12-12T15:51:06Z" to "2026-12-12T15:45:00Z",
            "2026-12-12T15:57:06Z" to "2026-12-12T15:51:00Z",
        )
        for ((old, expected) in boundaries) {
            assertEquals(time(expected), migrated.getValue(time(old) + 164L))
        }
    }
}
