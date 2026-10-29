package de.batterymonitor.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistorySyncPolicyTest {
    private val now = 35L * 24L * 60L * 60_000L + 1_000_000L

    @Test fun neverDoesNotAutomaticallyOpenGatt() {
        for (charging in listOf(false, true)) {
            assertNull(historySyncReason(
                mode = HistorySyncMode.NEVER,
                nowMillis = now,
                lastSeenMillis = null,
                lastAttemptMillis = null,
                lastSuccessMillis = null,
                charging = charging,
                pendingChargeStart = true,
                pendingChargeEnd = true,
                safetyEnabled = true,
            ))
        }
    }

    @Test fun alwaysStartsOnArrivalButRateLimitsContinuousPresence() {
        assertEquals(
            HistorySyncReason.REACHABLE,
            historySyncReason(HistorySyncMode.ALWAYS, now, null, null, now - 10_000,
                charging = false, pendingChargeStart = false, pendingChargeEnd = false, safetyEnabled = false),
        )
        assertNull(historySyncReason(HistorySyncMode.ALWAYS, now, now - 10_000, now - 5 * 60_000L, null,
            charging = false, pendingChargeStart = false, pendingChargeEnd = false, safetyEnabled = false))
        assertEquals(
            HistorySyncReason.REACHABLE,
            historySyncReason(HistorySyncMode.ALWAYS, now, now - 10_000, now - 16 * 60_000L, null,
                charging = false, pendingChargeStart = false, pendingChargeEnd = false, safetyEnabled = false),
        )
    }

    @Test fun chargingModeSyncsOnStartAndAfterChargingEnds() {
        assertEquals(
            HistorySyncReason.CHARGING_STARTED,
            historySyncReason(HistorySyncMode.CHARGING, now, now - 1000L, null, now - 60_000L,
                charging = true, pendingChargeStart = true, pendingChargeEnd = false, safetyEnabled = false),
        )
        assertEquals(
            HistorySyncReason.CHARGING_ENDED,
            historySyncReason(HistorySyncMode.CHARGING, now, now - 1000L, null, now - 60_000L,
                charging = false, pendingChargeStart = false, pendingChargeEnd = true, safetyEnabled = false),
        )
        assertNull(historySyncReason(HistorySyncMode.CHARGING, now, now - 1000L, null, now - 60_000L,
            charging = false, pendingChargeStart = false, pendingChargeEnd = false, safetyEnabled = false))
    }

    @Test fun bufferThresholdIsEstimatedAsTwentyEightDays() {
        assertEquals(20_160, HISTORY_BUFFER_SAFETY_SAMPLES)
        assertFalse(historyBufferSafetyReached(now, now - 27L * 24L * 60L * 60_000L))
        assertTrue(historyBufferSafetyReached(now, now - 28L * 24L * 60L * 60_000L))
        assertTrue(historyBufferSafetyReached(now, null))
        assertEquals(
            HistorySyncReason.BUFFER_SAFETY,
            historySyncReason(HistorySyncMode.CHARGING, now, now - 5_000L, null,
                now - 28L * 24L * 60L * 60_000L,
                charging = false, pendingChargeStart = false, pendingChargeEnd = false, safetyEnabled = true),
        )
        assertNull(historySyncReason(HistorySyncMode.CHARGING, now, now - 5_000L, null,
            now - 27L * 24L * 60L * 60_000L,
            charging = false, pendingChargeStart = false, pendingChargeEnd = false, safetyEnabled = true))
    }

    @Test fun retryProtectionAlsoAppliesToChargingTriggers() {
        assertNull(historySyncReason(
            HistorySyncMode.CHARGING, now, now - 10_000L, now - 30_000L, null,
            charging = false, pendingChargeStart = false, pendingChargeEnd = true, safetyEnabled = true,
        ))
    }

    @Test fun unknownEstimateRequiresCompletedSync() {
        assertNull(estimatedUnknownHistorySamples(now, null))
        assertEquals(0L, estimatedUnknownHistorySamples(now, now + 1000L))
        assertEquals(30L, estimatedUnknownHistorySamples(now, now - 60L * 60_000L))
    }
    @Test fun pendingHistoryEstimateIsNotPretendedToBeAnExactDeviceReading() {
        assertNull(estimatedPendingHistory(now, null))
        val oneDay = estimatedPendingHistory(now, now - 24L * 60L * 60_000L)
        assertEquals(720L, oneDay?.stillOnDeviceAtMost)
        assertFalse(oneDay?.mayHaveOverwrittenOldData ?: true)
        val veryOld = estimatedPendingHistory(now, now - 45L * 24L * 60L * 60_000L)
        assertEquals(25_200L, veryOld?.stillOnDeviceAtMost)
        assertTrue(veryOld?.mayHaveOverwrittenOldData == true)
    }

    @Test fun completeManualRetrievalIsIndependentOfTheSelectedAutoMode() {
        // Automatic "Never" remains independent of a user-triggered full E7/E3 read.
        assertEquals(HistorySyncMode.NEVER, HistorySyncMode.fromStored("never"))
        assertNull(historySyncReason(
            HistorySyncMode.NEVER, now, null, null, null,
            charging = true, pendingChargeStart = true, pendingChargeEnd = true, safetyEnabled = true,
        ))
        assertEquals(HistoryManualSyncPhase.IDLE, HistoryManualSyncPhase.IDLE)
    }

}
