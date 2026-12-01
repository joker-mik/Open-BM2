package de.batterymonitor.app

import de.batterymonitor.app.ble.BatteryMonitorState
import org.junit.Assert.assertEquals
import org.junit.Test

class HistorySyncConnectionTest {
    private val address = "AA:BB:CC:DD:EE:01"
    private val otherAddress = "AA:BB:CC:DD:EE:02"
    private val now = 20_000L
    private val nearby = BatteryMonitorState(
        deviceAddress = address,
        bluetoothAvailable = true,
        blePermissionGranted = true,
        advertisementAddress = address,
        advertisementReceivedAtMillis = now - 1_000L,
    )

    @Test
    fun nearbyDeviceCanStartHistoryWithoutAnExistingGattConnection() {
        assertEquals(HistorySyncConnectionAction.CONNECT, nearby.historySyncConnectionAction(address, now))
        assertEquals(HistorySyncConnectionAction.CONNECT, nearby.historySyncConnectionAction(address.lowercase(), now))
        assertEquals(HistorySyncConnectionAction.CONNECT,
            nearby.copy(advertisementReceivedAtMillis = now - 5_000L).historySyncConnectionAction(address, now))
    }

    @Test
    fun cachedOrFutureReadingsAreNotProofOfProximity() {
        for (receivedAt in listOf(null, now - 5_001L, now + 1L)) {
            val cached = nearby.copy(advertisementReceivedAtMillis = receivedAt, lastSeenAtMillis = now,
                liveReceivedAtMillis = now)
            assertEquals(HistorySyncConnectionAction.UNAVAILABLE, cached.historySyncConnectionAction(address, now))
        }
        assertEquals(HistorySyncConnectionAction.UNAVAILABLE,
            nearby.copy(advertisementAddress = otherAddress).historySyncConnectionAction(address, now))
    }

    @Test
    fun readyGattCanReadWhenAdvertisingHasStopped() {
        val connected = nearby.copy(connected = true, advertisementReceivedAtMillis = null)
        assertEquals(HistorySyncConnectionAction.READ, connected.historySyncConnectionAction(address, now))
    }

    @Test
    fun pendingGattIsReusedEvenWhenItsLastBroadcastHasExpired() {
        val connecting = nearby.copy(connecting = true, advertisementReceivedAtMillis = now - 10_000L)
        assertEquals(HistorySyncConnectionAction.WAIT_FOR_CONNECTION, connecting.historySyncConnectionAction(address, now))
    }

    @Test
    fun recentSelectedDeviceBroadcastDoesNotPermitTakingOverAnotherConnection() {
        assertEquals(HistorySyncConnectionAction.UNAVAILABLE,
            nearby.copy(deviceAddress = otherAddress, connected = true).historySyncConnectionAction(address, now))
        assertEquals(HistorySyncConnectionAction.UNAVAILABLE,
            nearby.copy(deviceAddress = otherAddress, connecting = true).historySyncConnectionAction(address, now))
    }

    @Test
    fun bluetoothPermissionAndASelectedDeviceAreRequiredForEveryTransportState() {
        for (state in listOf(nearby, nearby.copy(connected = true), nearby.copy(connecting = true))) {
            assertEquals(HistorySyncConnectionAction.UNAVAILABLE,
                state.copy(bluetoothAvailable = false).historySyncConnectionAction(address, now))
            assertEquals(HistorySyncConnectionAction.UNAVAILABLE,
                state.copy(blePermissionGranted = false).historySyncConnectionAction(address, now))
            assertEquals(HistorySyncConnectionAction.UNAVAILABLE, state.historySyncConnectionAction(null, now))
            assertEquals(HistorySyncConnectionAction.UNAVAILABLE, state.historySyncConnectionAction("", now))
        }
    }
}
