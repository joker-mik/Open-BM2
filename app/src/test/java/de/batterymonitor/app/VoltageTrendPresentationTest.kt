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

    @Test fun absoluteMinuteTicksMoveWithMeasurementsOnEachUpdate() {
        val start = 600_000L + 15_000L
        val end = start + LIVE_CHART_WINDOW_MILLIS
        val ticks = liveChartTimeTicks(start, end)
        assertEquals(listOf(660_000L, 720_000L, 780_000L, 840_000L, 900_000L), ticks.map { it.timeMillis })
        assertEquals(listOf(720_000L, 840_000L), ticks.filter { it.showLabel }.map { it.timeMillis })
        val nextStart = start + 1_000L
        val nextEnd = end + 1_000L
        assertEquals(ticks, liveChartTimeTicks(nextStart, nextEnd))
        val tick = ticks[1].timeMillis
        val oldX = liveChartTimeFraction(tick, start, end)
        val newX = liveChartTimeFraction(tick, nextStart, nextEnd)
        assertEquals(1_000f / LIVE_CHART_WINDOW_MILLIS, oldX - newX, 0.00001f)
        val measurement = tick + 10_000L
        assertEquals(oldX - newX,
            liveChartTimeFraction(measurement, start, end) - liveChartTimeFraction(measurement, nextStart, nextEnd),
            0.00001f)
    }

    @Test fun minuteTicksEnterAndLeaveWindowAtActualBoundaries() {
        val start = 600_000L
        val end = start + LIVE_CHART_WINDOW_MILLIS
        val ticks = liveChartTimeTicks(start, end)
        assertEquals(start, ticks.first().timeMillis)
        assertEquals(end, ticks.last().timeMillis)
        assertEquals(0f, liveChartTimeFraction(start, start, end), 0.001f)
        assertEquals(1f, liveChartTimeFraction(end, start, end), 0.001f)
        val shifted = liveChartTimeTicks(start + 1L, end + 1L)
        assertEquals(start + 60_000L, shifted.first().timeMillis)
        assertEquals(end, shifted.last().timeMillis)
        assertEquals(listOf(720_000L, 840_000L), shifted.filter { it.showLabel }.map { it.timeMillis })
    }

    @Test fun longLiveGapBreaksTheLine() {
        val a = VoltagePoint(1_000L, 13.5f)
        val b = VoltagePoint(1_000L + LIVE_CHART_GAP_MILLIS + 1, 10.62f)
        assertTrue(liveChartBreaksBetween(a, b))
        assertFalse(liveChartBreaksBetween(a, VoltagePoint(2_000L, 13.4f)))
    }
}
