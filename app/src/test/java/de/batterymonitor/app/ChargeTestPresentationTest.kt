package de.batterymonitor.app

import de.batterymonitor.app.protocol.ChargeTestInfo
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
    @Test fun csvExportsOneCompletedTestWithEvaluation() {
        val csv = chargeTestCsv(
            address = "AA:BB:CC:DD:EE:FF",
            measuredAtMillis = 1_700_000_000_000L,
            result = ChargeTestInfo(
                status = 3,
                idleVoltage = 13.2f,
                highVoltage = 14.4f,
                rawHex = "FE012345",
            ),
        )
        assertEquals(2, csv.trim().lines().size)
        assertTrue(csv.startsWith("measured_at_ms,device_address,idle_voltage_v,high_rpm_voltage_v,status"))
        assertTrue(csv.contains("1700000000000,AA:BB:CC:DD:EE:FF,13.20,14.40,3,NORMAL,NORMAL,NORMAL,FE012345"))
    }

    @Test fun csvRetainsStageSpecificLowRating() {
        val csv = chargeTestCsv("11:22:33:44:55:66", 10L, ChargeTestInfo(1, 13.1f, 13.3f, "FE"))
        assertTrue(csv.contains(",13.10,13.30,1,NORMAL,LOW,LOW,FE"))
    }

    @Test fun csvWithoutCompletedResultContainsOnlyHeader() {
        val expected = "measured_at_ms,device_address,idle_voltage_v,high_rpm_voltage_v,status,idle_rating,high_rpm_rating,overall_rating,raw_hex\n"
        assertEquals(expected, chargeTestCsv("AA:BB:CC:DD:EE:FF", 1_700_000_000_000L, null))
    }

    @Test fun csvWithoutCompleteMetadataContainsOnlyHeader() {
        val expected = "measured_at_ms,device_address,idle_voltage_v,high_rpm_voltage_v,status,idle_rating,high_rpm_rating,overall_rating,raw_hex\n"
        val result = ChargeTestInfo(1, 13.1f, 13.3f, "FE")
        assertEquals(expected, chargeTestCsv("AA:BB:CC:DD:EE:FF", null, result))
        assertEquals(expected, chargeTestCsv(null, 1_700_000_000_000L, result))
    }

}
