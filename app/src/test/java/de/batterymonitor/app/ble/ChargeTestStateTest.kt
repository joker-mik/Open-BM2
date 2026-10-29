package de.batterymonitor.app.ble

import de.batterymonitor.app.protocol.ChargeTestInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ChargeTestStateTest {
    private val lastResult = ChargeTestInfo(
        status = 2,
        idleVoltage = 13.8f,
        highVoltage = 14.2f,
        rawHex = "FE023456",
    )

    @Test fun closingGattKeepsTheLastSuccessfulTest() {
        val before = BatteryMonitorState(
            deviceAddress = "AA:BB:CC:DD:EE:FF",
            connected = true,
            chargeTest = lastResult,
            chargeTestRecordedAtMillis = 1_700_000_000_000L,
            chargeSessionActive = true,
            chargePhase = 3,
        )
        val after = before.withoutConnection("Getrennt")
        assertFalse(after.connected)
        assertFalse(after.chargeSessionActive)
        assertEquals(0, after.chargePhase)
        assertEquals(lastResult, after.chargeTest)
        assertEquals(1_700_000_000_000L, after.chargeTestRecordedAtMillis)
    }

    @Test fun switchingDevicesDoesNotLeakPreviousTestResult() {
        val before = BatteryMonitorState(
            deviceAddress = "AA:BB:CC:DD:EE:FF",
            chargeTest = lastResult,
            chargeTestRecordedAtMillis = 1_700_000_000_000L,
        )
        val after = before.forDevice("11:22:33:44:55:66")
        assertNull(after.chargeTest)
        assertNull(after.chargeTestRecordedAtMillis)
    }

    @Test fun reconnectingSameDeviceRetainsItsResult() {
        val before = BatteryMonitorState(
            deviceAddress = "AA:BB:CC:DD:EE:FF",
            chargeTest = lastResult,
            chargeTestRecordedAtMillis = 1_700_000_000_000L,
        )
        val after = before.forDevice("aa:bb:cc:dd:ee:ff")
        assertEquals(lastResult, after.chargeTest)
    }
}
