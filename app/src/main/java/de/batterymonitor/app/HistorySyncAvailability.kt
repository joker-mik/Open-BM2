package de.batterymonitor.app

import de.batterymonitor.app.ble.BatteryMonitorState
import de.batterymonitor.app.ble.hasRecentAdvertisement
import java.util.Locale

// Allow advertising to resume after a previously ready GATT connection closes.
// This is an app-side grace period, not a claimed firmware timing guarantee.
internal const val HISTORY_BROADCAST_HANDOVER_MS = 10_000L

internal enum class HistorySyncScope {
    HISTORY_ONLY,
    LATEST_START_ONLY,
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
    AWAITING_BROADCAST,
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
    if (!connected && !connecting && address != null) {
        val disconnectedAt = disconnectedAtByAddress[address.uppercase(Locale.ROOT)]
        val freshAfterDisconnect = disconnectedAt != null &&
            (advertisementReceivedAtMillis ?: 0L) >= disconnectedAt &&
            hasRecentAdvertisement(address, nowMillis)
        if (disconnectedAt != null &&
            nowMillis - disconnectedAt in 0L until HISTORY_BROADCAST_HANDOVER_MS &&
            !freshAfterDisconnect
        ) {
            // Do not reconnect on a cached pre-GATT advertisement or tell the
            // user to move closer before the BM2 has had time to advertise again.
            return HistorySyncAvailability(HistorySyncBlocker.AWAITING_BROADCAST,
                HistorySyncConnectionAction.UNAVAILABLE)
        }
    }
    val action = historySyncConnectionAction(address, nowMillis)
    return HistorySyncAvailability(
        if (action == HistorySyncConnectionAction.UNAVAILABLE) HistorySyncBlocker.OUT_OF_RANGE
        else HistorySyncBlocker.NONE,
        action,
    )
}
