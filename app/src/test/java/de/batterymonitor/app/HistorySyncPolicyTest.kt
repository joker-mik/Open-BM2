package de.batterymonitor.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistorySyncPolicyTest {
    private val now = 35L * 24L * 60L * 60_000L + 1_000_000L

    @Test fun missingPreferenceDefaultsToMotorStartButSavedModesArePreserved() {
        assertEquals(HistorySyncMode.CHARGING, HistorySyncMode.fromStored(null))
        for (mode in HistorySyncMode.entries) {
            assertEquals(mode, HistorySyncMode.fromStored(mode.storedValue))
        }
        assertEquals(HistorySyncMode.NEVER, HistorySyncMode.fromStored("invalid"))
        val defaults = de.batterymonitor.app.background.HistorySyncConfiguration()
        assertEquals(HistorySyncMode.CHARGING, defaults.mode)
        assertTrue(defaults.preventBufferLoss)
    }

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

    @Test fun alwaysKeepsContactRequestPendingUntilAReaderCanHandleIt() {
        assertEquals(HistorySyncReason.REACHABLE,
            historySyncReason(HistorySyncMode.ALWAYS, now, now - 1000, now - 120_000L, now - 120_000L,
                charging = false, pendingChargeStart = false, pendingChargeEnd = false,
                safetyEnabled = false, pendingReachability = true))
        assertNull(historySyncReason(HistorySyncMode.ALWAYS, now, now - 1000, now - 20_000L, now - 120_000L,
            charging = false, pendingChargeStart = false, pendingChargeEnd = false,
            safetyEnabled = false, pendingReachability = true))
        assertNull(historySyncReason(HistorySyncMode.NEVER, now, null, null, null,
            charging = false, pendingChargeStart = false, pendingChargeEnd = false,
            safetyEnabled = true, pendingReachability = true))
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
        assertFalse(historyBufferSafetyReached(now, now - 28L * 24L * 60L * 60_000L))
        assertTrue(historyBufferSafetyReached(now, now - 28L * 24L * 60L * 60_000L - HISTORY_ESTIMATED_SAMPLE_INTERVAL_MS))
        assertTrue(historyBufferSafetyReached(now, null))
        assertEquals(
            HistorySyncReason.BUFFER_SAFETY,
            historySyncReason(HistorySyncMode.CHARGING, now, now - 5_000L, null,
                now - 28L * 24L * 60L * 60_000L - HISTORY_ESTIMATED_SAMPLE_INTERVAL_MS,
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

    @Test fun freshEdgesBypassPreviousAttemptCooldownInBothAutomaticModes() {
        for (mode in listOf(HistorySyncMode.ALWAYS, HistorySyncMode.CHARGING)) {
            assertEquals(if (mode == HistorySyncMode.CHARGING) HistorySyncReason.CHARGING_STARTED else null,
                historySyncReason(mode, now, now - 1000, now - 5000, now - 5000,
                    charging = true, pendingChargeStart = true, pendingChargeEnd = false,
                    safetyEnabled = false, newChargeEdge = true))
            assertEquals(HistorySyncReason.CHARGING_ENDED,
                historySyncReason(mode, now, now - 1000, now - 5000, now - 5000,
                    charging = false, pendingChargeStart = false, pendingChargeEnd = true,
                    safetyEnabled = false, newChargeEdge = true))
            assertNull(historySyncReason(mode, now, now - 1000, now - 5000, null,
                charging = false, pendingChargeStart = false, pendingChargeEnd = true,
                safetyEnabled = false, newChargeEdge = false))
        }
        assertNull(historySyncReason(HistorySyncMode.NEVER, now, null, null, null,
            charging = true, pendingChargeStart = true, pendingChargeEnd = false,
            safetyEnabled = false, newChargeEdge = true))
    }

    @Test fun onlyMotorStartModeCreatesStartEdges() {
        for (mode in HistorySyncMode.entries) {
            val charging = HistoryChargingEdges().observe(1, 1000L, mode).observe(4, 2000L, mode)
            assertEquals(mode == HistorySyncMode.CHARGING, charging.startAt > 0L)
            val ended = charging.observe(2, 3000L, mode)
            assertEquals(mode != HistorySyncMode.NEVER, ended.endAt > 0L)
        }
    }

    @Test fun crankPlanSeparatesAllThreeModesAndBufferSafety() {
        for (reason in HistorySyncReason.entries) {
            assertEquals(AutomaticCrankRead.NONE, automaticCrankRead(HistorySyncMode.NEVER, reason, true))
            assertFalse(automaticHistoryReasonAllowed(HistorySyncMode.NEVER, reason, true))
        }
        assertFalse(automaticHistoryReasonAllowed(HistorySyncMode.ALWAYS, HistorySyncReason.CHARGING_STARTED, false))
        for (reason in listOf(HistorySyncReason.REACHABLE, HistorySyncReason.CHARGING_ENDED)) {
            assertEquals(AutomaticCrankRead.AFTER_HISTORY, automaticCrankRead(HistorySyncMode.ALWAYS, reason, false))
        }
        assertEquals(AutomaticCrankRead.BEFORE_HISTORY, automaticCrankRead(HistorySyncMode.CHARGING, HistorySyncReason.CHARGING_STARTED, true))
        assertEquals(AutomaticCrankRead.NONE, automaticCrankRead(HistorySyncMode.CHARGING, HistorySyncReason.CHARGING_STARTED, false))
        assertEquals(AutomaticCrankRead.NONE, automaticCrankRead(HistorySyncMode.CHARGING, HistorySyncReason.CHARGING_ENDED, true))
        assertEquals(AutomaticCrankRead.AFTER_HISTORY, automaticCrankRead(HistorySyncMode.CHARGING, HistorySyncReason.BUFFER_SAFETY, false))
        assertTrue(automaticHistoryReasonAllowed(HistorySyncMode.CHARGING, HistorySyncReason.BUFFER_SAFETY, true))
        assertFalse(automaticHistoryReasonAllowed(HistorySyncMode.CHARGING, HistorySyncReason.BUFFER_SAFETY, false))
    }

    @Test fun laterEdgeSurvivesOlderHistoryCommit() {
        val start = HistoryChargingEdges().observe(1, 1000).observe(4, 2000)
        assertTrue(start.isNew(HistorySyncReason.CHARGING_STARTED))
        val reading = start.markAttempt(HistorySyncReason.CHARGING_STARTED)
        assertFalse(reading.isNew(HistorySyncReason.CHARGING_STARTED))
        val ended = reading.observe(2, 3000)
        val committed = ended.coveredThrough(2500)
        assertTrue(committed.isNew(HistorySyncReason.CHARGING_ENDED))
        assertEquals(3000L, committed.endAt)
        assertEquals(0L, committed.coveredThrough(3500).endAt)
        assertEquals(committed, committed.observe(4, 2000))
        assertEquals(committed, committed.observe(0, 4000))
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
        val farFutureNow = now + 50L * 24L * 60L * 60_000L
        val veryOld = estimatedPendingHistory(farFutureNow, farFutureNow - 45L * 24L * 60L * 60_000L)
        assertEquals(25_200L, veryOld?.stillOnDeviceAtMost)
        assertTrue(veryOld?.mayHaveOverwrittenOldData == true)
    }

}
