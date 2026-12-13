package de.batterymonitor.app

import org.junit.Assert.*
import org.junit.Test

class HistoryIntegrityTest {
    // Anonymized sequence from the December 9 export, chronological order.
    private val raw = listOf(0x5DF10002L, 0x5DF11111L, 0x5DF11111L, 0x5DF11111L,
        0x5DF11111L, 0x5E011111L, 0x51611111L, 0x51611113L)
    private val base = 1_000_000L
    private fun point(generation: Int, index: Int, word: Long, shift: Long = 0L,
                      seen: Long = base + 840_000L, lastSeen: Long = seen) = StoredHistoryPoint(
        deviceAddress = "AA:BB:CC:DD:EE:FF", deviceSerial = "AABBCCDDEEFF",
        generation = generation, timeMillis = base + index * HISTORY_SLOT_MILLIS + shift,
        voltage = (word ushr 20).toFloat() / 100f, estimatedSoc = 100f, socCurveFingerprint = "curve",
        unknownNibble = ((word ushr 16) and 15).toInt(),
        secondaryRaw = ((word ushr 4) and 0xFFF).toInt(),
        secondaryVoltage = ((word ushr 4) and 0xFFF).toFloat() / 100f,
        startVoltage = null, startRating = null, eventType = (word and 15).toInt(),
        rawValue = word, firstSeenAtMillis = seen, lastSeenAtMillis = lastSeen,
    )
    private val first = raw.mapIndexed { i, word ->
        point(18, i, word, lastSeen = base + 878_700L)
    }
    private val header = point(18, 11, 0xFFFFFE00L, seen = base + 878_700L)
    private val second = raw.mapIndexed { i, word ->
        point(19, i, word, shift = 77_480L, seen = base + 917_480L)
    }

    @Test fun hidesHeaderAndExactDuplicateFromCorruptGenerationOnly() {
        assertEquals(second, visibleStoredHistory(first + header + second))
        assertEquals(first, visibleStoredHistory(first + header))
        assertEquals(first + second, visibleStoredHistory(first + second))
    }

    @Test fun keepsUncertainDuplicatesAndGenuineAdditionalData() {
        val changed = second.toMutableList().apply { this[3] = this[3].copy(rawValue = 0x5DE11111L) }
        assertEquals(first + changed, visibleStoredHistory(first + header + changed))
        val distant = second.map { it.copy(timeMillis = it.timeMillis + HISTORY_SLOT_MILLIS, slotKeyMillis = it.slotKeyMillis + HISTORY_SLOT_MILLIS) }
        assertEquals(first + distant, visibleStoredHistory(first + header + distant))
        val extra = point(18, 8, 0x51611111L, lastSeen = base + 878_700L)
        assertEquals(first + extra + second, visibleStoredHistory(first + extra + header + second))
        val laterNew = point(19, 8, 0x51611111L, shift = 77_480L, seen = base + 1_050_000L)
        assertEquals(second + laterNew, visibleStoredHistory(first + header + second + laterNew))
    }

    @Test fun preservesOlderEnrichmentAndOtherDevices() {
        val enriched = first.toMutableList().apply { this[0] = this[0].copy(startRating = 2) }
        assertEquals(enriched + second, visibleStoredHistory(enriched + header + second))
        val otherDevice = second.map { it.copy(deviceAddress = "AA:BB:CC:DD:EE:01") }
        assertEquals(first + otherDevice, visibleStoredHistory(first + header + otherDevice))
    }

    @Test fun onlyNonzeroStartFieldsAreInterpretedAsVoltage() {
        assertNull(historyStartVoltage(1, 0x111))
        assertNull(historyStartVoltage(3, 0x111))
        assertNull(historyStartVoltage(2, 0))
        assertEquals(9.54f, requireNotNull(historyStartVoltage(2, 954)), 0.001f)
        assertTrue(historyWeakStartDays(listOf(first.first()), java.time.ZoneId.of("UTC")).isEmpty())
    }
}
