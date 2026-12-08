package de.batterymonitor.app.background

import org.junit.Assert.*
import org.junit.Test

class ChargingActivityWindowTest {
    private fun lost() = ChargingLossState().observe(4, 1000, true).observe(1, 2000, true)

    @Test fun singleAttemptDoesNotRearmButFreshLiveCanResolve() {
        val attempted = lost().observe(1, 32_000, true).copy(attempted = true)
        assertFalse(attempted.canOpenGatt(32_000))
        assertFalse(attempted.observe(2, 200_000, true).canOpenGatt(200_000))
        assertTrue(attempted.due(200_000))
        val completed = attempted.clear().observe(2, 200_001, true)
        assertFalse(completed.due(300_000))
        assertTrue(completed.observe(4, 200_002, true).observe(1, 200_003, true)
            .observe(1, 230_003, true).canOpenGatt(230_003))
    }

    @Test fun disabledWarningAndUnknownOrOldPacketsDoNotCreateEdges() {
        val charging = ChargingLossState().observe(4, 10_000, true)
        assertEquals(charging, charging.observe(1, 9_999, true))
        assertEquals(charging, charging.observe(0, 11_000, true))
        val disabled = charging.observe(1, 12_000, false)
        assertFalse(disabled.observe(1, 42_000, true).canOpenGatt(42_000))
        assertFalse(lost().observe(2, 32_000, false).due(32_000))
    }
}
