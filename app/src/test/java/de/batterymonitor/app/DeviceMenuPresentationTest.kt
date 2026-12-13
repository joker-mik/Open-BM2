package de.batterymonitor.app

import de.batterymonitor.app.ble.BatteryMonitorState
import de.batterymonitor.app.ble.MeasurementSource
import de.batterymonitor.app.ble.withoutConnection
import de.batterymonitor.app.ble.forDevice
import de.batterymonitor.app.protocol.LiveData
import de.batterymonitor.app.protocol.ReAdvertisement
import org.junit.Assert.*
import org.junit.Test

class DeviceMenuPresentationTest {
    private val address = "AA:BB:CC:DD:EE:01"
    private val other = "AA:BB:CC:DD:EE:02"
    private fun advertisement() = ReAdvertisement(12.3f, 80, 1, 1, 10.5f, 1, 9, 0, "sample")

    @Test fun serialIsExplicitlyDerivedFromValidMac() {
        assertEquals("AABBCCDDEE01", deviceSerialNumber(address.lowercase()))
        assertEquals("AABBCCDDEE01", deviceSerialNumber("AA-BB-CC-DD-EE-01"))
        assertNull(deviceSerialNumber(null))
        assertNull(deviceSerialNumber("not-a-serial"))
        assertNull(deviceSerialNumber("AA:BB:CC:DD:EE"))
    }

    @Test fun defaultDeviceTitleUsesTheSerialRatherThanAdvertisingName() {
        assertEquals("AABBCCDDEE01", deviceDisplayTitle(address, null, "Battery Monitor"))
        assertEquals("AABBCCDDEE01", deviceDisplayTitle(address.lowercase(), "  ", "Battery Monitor"))
        assertEquals("AABBCCDDEE02", deviceDisplayTitle(other, null, "Li Battery Monitor"))
        assertEquals("Battery Monitor", deviceDisplayTitle("invalid", null, "Battery Monitor"))
        assertEquals("Mein BM2", deviceDisplayTitle(null, null, null, fallback = "Mein BM2"))
    }

    @Test fun customNamesRemainUnchangedIncludingTheOldDefaultName() {
        val known = KnownDevice(address, "Battery Monitor", null, 0)
        assertEquals("AABBCCDDEE01", known.title)
        assertEquals("Mein Auto", known.copy(displayName = "Mein Auto").title)
        assertEquals("Battery Monitor", known.copy(displayName = "Battery Monitor").title)
        assertEquals("AABBCCDDEE01", known.copy(displayName = "").title)
        assertEquals("Mein Auto", deviceDisplayTitle(address, "Mein Auto", "Battery Monitor"))
    }

    @Test fun passiveScanDoesNotShowStopDiscoveryButton() {
        val passive = BatteryMonitorState(scanning = true)
        assertFalse(passive.discoveryScanning)
        val discovery = passive.copy(discoveryScanning = true, discoveredDeviceAddresses = setOf(address))
        assertTrue(discovery.discoveryScanning)
        assertFalse(discovery.copy(scanning = false, discoveryScanning = false).discoveryScanning)
    }

    @Test fun discoveryResultsMatchMacCaseAndSurviveSelection() {
        val state = BatteryMonitorState(discoveredDeviceAddresses = setOf(address))
        assertTrue(wasDiscovered(address.lowercase(), state.discoveredDeviceAddresses))
        assertFalse(wasDiscovered(other, state.discoveredDeviceAddresses))
        val selected = state.forDevice(other)
        assertEquals(state.discoveredDeviceAddresses, selected.discoveredDeviceAddresses)
        assertFalse(selected.discoveryScanning)
    }

    @Test fun presenceExpiresWithoutAnotherPacket() {
        val state = BatteryMonitorState(bluetoothAvailable = true, blePermissionGranted = true,
            deviceLastSeenAtMillis = mapOf(address to 1_000L))
        assertTrue(state.menuDevicePresent(address, 6_000L))
        assertFalse(state.menuDevicePresent(address, 6_001L))
        assertFalse(state.menuDevicePresent(address, 999L))
        assertFalse(state.menuDevicePresent(other, 2_000L))
    }

    @Test fun bluetoothOffOrMissingPermissionAlwaysMeansUnavailable() {
        val state = BatteryMonitorState(deviceAddress = address, connected = true,
            bluetoothAvailable = true, blePermissionGranted = true, lastSeenAtMillis = 1_000L)
        assertTrue(state.menuDevicePresent(address, 2_000L))
        assertFalse(state.menuDevicePresent(address, 6_001L))
        assertFalse(state.copy(bluetoothAvailable = false).menuDevicePresent(address, 2_000L))
        assertFalse(state.copy(blePermissionGranted = false).menuDevicePresent(address, 2_000L))
        assertFalse(state.menuDevicePresent(other, 2_000L))
    }

    @Test fun onlyFreshReadingsFromTheActiveSessionAreShown() {
        val state = BatteryMonitorState(deviceAddress = address, bluetoothAvailable = true,
            blePermissionGranted = true, connected = true, liveGeneration = 2L, connectionGeneration = 2L,
            live = LiveData(14.2f, 4, 100, 100, 0), liveReceivedAtMillis = 2_000L)
        val shown = state.menuMeasurement(address.lowercase(), 2_001L)!!
        assertEquals(14.2f, shown.voltage, 0.001f)
        assertEquals(100, shown.soc)
        assertEquals(MeasurementSource.LIVE, shown.source)
        assertNull(state.menuMeasurement(other, 2_001L))
        assertNull(state.menuMeasurement(address, 32_001L))
        assertNull(state.copy(connected = false).menuMeasurement(address, 2_001L))
        assertNull(state.copy(connectionGeneration = 3L).menuMeasurement(address, 2_001L))
        assertNull(state.copy(liveGeneration = null).menuMeasurement(address, 2_001L))
        assertNull(state.copy(bluetoothAvailable = false).menuMeasurement(address, 2_001L))
        assertNull(state.copy(blePermissionGranted = false).menuMeasurement(address, 2_001L))
    }

    @Test fun freshBroadcastShowsValuesWithoutGattAndExpires() {
        val nearby = BatteryMonitorState(bluetoothAvailable = true, blePermissionGranted = true,
            advertisement = advertisement(), advertisementAddress = address, advertisementReceivedAtMillis = 1_000L)
        assertTrue(nearby.menuDevicePresent(address, 1_100L))
        val shown = nearby.menuMeasurement(address, 1_100L)!!
        assertEquals(12.3f, shown.voltage, 0.001f)
        assertEquals(80, shown.soc)
        assertEquals(MeasurementSource.ADVERTISEMENT, shown.source)
        assertNull(nearby.menuMeasurement(address, 6_001L))
        assertNull(nearby.menuMeasurement(other, 1_100L))
        assertNull(nearby.copy(bluetoothAvailable = false).menuMeasurement(address, 1_100L))
        val both = nearby.copy(connected = true, deviceAddress = address, liveGeneration = 0L,
            live = LiveData(14.2f, 4, 100, 100, 0), liveReceivedAtMillis = 900L)
        assertEquals(MeasurementSource.ADVERTISEMENT, both.menuMeasurement(address, 1_100L)?.source)
        assertEquals(MeasurementSource.LIVE, both.copy(liveReceivedAtMillis = 1_050L)
            .menuMeasurement(address, 1_100L)?.source)
    }

    @Test fun disconnectInvalidatesEarlierBroadcastAndNewPacketRestoresBothFields() {
        val state = BatteryMonitorState(connected = true, deviceAddress = address,
            bluetoothAvailable = true, blePermissionGranted = true, advertisement = advertisement(),
            advertisementAddress = address, advertisementReceivedAtMillis = 1000L)
        val lost = state.withoutConnection("Getrennt", 1500L)
        assertFalse(lost.menuDevicePresent(address, 1600L))
        assertNull(lost.menuMeasurement(address, 1600L))
        val fresh = lost.copy(advertisementReceivedAtMillis = 1700L)
        assertTrue(fresh.menuDevicePresent(address, 1700L))
        assertNotNull(fresh.menuMeasurement(address, 1700L))
    }

    @Test fun unknownBatteryTypeIsNotInventedAsLeadAcid() {
        assertEquals("Blei-Säure", deviceBatteryTypeName(1, true))
        assertEquals("AGM", deviceBatteryTypeName(2, true))
        assertEquals("Benutzerdefiniert", deviceBatteryTypeName(3, true))
        assertEquals("Unbekannt", deviceBatteryTypeName(null, true))
        assertEquals("Unknown", deviceBatteryTypeName(99, false))
    }
}
