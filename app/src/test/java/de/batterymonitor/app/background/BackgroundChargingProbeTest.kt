package de.batterymonitor.app.background

import org.junit.Assert.*
import org.junit.Test

class BackgroundChargingProbeTest {
    @Test fun stationaryColdStartNeverOpensGattForChargingCheck() {
        var s = ChargingLossState().observe(1, 1000, true)
        for (now in 2_000L..200_000L step 1000) {
            s = s.observe(1, now, true)
            assertFalse(s.canOpenGatt(now))
        }
    }

    @Test fun chargingLossWaitsThirtySecondsAndFreshSignal() {
        val charging = ChargingLossState().observe(4, 1000, true)
        val lost = charging.observe(2, 2000, true)
        assertFalse(lost.observe(1, 31_999, true).canOpenGatt(31_999))
        assertFalse(lost.canOpenGatt(32_000)) // old broadcast
        assertTrue(lost.observe(1, 32_000, true).canOpenGatt(32_000))
    }

    @Test fun chargingResumptionCancelsAndNextFallingEdgeRearms() {
        val lost = ChargingLossState().observe(4, 1000, true).observe(1, 2000, true)
        val resumed = lost.observe(4, 10_000, true)
        assertFalse(resumed.due(32_000))
        val next = resumed.observe(3, 11_000, true)
        assertFalse(next.due(40_999))
        assertTrue(next.observe(3, 41_000, true).canOpenGatt(41_000))
    }
}
