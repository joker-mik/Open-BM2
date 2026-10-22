package de.batterymonitor.app.ble

import de.batterymonitor.app.protocol.BatteryTypeInfo
import de.batterymonitor.app.protocol.CrankTestInfo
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
    fun e6StartVoltageAndStatusReplaceOldAdvertisingWithoutUsingLiveVoltageOrCurveMinimum() {
        val state = BatteryMonitorState().forDevice(address)
            .withAdvertisement(address, advertisement(14.28f).copy(savedCrankVoltage = 14.27f, crankStatus = 1), 1_000L)
            .copy(live = live(14.28f), liveReceivedAtMillis = 3_000L,
                crankTest = crank(10.85f, status = 2, minimum = 9.84f), crankReceivedAtMillis = 2_000L)
        val result = requireNotNull(state.latestCrankMeasurement())
        assertEquals(10.85f, result.voltage, 0.001f)
        // The device's status is authoritative even if a UI reference threshold
        // or the curve minimum would suggest a different rating.
        assertEquals(2, result.status)
        assertEquals(CrankMeasurementSource.E6, result.source)
        assertEquals(2_000L, result.receivedAtMillis)
        assertFalse(result.refreshSuggested)
    }

    @Test
    fun aNewerBroadcastDoesNotProveANewerStartOrOverwriteItsE6CurveResult() {
        val state = BatteryMonitorState().forDevice(address)
            .copy(crankTest = crank(10.85f), crankReceivedAtMillis = 2_000L)
            .withAdvertisement(address, advertisement().copy(savedCrankVoltage = 14.27f), 3_000L)
        val result = requireNotNull(state.latestCrankMeasurement())
        assertEquals(10.85f, result.voltage, 0.001f)
        assertEquals(CrankMeasurementSource.E6, result.source)
        assertTrue(result.refreshSuggested)
    }

    @Test
    fun repeatedMatchingBroadcastDoesNotSuggestANewStart() {
        val state = BatteryMonitorState().forDevice(address)
            .copy(crankTest = crank(10.85f), crankReceivedAtMillis = 2_000L)
            .withAdvertisement(address, advertisement().copy(savedCrankVoltage = 10.85f, crankStatus = 1), 3_000L)
        assertFalse(requireNotNull(state.latestCrankMeasurement()).refreshSuggested)
    }

    @Test
    fun persistedE6ResultSurvivesReconnectionAndAppRestartWithoutLosingItsSourceTime() {
        val retained = DisplayCrankMeasurement(10.85f, 1, 2_000L, CrankMeasurementSource.E6, address)
        val state = BatteryMonitorState().forDevice(address)
            .withAdvertisement(address, advertisement(), 3_000L)
        assertEquals(retained.copy(refreshSuggested = true), state.latestCrankMeasurement(address, retained))
        assertEquals(retained.copy(refreshSuggested = true), state.copy(connecting = true).latestCrankMeasurement(address, retained))
        assertEquals(retained.copy(refreshSuggested = true), state.withoutConnection("Getrennt").latestCrankMeasurement(address, retained))
    }

    @Test
    fun startDataCannotLeakBetweenDevices() {
        val retained = DisplayCrankMeasurement(10.85f, 1, 2_000L, CrankMeasurementSource.E6, address)
        val state = BatteryMonitorState().forDevice(address)
            .copy(crankTest = crank(10.85f), crankReceivedAtMillis = 2_000L)
        assertNull(state.latestCrankMeasurement(otherAddress, retained))
        assertNull(state.forDevice(otherAddress).latestCrankMeasurement(otherAddress, retained))
        assertNull(state.latestCrankMeasurement(null, retained))
    }

    @Test
    fun broadcastIsOnlyAProvisionalStartSourceWithoutAnE6Result() {
        val state = BatteryMonitorState().forDevice(address)
            .withAdvertisement(address, advertisement().copy(savedCrankVoltage = 8.96f, crankStatus = 2), 1_000L)
        val result = requireNotNull(state.latestCrankMeasurement())
        assertEquals(8.96f, result.voltage, 0.001f)
        assertEquals(2, result.status)
        assertEquals(CrankMeasurementSource.ADVERTISEMENT, result.source)
        assertEquals(1_000L, result.receivedAtMillis)
    }

    @Test
    fun missingStartValuesOrReceiptTimesNeverFallBackToTheLiveVoltage() {
        val state = BatteryMonitorState().forDevice(address)
            .copy(live = live(14.28f), liveReceivedAtMillis = 2_000L)
        assertNull(state.latestCrankMeasurement())
        assertNull(state.copy(crankTest = crank(10.85f)).latestCrankMeasurement())
        assertNull(state.withAdvertisement(address, advertisement().copy(savedCrankVoltage = 0f), 3_000L).latestCrankMeasurement())
    }

    @Test
    fun centralLabelsKeepLiveConditionAndStartRatingSeparateAndPreserveUnknownCodes() {
        assertEquals("Batterie wird geladen", batteryStatusLabel(4, true))
        assertEquals("Batterie niedrig", batteryStatusLabel(2, true))
        assertEquals("Startspannung niedrig", crankStatusLabel(2, true))
        assertEquals("Startspannung OK", crankStatusLabel(1, true))
        assertEquals("Unbekannte Startbewertung (7)", crankStatusLabel(7, true))
        assertEquals("Unbekannter Zustand (7)", batteryStatusLabel(7, true))
        assertEquals("Blei-Säure", batteryChemistryLabel(1, true))
        assertEquals("Lead-acid", batteryChemistryLabel(1, false))
    }

    @Test
    fun legacyPartialResultsRemainVisibleWithoutBeingPromotedToConfirmedE6() {
        val legacy = DisplayCrankMeasurement(10.85f, 1, 1_000L, CrankMeasurementSource.LEGACY_UNCONFIRMED, address)
        val state = BatteryMonitorState().forDevice(address)
        val result = requireNotNull(state.latestCrankMeasurement(address, legacy))
        assertEquals(10.85f, result.voltage, 0.001f)
        assertEquals(CrankMeasurementSource.LEGACY_UNCONFIRMED, result.source)
        assertTrue(result.refreshSuggested)

        val complete = state.copy(crankTest = crank(10.47f), crankReceivedAtMillis = 2_000L)
        assertEquals(CrankMeasurementSource.E6, complete.latestCrankMeasurement(address, legacy)!!.source)
        assertEquals(10.47f, complete.latestCrankMeasurement(address, legacy)!!.voltage, 0.001f)
    }

    private fun crank(voltage: Float, status: Int = 1, minimum: Float = 9.84f) =
        CrankTestInfo(0, voltage, status, listOf(12.5f, minimum, 12.6f), minimum, "f4ff000043d14e23d84ec0fffefe")
}

