package de.batterymonitor.app.ble

import de.batterymonitor.app.protocol.BatteryTypeInfo
import de.batterymonitor.app.protocol.FirmwareInfo
import de.batterymonitor.app.protocol.LiveData
import de.batterymonitor.app.protocol.ReAdvertisement
import org.junit.Assert.*
import org.junit.Test

class BatteryMonitorPresentationTest {
    private val address = "AA:BB:CC:DD:EE:01"
    private val otherAddress = "AA:BB:CC:DD:EE:02"

    private fun advertisement(voltage: Float = 12.2f) = ReAdvertisement(
        voltage = voltage, soc = 70, status = 1, batteryType = 2,
        savedCrankVoltage = 10.5f, crankStatus = 0, firmware = 9,
        unknown15 = 0, plainHex = "sample",
    )

    private fun live(voltage: Float = 12.8f) = LiveData(voltage, 1, 80, 100, 0)

    @Test
    fun advertisingRemainsVisibleWhileConnectingAndBeforeFirstLiveFrame() {
        val previous = BatteryMonitorState().forDevice(address, "BM2")
            .withAdvertisement(address, advertisement(), 1_000L)
        val connecting = previous.forDevice(address, "BM2").copy(connecting = true)
        val connected = connecting.copy(connecting = false, connected = true)
        assertEquals(previous.latestMeasurement(), connecting.latestMeasurement())
        assertEquals(previous.latestMeasurement(), connected.latestMeasurement())
        assertEquals(1_000L, connected.latestMeasurement()!!.receivedAtMillis)
    }

    @Test
    fun disconnectKeepsNewerLiveValueUntilANewerAdvertisementArrives() {
        val connected = BatteryMonitorState().forDevice(address, "BM2")
            .withAdvertisement(address, advertisement(12.2f), 1_000L)
            .copy(connected = true, live = live(12.8f), liveReceivedAtMillis = 2_000L)
        val disconnected = connected.withoutConnection("Getrennt")
        val oldBackground = disconnected.withAdvertisement(address, advertisement(12.1f), 1_500L)
        assertEquals(12.8f, oldBackground.latestMeasurement()!!.voltage, 0.001f)
        assertEquals(2_000L, oldBackground.latestMeasurement()!!.receivedAtMillis)
        assertEquals(MeasurementSource.LIVE, oldBackground.latestMeasurement()!!.source)

        val next = oldBackground.withAdvertisement(address, advertisement(12.7f), 3_000L)
        assertEquals(12.7f, next.latestMeasurement()!!.voltage, 0.001f)
        assertEquals(3_000L, next.latestMeasurement()!!.receivedAtMillis)
        assertEquals(MeasurementSource.ADVERTISEMENT, next.latestMeasurement()!!.source)
    }

    @Test
    fun duplicateAndOlderBackgroundSnapshotsCannotReplaceLastAdvertisement() {
        val latest = BatteryMonitorState().forDevice(address)
            .withAdvertisement(address, advertisement(12.8f), 2_000L)
        assertEquals(latest, latest.withAdvertisement(address, advertisement(11f), 1_000L))
        assertEquals(latest, latest.withAdvertisement(address, advertisement(11f), 2_000L))
        assertEquals(latest, latest.withAdvertisement(otherAddress, advertisement(11f), 3_000L))
        assertEquals(latest, latest.withAdvertisement(address, advertisement(11f), 0L))
    }

    @Test
    fun changingDeviceCannotLeakAnotherDevicesMeasurementsOrMetadata() {
        val previous = BatteryMonitorState().forDevice(address, "A")
            .withAdvertisement(address, advertisement(), 1_000L)
            .copy(live = live(), liveReceivedAtMillis = 2_000L,
                firmware = FirmwareInfo(9, "00000009", "sample"),
                firmwareFresh = true, batteryConfigFresh = true,
                batteryType = BatteryTypeInfo(2, 1, 2, 1, "sample"))
        val selected = previous.forDevice(otherAddress, "B")
        assertNull(selected.latestMeasurement())
        assertNull(selected.latestMeasurement(address))
        assertNull(selected.firmware)
        assertNull(selected.batteryType)
        assertNull(selected.lastSeenAtMillis)
        assertFalse(selected.firmwareFresh)
        assertFalse(selected.batteryConfigFresh)
    }

    @Test
    fun disconnectInvalidatesReadCachesWithoutDiscardingConfirmedValues() {
        val previous = BatteryMonitorState().forDevice(address)
            .copy(connected = true, connectionGeneration = 7L,
                firmware = FirmwareInfo(9, "00000009", "sample"),
                firmwareFresh = true, firmwareLoading = true,
                batteryType = BatteryTypeInfo(2, 1, 2, 1, "sample"),
                batteryConfigFresh = true, batteryConfigLoading = true)
        val disconnected = previous.withoutConnection("Getrennt")
        assertEquals(previous.firmware, disconnected.firmware)
        assertEquals(previous.batteryType, disconnected.batteryType)
        assertFalse(disconnected.firmwareFresh)
        assertFalse(disconnected.batteryConfigFresh)
        assertFalse(disconnected.firmwareLoading)
        assertFalse(disconnected.batteryConfigLoading)
        assertTrue(disconnected.connectionGeneration > previous.connectionGeneration)
    }

    @Test
    fun sameDeviceReselectionPreservesOriginalReceiptTimes() {
        val previous = BatteryMonitorState().forDevice(address)
            .withAdvertisement(address, advertisement(), 1_000L)
            .copy(live = live(), liveReceivedAtMillis = 2_000L)
        val selected = previous.forDevice(address.lowercase(), "Renamed BM2")
        assertEquals(previous.latestMeasurement(), selected.latestMeasurement())
        assertEquals(1_000L, selected.advertisementReceivedAtMillis)
        assertEquals(2_000L, selected.liveReceivedAtMillis)
    }

    @Test
    fun delayedAndroidScanBatchUsesObservationTimeInsteadOfDeliveryTime() {
        assertEquals(12_000L, scanObservationTimeMillis(2_000_000_000L, 10_000_000_000L, 20_000L))
        assertEquals(20_000L, scanObservationTimeMillis(0L, 10_000_000_000L, 20_000L))
        assertEquals(20_000L, scanObservationTimeMillis(12_000_000_000L, 10_000_000_000L, 20_000L))
    }

    @Test
    fun cachedValueWithUnknownReceiptTimeDoesNotInventAnUpdateTimestamp() {
        val state = BatteryMonitorState(deviceAddress = address, live = live(), advertisement = advertisement(), advertisementAddress = address)
        assertNull(state.latestMeasurement())
    }

    @Test
    fun batteryTypeUsesTheNewestConfirmationAcrossDisconnect() {
        val state = BatteryMonitorState().forDevice(address)
            .withAdvertisement(address, advertisement().copy(batteryType = 2), 1_000L)
            .copy(batteryType = BatteryTypeInfo(3, 2, 3, 2, "readback"), batteryTypeReceivedAtMillis = 2_000L)
            .withoutConnection("Getrennt")
        assertEquals(3, state.latestBatteryType(address))
        val changed = state.withAdvertisement(address, advertisement().copy(batteryType = 1), 3_000L)
        assertEquals(1, changed.latestBatteryType(address))
        assertNull(changed.latestBatteryType(otherAddress))
    }
    @Test
    fun newestGattFrameUpdatesOverviewInsteadOfShowingOlderBroadcast() {
        val initial = BatteryMonitorState().forDevice(address)
            .withAdvertisement(address, advertisement(voltage = 13.26f), 1000L)
            .copy(bluetoothAvailable = true, connected = true)
        val receiving = initial.copy(live = live(voltage = 12.48f), liveReceivedAtMillis = 2000L)
        assertEquals(MeasurementSource.LIVE, receiving.latestMeasurement(address)?.source)
        assertEquals(12.48f, receiving.latestMeasurement(address)!!.voltage, 0.001f)
        assertEquals(2000L, receiving.latestMeasurement(address)!!.receivedAtMillis)
        val nextGatt = receiving.copy(live = live(voltage = 12.71f), liveReceivedAtMillis = 3000L)
        assertEquals(12.71f, nextGatt.latestMeasurement(address)!!.voltage, 0.001f)
    }

    @Test
    fun overviewUsesSelectedBm2BroadcastStartNotAnOldGattCurve() {
        val state = BatteryMonitorState().forDevice(address, "Opel")
            .withAdvertisement(address, advertisement().copy(savedCrankVoltage = 8.62f, crankStatus = 2), 5_000L)
            .copy(connected = true,
                crankTest = de.batterymonitor.app.protocol.CrankTestInfo(
                    1, 10.1f, 1, listOf(10.1f, 11f), 10.1f, "old"),
            )
        val shown = state.broadcastSavedStart(address)
        assertNotNull(shown)
        assertEquals(8.62f, shown!!.voltage, 0.001f)
        assertEquals(2, shown.rating)
        assertEquals(5_000L, shown.receivedAtMillis)
        assertNull(state.broadcastSavedStart(otherAddress))
        assertEquals(shown, state.withoutConnection("closed").broadcastSavedStart(address))
    }

    @Test
    fun overviewHasNoBroadcastStartRatherThanDisplayingStaleGattData() {
        val cachedOnly = BatteryMonitorState().forDevice(address).copy(
            crankTest = de.batterymonitor.app.protocol.CrankTestInfo(
                1, 11.1f, 1, listOf(11.1f, 12f), 11.1f, "cached"),
        )
        assertNull(cachedOnly.broadcastSavedStart(address))
        val noSavedStart = cachedOnly.withAdvertisement(
            address, advertisement().copy(savedCrankVoltage = 0f), 10_000L,
        )
        assertNull(noSavedStart.broadcastSavedStart(address))
        assertNull(noSavedStart.withAdvertisement(otherAddress, advertisement(), 11_000L)
            .broadcastSavedStart(otherAddress))
    }

    @Test
    fun onlyCustomBatteriesCompareTheCustomMode() {
        val readback = BatteryTypeInfo(2, 2, 2, 2, "readback")
        assertTrue(readback.matchesSelection(2, 1))
        assertFalse(readback.matchesSelection(1, 1))
        val custom = readback.copy(typeNormalized = 3)
        assertFalse(custom.matchesSelection(3, 1))
        assertTrue(custom.matchesSelection(3, 2))
    }

    @Test
    fun greenDotTurnsOffWhenBluetoothDisabledDespiteRecentTimestamp() {
        val broadcast = BatteryMonitorState().forDevice(address)
            .withAdvertisement(address, advertisement(), 1000L)
            .copy(bluetoothAvailable = true, blePermissionGranted = true)
        assertTrue(broadcast.hasRecentAdvertisement(address, 1500L))
        assertFalse(broadcast.copy(bluetoothAvailable = false).hasRecentAdvertisement(address, 1500L))
        assertTrue(broadcast.hasRecentAdvertisement(address, 6000L))
        assertFalse(broadcast.hasRecentAdvertisement(address, 6001L))
        assertFalse(broadcast.copy(blePermissionGranted = false).hasRecentAdvertisement(address, 1500L))
        assertFalse(broadcast.hasRecentAdvertisement(otherAddress, 1500L))
        assertFalse(broadcast.hasRecentAdvertisement(address, 100_000L))
        assertFalse(broadcast.hasRecentAdvertisement(address, 500L))
    }

    @Test
    fun blueDotRequiresEnabledBluetoothAndGattForSelectedDevice() {
        val state = BatteryMonitorState().forDevice(address)
            .copy(bluetoothAvailable = true, connected = true)
        assertTrue(state.hasActiveGattConnection(address))
        assertFalse(state.copy(bluetoothAvailable = false).hasActiveGattConnection(address))
        assertFalse(state.copy(connected = false, connecting = true).hasActiveGattConnection(address))
        assertFalse(state.hasActiveGattConnection(otherAddress))
    }


    @Test fun changingStartRegisterUpdatesEvenWhenBatteryVoltageStaysConstant() {
        val adv = advertisement(12.84f).copy(savedCrankVoltage = 13.38f, crankStatus = 1)
        val before = BatteryMonitorState().forDevice(address).withAdvertisement(address, adv, 1000L)
        val changed = adv.copy(savedCrankVoltage = 9.77f, crankStatus = 2)
        val after = before.withAdvertisement(address, changed, 2000L)
            .withAdvertisement(address, adv, 1500L)
            .withAdvertisement(otherAddress, adv, 3000L)
        assertEquals(DisplayBroadcastStart(9.77f, 2, 2000L), after.broadcastSavedStart(address))
        assertEquals(12.84f, after.latestMeasurement(address)!!.voltage, 0.001f)
    }

    @Test fun newerReceptionDoesNotDateOrReplaceAnIndependentCurve() {
        val curve = de.batterymonitor.app.StoredCrankTest(
            1000L, address, 1, 9.77f, 1, listOf(12f, 9f), 9f, "sample")
        val curves = listOf(curve.copy(deviceAddress = otherAddress, fetchedAtMillis = 3000L),
            curve.copy(fetchedAtMillis = 900L), curve)
        val adv = advertisement(12.84f).copy(savedCrankVoltage = 13.38f, crankStatus = 1)
        val state = BatteryMonitorState().forDevice(address).withAdvertisement(address, adv, 2000L)
        assertEquals(curve, latestSavedCurve(address.lowercase(), curves))
        assertNull(latestSavedCurve(null, curves))
        assertEquals(DisplayBroadcastStart(13.38f, 1, 2000L), state.broadcastSavedStart(address))
    }
}
