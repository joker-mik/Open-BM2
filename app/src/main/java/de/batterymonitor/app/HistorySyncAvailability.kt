package de.batterymonitor.app

import de.batterymonitor.app.ble.BatteryMonitorState

internal enum class HistorySyncScope {
    HISTORY_ONLY,
    ALL_DATA,
}

internal enum class HistorySyncBlocker {
    NONE,
    NO_DEVICE,
    BLUETOOTH_UNAVAILABLE,
    PERMISSION_MISSING,
    SYNC_ACTIVE,
    DEVICE_BUSY,
    OTHER_DEVICE,
    OUT_OF_RANGE,
}

internal data class HistorySyncAvailability(
    val blocker: HistorySyncBlocker,
    val connectionAction: HistorySyncConnectionAction,
) {
    val canStart: Boolean get() = blocker == HistorySyncBlocker.NONE
}

/** Shared by both manual controls and rechecked immediately before starting a session. */
internal fun BatteryMonitorState.historySyncAvailability(
    address: String?,
    nowMillis: Long,
    sessionActive: Boolean = false,
    deviceOperationActive: Boolean = false,
): HistorySyncAvailability {
    val blocker = when {
        address.isNullOrBlank() -> HistorySyncBlocker.NO_DEVICE
        !blePermissionGranted -> HistorySyncBlocker.PERMISSION_MISSING
        !bluetoothAvailable -> HistorySyncBlocker.BLUETOOTH_UNAVAILABLE
        sessionActive -> HistorySyncBlocker.SYNC_ACTIVE
        deviceOperationActive || historyLoading || batteryConfigLoading || firmwareLoading ||
            crankLoading || chargeSessionActive || chargePhase != 0 -> HistorySyncBlocker.DEVICE_BUSY
        (connected || connecting) && !deviceAddress.equals(address, ignoreCase = true) ->
            HistorySyncBlocker.OTHER_DEVICE
        else -> HistorySyncBlocker.NONE
    }
    if (blocker != HistorySyncBlocker.NONE) {
        return HistorySyncAvailability(blocker, HistorySyncConnectionAction.UNAVAILABLE)
    }
    val action = historySyncConnectionAction(address, nowMillis)
    return HistorySyncAvailability(
        if (action == HistorySyncConnectionAction.UNAVAILABLE) HistorySyncBlocker.OUT_OF_RANGE
        else HistorySyncBlocker.NONE,
        action,
    )
}
