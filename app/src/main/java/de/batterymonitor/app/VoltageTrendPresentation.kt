package de.batterymonitor.app

import kotlin.math.ceil
import kotlin.math.floor

internal const val LIVE_CHART_GAP_MILLIS = 30_000L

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
