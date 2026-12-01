package de.batterymonitor.app

import de.batterymonitor.app.ble.BatteryMonitorState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal enum class CrankReadPhase { IDLE, WAITING, CONNECTING, READING, SUCCESS, ERROR }

/** An old one-shot reader must never close a replacement connection or an interactive operation. */
internal fun BatteryMonitorState.canReleasePassiveGatt(
    address: String,
    generation: Long,
    batterySaving: Boolean = false,
    settingsActive: Boolean = false,
): Boolean = (connected || connecting) && deviceAddress.equals(address, ignoreCase = true) &&
    connectionGeneration == generation && !chargeSessionActive && chargePhase == 0 &&
    !batterySaving && !settingsActive

internal fun BatteryMonitorState.hasNewCrankResult(address: String, previousRevision: Long): Boolean =
    deviceAddress.equals(address, ignoreCase = true) && crankResultRevision > previousRevision && crankTest != null

/** The BLE client's own connection timeout normally completes first; this is the outer bound. */
internal suspend fun awaitPassiveGattConnection(
    state: StateFlow<BatteryMonitorState>,
    address: String,
    generation: Long,
    timeoutMillis: Long = 20_000L,
): BatteryMonitorState? = withTimeoutOrNull(timeoutMillis) {
    state.first {
        it.connected || !it.connecting || it.connectionGeneration != generation ||
            !it.deviceAddress.equals(address, ignoreCase = true)
    }.takeIf {
        it.connected && it.connectionGeneration == generation && it.deviceAddress.equals(address, ignoreCase = true)
    }
}
