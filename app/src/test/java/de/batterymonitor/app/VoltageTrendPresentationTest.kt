package de.batterymonitor.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoltageTrendPresentationTest {
    @Test fun scaleExpandsAboveFifteenVolts() {
        val points = listOf(
            VoltagePoint(1L, 13.5f),
            VoltagePoint(2L, 17.63f),
        )
        val scale = voltageChartScale(points)
        assertTrue(scale.maxVoltage >= 18f)
        assertTrue(scale.maxVoltage > 17.63f)
    }

    @Test fun normalRangeKeepsUsefulNineToFifteenBaseline() {
        val scale = voltageChartScale(listOf(VoltagePoint(1L, 12.6f), VoltagePoint(2L, 14.4f)))
        assertEquals(9f, scale.minVoltage, 0.001f)
        assertEquals(15f, scale.maxVoltage, 0.001f)
    }

    @Test fun longLiveGapBreaksTheLine() {
        val a = VoltagePoint(1_000L, 13.5f)
        val b = VoltagePoint(1_000L + LIVE_CHART_GAP_MILLIS + 1, 10.62f)
        assertTrue(liveChartBreaksBetween(a, b))
        assertFalse(liveChartBreaksBetween(a, VoltagePoint(2_000L, 13.4f)))
    }
}
