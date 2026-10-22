package de.batterymonitor.app

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val TripDateFormat = DateTimeFormatter.ofPattern("dd.MM.uuuu", Locale.GERMANY)
private val TripTimeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

/** A trip belongs to the local day on which it started, including overnight trips. */
internal fun tripStartDay(trip: TripRecord, zone: ZoneId): LocalDate =
    Instant.ofEpochMilli(trip.startMillis).atZone(zone).toLocalDate()

internal fun formatTripDay(day: LocalDate): String = TripDateFormat.format(day)

internal fun formatTripTime(timeMillis: Long, zone: ZoneId, german: Boolean): String =
    TripTimeFormat.format(Instant.ofEpochMilli(timeMillis).atZone(zone)) + if (german) " Uhr" else ""

internal fun formatTripEnd(trip: TripRecord, zone: ZoneId, german: Boolean): String {
    val endDay = Instant.ofEpochMilli(trip.endMillis).atZone(zone).toLocalDate()
    val datePrefix = if (endDay == tripStartDay(trip, zone)) "" else "${formatTripDay(endDay)} · "
    return datePrefix + formatTripTime(trip.endMillis, zone, german)
}

internal fun tripDaysWithCounts(trips: List<TripRecord>, zone: ZoneId): Map<LocalDate, Int> =
    trips.groupingBy { tripStartDay(it, zone) }.eachCount()

internal fun filterTripsByDay(trips: List<TripRecord>, day: LocalDate?, zone: ZoneId): List<TripRecord> =
    trips.asSequence().filter { day == null || tripStartDay(it, zone) == day }
        .sortedWith(compareByDescending<TripRecord> { it.startMillis }.thenByDescending { it.endMillis }).toList()

/** Monday-first full weeks. Null cells are blank padding, never invented dates. */
internal fun tripCalendarCells(month: YearMonth): List<LocalDate?> {
    val offset = month.atDay(1).dayOfWeek.value - 1
    val cellCount = ((offset + month.lengthOfMonth() + 6) / 7) * 7
    return List(cellCount) { index ->
        val day = index - offset + 1
        if (day in 1..month.lengthOfMonth()) month.atDay(day) else null
    }
}

internal fun initialTripCalendarMonth(selectedDay: LocalDate?, recordedDays: Set<LocalDate>, today: LocalDate): YearMonth =
    YearMonth.from(selectedDay ?: recordedDays.maxOrNull() ?: today)
