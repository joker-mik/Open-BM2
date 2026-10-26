package de.batterymonitor.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargeTestPresentationTest {
    @Test fun stageSpecificLowLimitsAreApplied() {
        assertEquals(ChargeVoltageRating.NORMAL, chargeVoltageRating(13.2f, highRpm = false))
        assertEquals(ChargeVoltageRating.LOW, chargeVoltageRating(13.2f, highRpm = true))
        assertEquals(ChargeVoltageRating.HIGH, chargeVoltageRating(14.71f, highRpm = false))
    }

    @Test fun overallEvaluationUsesWorstObservedBand() {
        assertEquals(
            ChargeVoltageRating.HIGH,
            evaluateChargeVoltages(14.8f, 14.2f).overall,
        )
        assertEquals(
            ChargeVoltageRating.LOW,
            evaluateChargeVoltages(13.2f, 13.3f).overall,
        )
        assertEquals(
            ChargeVoltageRating.NORMAL,
            evaluateChargeVoltages(14.2f, 14.4f).overall,
        )
    }

    @Test fun precheckRequiresFreshChargingStatus() {
        assertFalse(chargePrecheckNeedsWarning(4, 95_000L, 100_000L))
        assertTrue(chargePrecheckNeedsWarning(1, 95_000L, 100_000L))
        assertTrue(chargePrecheckNeedsWarning(4, 80_000L, 100_000L))
        assertTrue(chargePrecheckNeedsWarning(null, null, 100_000L))
    }
}
