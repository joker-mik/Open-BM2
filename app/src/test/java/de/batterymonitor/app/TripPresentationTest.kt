package de.batterymonitor.app

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class TripPresentationTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private fun epoch(iso: String) = Instant.parse(iso).toEpochMilli()
    private fun trip(start: String, end: String) = TripRecord(epoch(start), epoch(end), ((epoch(end) - epoch(start)) / 60_000L).toInt())

    @Test fun dateFormatHasLeadingZeroesAndFullYear() {
        assertEquals("02.03.2026", formatTripDay(LocalDate.of(2026, 3, 2)))
        assertEquals("22.10.2026", formatTripDay(LocalDate.of(2026, 10, 22)))
    }

    @Test fun germanTimesHaveUhrAndUseLocalTime() {
        assertEquals("09:56 Uhr", formatTripTime(epoch("2026-10-22T07:56:00Z"), berlin, true))
        assertEquals("09:56", formatTripTime(epoch("2026-10-22T07:56:00Z"), berlin, false))
    }

    @Test fun marksOnlyDaysThatActuallyHaveTripsAndCountsThem() {
        val one = trip("2026-10-21T08:00:00Z", "2026-10-21T08:10:00Z")
        val two = trip("2026-10-22T07:00:00Z", "2026-10-22T07:20:00Z")
        val three = trip("2026-10-22T09:00:00Z", "2026-10-22T09:02:00Z")
        val counts = tripDaysWithCounts(listOf(one, two, three), berlin)
        assertEquals(mapOf(LocalDate.of(2026, 10, 21) to 1, LocalDate.of(2026, 10, 22) to 2), counts)
        assertFalse(counts.containsKey(LocalDate.of(2026, 10, 23)))
    }

    @Test fun selectingDayFiltersAndClearingRestoresAllInReverseChronologicalOrder() {
        val old = trip("2026-10-21T08:00:00Z", "2026-10-21T08:10:00Z")
        val early = trip("2026-10-22T07:00:00Z", "2026-10-22T07:20:00Z")
        val late = trip("2026-10-22T09:00:00Z", "2026-10-22T09:02:00Z")
        val source = listOf(early, old, late)
        assertEquals(listOf(late, early), filterTripsByDay(source, LocalDate.of(2026, 10, 22), berlin))
        assertEquals(listOf(late, early, old), filterTripsByDay(source, null, berlin))
        assertEquals(listOf(early, old, late), source)
    }

    @Test fun localDayNotUtcDayDeterminesFilter() {
        val lateUtc = trip("2026-10-21T22:30:00Z", "2026-10-21T22:40:00Z")
        assertEquals(LocalDate.of(2026, 10, 22), tripStartDay(lateUtc, berlin))
        assertEquals(listOf(lateUtc), filterTripsByDay(listOf(lateUtc), LocalDate.of(2026, 10, 22), berlin))
        assertTrue(filterTripsByDay(listOf(lateUtc), LocalDate.of(2026, 10, 21), berlin).isEmpty())
    }

    @Test fun overnightTripBelongsToStartDayAndShowsEndDate() {
        val overnight = trip("2026-10-21T21:50:00Z", "2026-10-21T22:10:00Z")
        assertEquals(LocalDate.of(2026, 10, 21), tripStartDay(overnight, berlin))
        assertEquals("22.10.2026 · 00:10 Uhr", formatTripEnd(overnight, berlin, true))
        assertEquals(setOf(LocalDate.of(2026, 10, 21)), tripDaysWithCounts(listOf(overnight), berlin).keys)
    }

    @Test fun daylightSavingTransitionDoesNotSplitLocalDayOrChangeStoredDuration() {
        val acrossClockChange = trip("2026-10-25T00:50:00Z", "2026-10-25T01:10:00Z")
        assertEquals(20, acrossClockChange.durationMinutes)
        assertEquals(LocalDate.of(2026, 10, 25), tripStartDay(acrossClockChange, berlin))
        assertEquals("02:50 Uhr", formatTripTime(acrossClockChange.startMillis, berlin, true))
        assertEquals("02:10 Uhr", formatTripEnd(acrossClockChange, berlin, true))
    }

    @Test fun calendarHasMondayFirstPaddingAndLeapDay() {
        val february = tripCalendarCells(YearMonth.of(2024, 2))
        assertEquals(35, february.size)
        assertNull(february[0]); assertNull(february[1]); assertNull(february[2])
        assertEquals(LocalDate.of(2024, 2, 1), february[3])
        assertEquals(LocalDate.of(2024, 2, 29), february.filterNotNull().last())
        assertEquals(29, february.filterNotNull().size)
        val august = tripCalendarCells(YearMonth.of(2026, 8))
        assertEquals(42, august.size)
        assertEquals(31, august.filterNotNull().distinct().size)
    }

    @Test fun calendarOpensAtSelectionOtherwiseMostRecentRecording() {
        val today = LocalDate.of(2026, 10, 22)
        val records = setOf(LocalDate.of(2026, 8, 1), LocalDate.of(2026, 9, 30))
        assertEquals(YearMonth.of(2026, 9), initialTripCalendarMonth(null, records, today))
        assertEquals(YearMonth.of(2026, 8), initialTripCalendarMonth(LocalDate.of(2026, 8, 1), records, today))
        assertEquals(YearMonth.of(2026, 10), initialTripCalendarMonth(null, emptySet(), today))
    }

    @Test fun emptyAndMissingDayNeverInventTrips() {
        assertTrue(tripDaysWithCounts(emptyList(), berlin).isEmpty())
        assertTrue(filterTripsByDay(emptyList(), null, berlin).isEmpty())
        val one = trip("2026-10-22T08:00:00Z", "2026-10-22T08:10:00Z")
        assertTrue(filterTripsByDay(listOf(one), LocalDate.of(2026, 10, 20), berlin).isEmpty())
    }
}
