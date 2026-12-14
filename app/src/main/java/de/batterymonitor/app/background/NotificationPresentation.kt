package de.batterymonitor.app.background

import de.batterymonitor.app.KnownDevice
import de.batterymonitor.app.deviceDisplayTitle

/** Name the monitor that produced the reading, not a newly selected monitor. */
internal fun batteryNotificationTitle(
    address: String,
    subject: String,
    selectedAddress: String?,
    selectedDisplayName: String?,
    selectedBluetoothName: String?,
    knownDevices: List<KnownDevice> = emptyList(),
): String {
    val name = if (address.equals(selectedAddress, ignoreCase = true)) {
        deviceDisplayTitle(address, selectedDisplayName, selectedBluetoothName)
    } else {
        knownDevices.firstOrNull { it.address.equals(address, ignoreCase = true) }?.title
            ?: deviceDisplayTitle(address, null, null)
    }
    return "$name: $subject"
}
