package de.batterymonitor.app

import de.batterymonitor.app.protocol.HistorySample
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal const val HISTORY_SLOT_MILLIS = 120_000L

internal val HistoryDefaultSocCurve = listOf(
    12.90f, 12.80f, 12.70f, 12.60f, 12.50f, 12.40f,
    12.30f, 12.20f, 12.10f, 12.00f, 11.90f,
)

internal data class HistoryChartPoint(
    val timeMillis: Long,
    val voltage: Float,
    val soc: Float,
    val eventType: Int,
    val generation: Int = 0,
)

/**
 * History E3 contains the measured voltage but no independently confirmed historic SOC value.
 * SOC for the chart is therefore derived from the currently known E9 voltage/SOC curve, or
 * from the app's standard curve if no valid E9 table is cached.
 */
internal fun historyChartPoints(
    samples: List<HistorySample>,
    anchorMillis: Long?,
    socCurve: List<Float>?,
): List<HistoryChartPoint> {
    val anchor = anchorMillis ?: return emptyList()
    return samples.asSequence()
        .map {
            HistoryChartPoint(
                timeMillis = anchor - it.slotIndex * HISTORY_SLOT_MILLIS,
                voltage = it.voltage,
                soc = historySocFromVoltage(it.voltage, socCurve),
                eventType = it.eventType,
                generation = 0,
            )
        }
        .sortedBy { it.timeMillis }
        .toList()
}

internal fun storedHistoryChartPoints(
    points: List<StoredHistoryPoint>,
    socCurve: List<Float>?,
): List<HistoryChartPoint> =
    points.asSequence()
        .map {
            HistoryChartPoint(
                timeMillis = it.timeMillis,
                voltage = it.voltage,
                soc = historySocFromVoltage(it.voltage, socCurve),
                eventType = it.eventType,
                generation = it.generation,
            )
        }
        .sortedBy { it.timeMillis }
        .toList()

internal fun historySocFromVoltage(voltage: Float, socCurve: List<Float>?): Float {
    val curve = normalizedHistorySocCurve(socCurve)
    if (voltage >= curve.first()) return 100f
    if (voltage <= curve.last()) return 0f
    for (index in 0 until curve.lastIndex) {
        val highVoltage = curve[index]
        val lowVoltage = curve[index + 1]
        if (voltage <= highVoltage && voltage >= lowVoltage) {
            val highSoc = 100f - index * 10f
            val lowSoc = highSoc - 10f
            if (highVoltage <= lowVoltage) return lowSoc
            val fraction = (voltage - lowVoltage) / (highVoltage - lowVoltage)
            return lowSoc + fraction * 10f
        }
    }
    return 0f
}

private fun normalizedHistorySocCurve(curve: List<Float>?): List<Float> {
    if (curve == null || curve.size != 11 || curve.any { !it.isFinite() }) return HistoryDefaultSocCurve
    if (curve.zipWithNext().any { (high, low) -> high < low }) return HistoryDefaultSocCurve
    return curve
}

internal fun historyRecordedDays(points: List<HistoryChartPoint>, zone: ZoneId): Set<LocalDate> =
    points.asSequence().map { Instant.ofEpochMilli(it.timeMillis).atZone(zone).toLocalDate() }.toSet()

internal fun historyPointsInRange(
    points: List<HistoryChartPoint>,
    startDay: LocalDate,
    days: Int,
    zone: ZoneId,
): List<HistoryChartPoint> {
    require(days > 0)
    val start = startDay.atStartOfDay(zone).toInstant().toEpochMilli()
    val endExclusive = startDay.plusDays(days.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
    return points.filter { it.timeMillis >= start && it.timeMillis < endExclusive }
}

internal fun initialHistoryStartDay(
    points: List<HistoryChartPoint>,
    days: Int,
    zone: ZoneId,
    today: LocalDate,
): LocalDate {
    require(days > 0)
    val latest = points.lastOrNull()?.let { Instant.ofEpochMilli(it.timeMillis).atZone(zone).toLocalDate() } ?: today
    return latest.minusDays((days - 1).toLong())
}

internal fun historyRangeEndDay(startDay: LocalDate, days: Int): LocalDate =
    startDay.plusDays((days - 1).coerceAtLeast(0).toLong())

internal fun formatHistoryRange(startDay: LocalDate, days: Int, german: Boolean): String {
    val locale = if (german) Locale.GERMANY else Locale.ENGLISH
    val formatter = DateTimeFormatter.ofPattern("dd.MM.uuuu", locale)
    if (days <= 1) return startDay.format(formatter)
    return "${startDay.format(formatter)} – ${historyRangeEndDay(startDay, days).format(formatter)}"
}

internal fun nearestHistoryPoint(points: List<HistoryChartPoint>, targetMillis: Long): HistoryChartPoint? {
    if (points.isEmpty()) return null
    val exact = points.binarySearchBy(targetMillis) { it.timeMillis }
    if (exact >= 0) return points[exact]
    val insertion = -exact - 1
    if (insertion <= 0) return points.first()
    if (insertion >= points.size) return points.last()
    val before = points[insertion - 1]
    val after = points[insertion]
    return if (targetMillis - before.timeMillis <= after.timeMillis - targetMillis) before else after
}
