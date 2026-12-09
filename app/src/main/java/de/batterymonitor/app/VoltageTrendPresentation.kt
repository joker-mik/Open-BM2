package de.batterymonitor.app

import kotlin.math.ceil
import kotlin.math.floor

internal const val LIVE_CHART_GAP_MILLIS = 30_000L
internal const val LIVE_CHART_WINDOW_MILLIS = 5 * 60_000L
private const val LIVE_CHART_TICK_MILLIS = 60_000L
private const val LIVE_CHART_LABEL_MILLIS = 2 * LIVE_CHART_TICK_MILLIS

internal data class LiveChartTimeTick(val timeMillis: Long, val showLabel: Boolean)

/** Absolute minute boundaries enter/leave the rolling window rather than
 * being pinned to fixed screen coordinates. Label cadence is stable too. */
internal fun liveChartTimeTicks(start: Long, end: Long): List<LiveChartTimeTick> {
    if (end <= start) return emptyList()
    val remainder = Math.floorMod(start, LIVE_CHART_TICK_MILLIS)
    val first = if (remainder == 0L) start else start + LIVE_CHART_TICK_MILLIS - remainder
    return buildList {
        var tick = first
        while (tick <= end) {
            add(LiveChartTimeTick(tick, Math.floorMod(tick, LIVE_CHART_LABEL_MILLIS) == 0L))
            tick += LIVE_CHART_TICK_MILLIS
        }
    }
}

/** Shared by the measured points and minute ticks. */
internal fun liveChartTimeFraction(timeMillis: Long, start: Long, end: Long): Float =
    if (end <= start) 0f else ((timeMillis - start).toDouble() / (end - start)).toFloat().coerceIn(0f, 1f)

internal data class VoltageChartScale(
    val minVoltage: Float,
    val maxVoltage: Float,
    val ticks: List<Float>,
)

internal fun voltageChartScale(points: List<VoltagePoint>): VoltageChartScale {
    val values = points.map { it.voltage }.filter { it.isFinite() }
    val observedMin = values.minOrNull() ?: 9f
    val observedMax = values.maxOrNull() ?: 15f

    val minVoltage = minOf(9f, floor((observedMin - 0.25f) * 2f) / 2f)
    var maxVoltage = maxOf(15f, ceil((observedMax + 0.25f) * 2f) / 2f)
    if (maxVoltage - minVoltage < 2f) maxVoltage = minVoltage + 2f

    val span = maxVoltage - minVoltage
    val step = when {
        span <= 4f -> 1f
        span <= 8f -> 2f
        else -> 3f
    }
    val ticks = buildList {
        var value = ceil(minVoltage / step) * step
        while (value <= maxVoltage + 0.001f) {
            add(value)
            value += step
        }
    }
    return VoltageChartScale(minVoltage, maxVoltage, ticks)
}

internal fun liveChartBreaksBetween(previous: VoltagePoint?, current: VoltagePoint): Boolean =
    previous == null ||
        current.timeMillis <= previous.timeMillis ||
        current.timeMillis - previous.timeMillis > LIVE_CHART_GAP_MILLIS
