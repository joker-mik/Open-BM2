package de.batterymonitor.app

import de.batterymonitor.app.protocol.HistorySample
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryPresentationTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private fun sample(slot: Int, voltage: Float) = HistorySample(slot, voltage, 1, 0x111, 2.73f, 1, 0L)

    @Test fun historySlotsBecomeAscendingAbsoluteTimes() {
        val anchor = Instant.parse("2026-10-22T12:00:00Z").toEpochMilli()
        val points = historyChartPoints(listOf(sample(0, 12.7f), sample(2, 12.5f), sample(1, 12.6f)), anchor, null)
        assertEquals(listOf(anchor - 240_000L, anchor - 120_000L, anchor), points.map { it.timeMillis })
        assertEquals(listOf(12.5f, 12.6f, 12.7f), points.map { it.voltage })
    }

    @Test fun socUsesCurveAndInterpolatesBetweenTenPercentSteps() {
        assertEquals(100f, historySocFromVoltage(13.2f, HistoryDefaultSocCurve), 0.001f)
        assertEquals(75f, historySocFromVoltage(12.65f, HistoryDefaultSocCurve), 0.01f)
        assertEquals(0f, historySocFromVoltage(11.5f, HistoryDefaultSocCurve), 0.001f)
    }

    @Test fun builtInBatteryTypesIgnoreTheCustomE9Table() {
        val custom = HistoryDefaultSocCurve
        val lead = requireNotNull(historySocCurveForBatteryType(1, custom))
        val agm = requireNotNull(historySocCurveForBatteryType(2, custom))
        assertEquals(HistoryLeadAcidSocCurve, lead)
        assertEquals(HistoryAgmSocCurve, agm)
        assertEquals(100f, requireNotNull(estimateHistorySoc(12.76f, lead)), 0.001f)
        assertEquals(100f, requireNotNull(estimateHistorySoc(12.77f, lead)), 0.001f)
        assertEquals(83.0769f, requireNotNull(estimateHistorySoc(12.77f, agm)), 0.01f)
        assertEquals(87f, requireNotNull(estimateHistorySoc(12.77f, custom)), 0.01f)
        assertEquals(lead, historySocCurveForBatteryType(1, null))
        assertEquals(agm, historySocCurveForBatteryType(2, listOf(12f)))
        assertTrue(historySocCurveFingerprint(lead) != historySocCurveFingerprint(custom))
    }

    @Test fun customUsesValidatedE9AndUnknownTypeDoesNotClaimAKnownCurve() {
        val custom = HistoryDefaultSocCurve.map { it + 0.05f }
        assertEquals(custom, historySocCurveForBatteryType(3, custom))
        assertTrue(historySocCurveForBatteryType(3, null) == null)
        assertTrue(historySocCurveForBatteryType(3, listOf(12f)) == null)
        assertTrue(historySocCurveForBatteryType(null, custom) == null)
        assertTrue(historySocCurveForBatteryType(99, custom) == null)
    }

    @Test fun invalidCurveFallsBackToStandardCurve() {
        assertEquals(
            historySocFromVoltage(12.45f, HistoryDefaultSocCurve),
            historySocFromVoltage(12.45f, listOf(12f, 13f)),
            0.001f,
        )
    }

    @Test fun strictSocEstimatorRequiresValidE9Curve() {
        assertEquals(75f, requireNotNull(estimateHistorySoc(12.65f, HistoryDefaultSocCurve)), 0.01f)
        assertTrue(estimateHistorySoc(12.65f, listOf(12f, 13f)) == null)
    }

    @Test fun curveFingerprintIsStableAtCentivoltResolution() {
        val slightlyNoisy = HistoryDefaultSocCurve.map { it + 0.00001f }
        assertEquals(
            historySocCurveFingerprint(HistoryDefaultSocCurve),
            historySocCurveFingerprint(slightlyNoisy),
        )
    }

    @Test fun storedHistoryUsesPersistedSocBeforeCurrentCurve() {
        val stored = StoredHistoryPoint(
            deviceAddress = "AA:BB:CC:DD:EE:FF",
            deviceSerial = "AABBCCDDEEFF",
            generation = 1,
            timeMillis = 1_000L,
            voltage = 12.5f,
            estimatedSoc = 42f,
            socCurveFingerprint = "curve",
            unknownNibble = 1,
            secondaryRaw = 0x111,
            secondaryVoltage = 2.73f,
            startVoltage = null,
            startRating = null,
            eventType = 1,
            rawValue = 1L,
            firstSeenAtMillis = 1_000L,
            lastSeenAtMillis = 1_000L,
        )
        assertEquals(42f, storedHistoryChartPoints(listOf(stored), HistoryDefaultSocCurve).single().soc, 0.001f)
    }

    @Test fun rangeUsesLocalCalendarDaysAcrossDst() {
        val points = listOf(
            HistoryChartPoint(Instant.parse("2026-10-24T21:59:00Z").toEpochMilli(), 12.4f, 50f, 1),
            HistoryChartPoint(Instant.parse("2026-10-24T22:01:00Z").toEpochMilli(), 12.5f, 60f, 1),
            HistoryChartPoint(Instant.parse("2026-10-25T22:59:00Z").toEpochMilli(), 12.6f, 70f, 1),
            HistoryChartPoint(Instant.parse("2026-10-25T23:01:00Z").toEpochMilli(), 12.7f, 80f, 1),
        )
        val visible = historyPointsInRange(points, LocalDate.of(2026, 10, 25), 1, berlin)
        assertEquals(2, visible.size)
        assertEquals(listOf(12.5f, 12.6f), visible.map { it.voltage })
    }

    @Test fun recordedDaysMarkOnlyDaysWithSamples() {
        val points = listOf(
            HistoryChartPoint(Instant.parse("2026-10-21T22:30:00Z").toEpochMilli(), 12.4f, 50f, 1),
            HistoryChartPoint(Instant.parse("2026-10-22T10:00:00Z").toEpochMilli(), 12.5f, 60f, 1),
        )
        val days = historyRecordedDays(points, berlin)
        assertEquals(setOf(LocalDate.of(2026, 10, 22)), days)
    }

    @Test fun initialWindowEndsOnMostRecentRecordedDay() {
        val points = listOf(
            HistoryChartPoint(Instant.parse("2026-10-22T10:00:00Z").toEpochMilli(), 12.5f, 60f, 1),
        )
        assertEquals(LocalDate.of(2026, 10, 16), initialHistoryStartDay(points, 7, berlin, LocalDate.of(2030, 1, 1)))
    }

    @Test fun nearestPointFollowsFingerTime() {
        val points = listOf(
            HistoryChartPoint(1_000L, 12f, 20f, 1),
            HistoryChartPoint(3_000L, 13f, 80f, 1),
        )
        assertEquals(3_000L, nearestHistoryPoint(points, 2_600L)?.timeMillis)
        assertTrue(nearestHistoryPoint(emptyList(), 2_600L) == null)
    }

    @Test fun weakStartDaysUseStoredStartVoltage() {
        val weak = StoredHistoryPoint(
            deviceAddress = "AA:BB:CC:DD:EE:FF",
            deviceSerial = "AABBCCDDEEFF",
            generation = 1,
            timeMillis = Instant.parse("2026-10-26T10:00:00Z").toEpochMilli(),
            voltage = 14.2f,
            estimatedSoc = 80f,
            socCurveFingerprint = "curve",
            unknownNibble = 1,
            secondaryRaw = 927,
            secondaryVoltage = 9.27f,
            startVoltage = 9.27f,
            startRating = 2,
            eventType = 2,
            rawValue = 1L,
            firstSeenAtMillis = 1L,
            lastSeenAtMillis = 1L,
        )
        val ok = weak.copy(
            timeMillis = Instant.parse("2026-10-27T10:00:00Z").toEpochMilli(),
            secondaryRaw = 980,
            secondaryVoltage = 9.80f,
            startVoltage = 9.80f,
            rawValue = 2L,
        )
        val other = ok.copy(deviceAddress = "AA:00:00:00:00:00", timeMillis = ok.timeMillis + 1)
        val stop = ok.copy(eventType = 3, timeMillis = ok.timeMillis + 2)
        assertEquals(ok, latestHistoryStart(listOf(other, stop, ok, weak), ok.deviceAddress.lowercase()))
        assertEquals(null, latestHistoryStart(listOf(other, stop), ok.deviceAddress))
        assertEquals(
            setOf(Instant.ofEpochMilli(weak.timeMillis).atZone(berlin).toLocalDate()),
            historyWeakStartDays(listOf(weak, ok), berlin),
        )
    }
}
