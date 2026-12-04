package de.batterymonitor.app

import de.batterymonitor.app.ble.BatteryMonitorState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistorySyncAvailabilityTest {
    private val address = "AA:BB:CC:DD:EE:01"
    private val now = 20_000L
    private val nearby = BatteryMonitorState(
        deviceAddress = address,
        bluetoothAvailable = true,
        blePermissionGranted = true,
        advertisementAddress = address,
        advertisementReceivedAtMillis = now - 1_000L,
    )

    @Test fun nearbyDeviceIsAvailableWithoutGatt() {
        val available = nearby.historySyncAvailability(address, now)
        assertTrue(available.canStart)
        assertEquals(HistorySyncConnectionAction.CONNECT, available.connectionAction)
    }

    @Test fun availabilityExpiresEvenWithoutAnotherStateUpdate() {
        assertTrue(nearby.historySyncAvailability(address, now + 4_000L).canStart)
        val expired = nearby.historySyncAvailability(address, now + 4_001L)
        assertFalse(expired.canStart)
        assertEquals(HistorySyncBlocker.OUT_OF_RANGE, expired.blocker)
    }

    @Test fun selectedDevicesReadyOrPendingGattCanBeReused() {
        val withoutBroadcast = nearby.copy(advertisementReceivedAtMillis = null)
        val ready = withoutBroadcast.copy(connected = true).historySyncAvailability(address, now)
        val pending = withoutBroadcast.copy(connecting = true).historySyncAvailability(address, now)
        assertTrue(ready.canStart)
        assertEquals(HistorySyncConnectionAction.READ, ready.connectionAction)
        assertTrue(pending.canStart)
        assertEquals(HistorySyncConnectionAction.WAIT_FOR_CONNECTION, pending.connectionAction)
    }

    @Test fun closedGattWaitsForFreshAdvertisingWithoutAnOutOfRangeWarning() {
        val closing = nearby.copy(disconnectedAtByAddress = mapOf(address to now))
        val awaiting = closing.historySyncAvailability(address.lowercase(), now)
        assertFalse(awaiting.canStart)
        assertEquals(HistorySyncBlocker.AWAITING_BROADCAST, awaiting.blocker)
        assertEquals(HistorySyncBlocker.AWAITING_BROADCAST,
            closing.historySyncAvailability(address, now + HISTORY_BROADCAST_HANDOVER_MS - 1).blocker)
        val advertisingAgain = closing.copy(advertisementReceivedAtMillis = now + 1L)
            .historySyncAvailability(address, now + 1L)
        assertTrue(advertisingAgain.canStart)
        assertEquals(HistorySyncConnectionAction.CONNECT, advertisingAgain.connectionAction)
        assertEquals(HistorySyncBlocker.OUT_OF_RANGE,
            closing.historySyncAvailability(address, now + HISTORY_BROADCAST_HANDOVER_MS).blocker)
    }

    @Test fun handoverDoesNotHideBluetoothProblemsOrApplyToOtherDevices() {
        val closing = nearby.copy(disconnectedAtByAddress = mapOf(address to now))
        assertEquals(HistorySyncBlocker.BLUETOOTH_UNAVAILABLE,
            closing.copy(bluetoothAvailable = false).historySyncAvailability(address, now).blocker)
        assertEquals(HistorySyncBlocker.OUT_OF_RANGE,
            closing.historySyncAvailability("AA:BB:CC:DD:EE:02", now).blocker)
        assertTrue(closing.copy(connected = true).historySyncAvailability(address, now).canStart)
    }

    @Test fun activeLocalOrBackgroundSessionBlocksAnotherRequest() {
        val active = nearby.historySyncAvailability(address, now, sessionActive = true)
        assertFalse(active.canStart)
        assertEquals(HistorySyncBlocker.SYNC_ACTIVE, active.blocker)
    }

    @Test fun everyConflictingDeviceOperationBlocksManualSync() {
        val operations = listOf(
            nearby.copy(historyLoading = true),
            nearby.copy(batteryConfigLoading = true),
            nearby.copy(firmwareLoading = true),
            nearby.copy(crankLoading = true),
            nearby.copy(chargeSessionActive = true),
            nearby.copy(chargePhase = 1),
        )
        for (state in operations) {
            val blocked = state.historySyncAvailability(address, now)
            assertFalse(blocked.canStart)
            assertEquals(HistorySyncBlocker.DEVICE_BUSY, blocked.blocker)
        }
        assertEquals(HistorySyncBlocker.DEVICE_BUSY,
            nearby.historySyncAvailability(address, now, deviceOperationActive = true).blocker)
    }

    @Test fun missingPrerequisitesHaveSpecificSharedReasons() {
        assertEquals(HistorySyncBlocker.NO_DEVICE, nearby.historySyncAvailability(null, now).blocker)
        assertEquals(HistorySyncBlocker.BLUETOOTH_UNAVAILABLE,
            nearby.copy(bluetoothAvailable = false).historySyncAvailability(address, now).blocker)
        assertEquals(HistorySyncBlocker.PERMISSION_MISSING,
            nearby.copy(blePermissionGranted = false).historySyncAvailability(address, now).blocker)
        assertEquals(HistorySyncBlocker.PERMISSION_MISSING,
            nearby.copy(blePermissionGranted = false, bluetoothAvailable = false)
                .historySyncAvailability(address, now).blocker)
    }

    @Test fun anotherDevicesConnectionCannotBeTakenOver() {
        for (state in listOf(nearby.copy(connected = true), nearby.copy(connecting = true))) {
            val blocked = state.copy(deviceAddress = "AA:BB:CC:DD:EE:02")
                .historySyncAvailability(address, now)
            assertFalse(blocked.canStart)
            assertEquals(HistorySyncBlocker.OTHER_DEVICE, blocked.blocker)
        }
    }
}
