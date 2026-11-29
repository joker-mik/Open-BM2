package de.batterymonitor.app

import de.batterymonitor.app.ble.BatteryMonitorState
import de.batterymonitor.app.ble.hasRecentAdvertisement

/** A recent broadcast is sufficient to request history; GATT is established by the app. */
internal enum class HistorySyncConnectionAction {
    UNAVAILABLE, CONNECT, WAIT_FOR_CONNECTION, READ,
}

internal fun BatteryMonitorState.historySyncConnectionAction(
    address: String?,
    nowMillis: Long,
): HistorySyncConnectionAction {
    if (address.isNullOrBlank() || !bluetoothAvailable || !blePermissionGranted) {
        return HistorySyncConnectionAction.UNAVAILABLE
    }
    if (connected || connecting) {
        // Never interrupt a different device's operation. A connection already
        // being established for this device can finish without another broadcast.
        if (!deviceAddress.equals(address, ignoreCase = true)) return HistorySyncConnectionAction.UNAVAILABLE
        return if (connected) HistorySyncConnectionAction.READ else HistorySyncConnectionAction.WAIT_FOR_CONNECTION
    }
    return if (hasRecentAdvertisement(address, nowMillis)) {
        HistorySyncConnectionAction.CONNECT
    } else HistorySyncConnectionAction.UNAVAILABLE
}
