package de.batterymonitor.app

import de.batterymonitor.app.ble.BatteryMonitorState
import de.batterymonitor.app.protocol.CrankTestInfo
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PassiveGattReadTest {
    private val address = "AA:BB:CC:DD:EE:01"
    private val generation = 8L
    private val connected = BatteryMonitorState(connected = true, deviceAddress = address, connectionGeneration = generation)
    private val result = CrankTestInfo(1, 10.1f, 0, listOf(10.1f, 12.5f), 10.1f, "E601ABCD")

    @Test
    fun passiveReadCanReleaseItsOwnIdleOrTimedOutTransport() {
        assertTrue(connected.canReleasePassiveGatt(address.lowercase(), generation))
        assertTrue(connected.copy(connected = false, connecting = true).canReleasePassiveGatt(address, generation))
        assertTrue(connected.copy(historyLoading = true, batteryConfigLoading = true).canReleasePassiveGatt(address, generation))
        assertTrue(connected.copy(crankLoading = true).canReleasePassiveGatt(address, generation))
    }

    @Test
    fun cleanupNeverInterruptsChargingWritesSettingsOrAReplacementConnection() {
        assertFalse(connected.copy(chargeSessionActive = true).canReleasePassiveGatt(address, generation))
        assertFalse(connected.copy(chargePhase = 1).canReleasePassiveGatt(address, generation))
        assertFalse(connected.copy(chargePhase = 2).canReleasePassiveGatt(address, generation))
        assertFalse(connected.canReleasePassiveGatt(address, generation, batterySaving = true))
        assertFalse(connected.canReleasePassiveGatt(address, generation, settingsActive = true))
        assertFalse(connected.copy(deviceAddress = "AA:BB:CC:DD:EE:02").canReleasePassiveGatt(address, generation))
        assertFalse(connected.copy(connectionGeneration = generation + 1).canReleasePassiveGatt(address, generation))
        assertFalse(connected.copy(connected = false).canReleasePassiveGatt(address, generation))
    }

    @Test
    fun tabWaitingForAllDataCanReuseOnlyANewConfirmedResultForItsDevice() {
        val saved = connected.copy(connected = false, crankTest = result, crankResultRevision = 4L)
        assertTrue(saved.hasNewCrankResult(address, 3L))
        assertFalse(saved.hasNewCrankResult(address, 4L))
        assertFalse(saved.copy(crankTest = null).hasNewCrankResult(address, 3L))
        assertFalse(saved.copy(deviceAddress = "AA:BB:CC:DD:EE:02").hasNewCrankResult(address, 3L))
    }

    @Test
    fun connectionWaitEndsOnReadyFailureOrReplacementWithoutAcceptingTheWrongGeneration() = runBlocking {
        for (next in listOf(
            connected,
            connected.copy(connected = false),
            connected.copy(connectionGeneration = generation + 1),
            connected.copy(deviceAddress = "AA:BB:CC:DD:EE:02"),
        )) {
            val state = MutableStateFlow(connected.copy(connected = false, connecting = true))
            val wait = async(start = CoroutineStart.UNDISPATCHED) {
                awaitPassiveGattConnection(state, address, generation)
            }
            assertFalse(wait.isCompleted)
            state.value = next
            assertEquals(next.takeIf { it == connected }, wait.await())
        }
    }

    @Test
    fun stalledConnectionHasAnOuterBoundAndRemainsEligibleForOwnedCleanup() = runBlocking {
        val pending = connected.copy(connected = false, connecting = true)
        val state = MutableStateFlow(pending)
        assertNull(awaitPassiveGattConnection(state, address, generation, timeoutMillis = 100L))
        assertTrue(state.value.canReleasePassiveGatt(address, generation))
    }
}
