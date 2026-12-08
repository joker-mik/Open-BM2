package de.batterymonitor.app

import org.junit.Assert.*
import org.junit.Test

class GattOpenLogTest {
    private fun event(elapsed: Long, wall: Long = elapsed) =
        GattOpenEvent(wall, elapsed, GattOpenCause(GattOpenReason.CRANK_READ))

    @Test fun onlyLastThreeMinutesAreVisibleEvenWithoutNewConnections() {
        val ring = GattOpenRing()
        ring.add(event(100L))
        ring.add(event(1_000L))
        assertEquals(listOf(1_000L, 100L), ring.snapshot(180_099L).map { it.elapsedMillis })
        assertEquals(listOf(1_000L), ring.snapshot(180_100L).map { it.elapsedMillis })
        assertTrue(ring.snapshot(181_000L).isEmpty())
    }

    @Test fun wallClockChangesDoNotAffectExpiryOrOrdering() {
        val ring = GattOpenRing()
        ring.add(event(100L, 999_999L))
        ring.add(event(200L, 1L))
        assertEquals(listOf(1L, 999_999L), ring.snapshot(200L).map { it.wallMillis })
        assertEquals(listOf(1L), ring.snapshot(180_100L).map { it.wallMillis })
    }

    @Test fun boundedCapacityAndIndependentSnapshots() {
        val ring = GattOpenRing(maxEntries = 2)
        ring.add(event(1L))
        val before = ring.snapshot(1L)
        ring.add(event(2L))
        ring.add(event(3L))
        assertEquals(listOf(1L), before.map { it.elapsedMillis })
        assertEquals(listOf(3L, 2L), ring.snapshot(3L).map { it.elapsedMillis })
    }

    @Test fun historyReasonsAreDistinctAndCombinedProbeIsVisible() {
        assertEquals(4, HistorySyncReason.entries.map { it.toGattOpenReason() }.distinct().size)
        val cause = GattOpenCause(HistorySyncReason.CHARGING_STARTED.toGattOpenReason(),
            background = true, alsoChargingCheck = true)
        assertTrue(cause.label(true).contains("Ladebeginn"))
        assertTrue(cause.label(true).contains("Ladeprüfung"))
        assertTrue(cause.label(true).contains("Hintergrund"))
    }
}
