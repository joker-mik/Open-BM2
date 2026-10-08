package de.batterymonitor.app

import de.batterymonitor.app.ble.BatteryMonitorState
import de.batterymonitor.app.protocol.LiveData
import de.batterymonitor.app.protocol.ReAdvertisement
import org.junit.Assert.*
import org.junit.Test

class DeviceUiStateTest {
    private val address = "AA:BB:CC:DD:EE:FF"
    private val adv = ReAdvertisement(12.8f, 80, 1, 1, 10f, 1, 9, 0, "")
    private val live = LiveData(12.6f, 1, 70, 0, 0)

    @Test fun expiresExactlyFiveSecondsAfterReception() {
        val measurement = Measurement(12f, 0, 3, 10_000L)
        assertTrue(measurement.isFresh(14_999L))
        assertFalse(measurement.isFresh(15_000L))
        assertFalse(measurement.isFresh(9_999L))
    }

    @Test fun handoverUsesNewestSampleRegardlessOfConnectionFlag() {
        val state = BatteryMonitorState(connected = false, deviceAddress = address,
            live = live, liveReceivedAtMillis = 20_000L,
            advertisement = adv, advertisementAddress = address, advertisementReceivedAtMillis = 10_000L)
        assertEquals(12.6f, latestMeasurement(state, address)!!.voltage, 0.001f)
        assertEquals(12.8f, latestMeasurement(state.copy(connected = true, advertisementReceivedAtMillis = 21_000L), address)!!.voltage, 0.001f)
        assertFalse(latestMeasurement(state, address)!!.isFresh(25_000L))
    }

    @Test fun ignoresOtherDevicesAndMissingTimestamps() {
        val state = BatteryMonitorState(deviceAddress = "other", live = live, liveReceivedAtMillis = 10_000L,
            advertisement = adv, advertisementAddress = address)
        assertNull(latestMeasurement(state, address))
        assertNull(latestMeasurement(state, null))
        assertNotNull(latestMeasurement(state.copy(advertisementReceivedAtMillis = 12_000L), address.lowercase()))
    }

    @Test fun requiresACompleteFiniteCustomCurveButNotForBuiltInTypes() {
        assertTrue(BatteryConfiguration(1, 1, null).isValid())
        assertTrue(BatteryConfiguration(3, 1, null).isValid())
        assertTrue(BatteryConfiguration(3, 2, List(11) { 12f }).isValid())
        assertFalse(BatteryConfiguration(3, 2, null).isValid())
        assertFalse(BatteryConfiguration(3, 2, List(10) { 12f }).isValid())
        assertFalse(BatteryConfiguration(3, 2, List(11) { Float.NaN }).isValid())
        assertFalse(BatteryConfiguration(3, 2, List(11) { 16.01f }).isValid())
        assertFalse(BatteryConfiguration(4, 1, null).isValid())
    }
}
