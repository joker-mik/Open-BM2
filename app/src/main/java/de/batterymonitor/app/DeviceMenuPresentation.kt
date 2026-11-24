package de.batterymonitor.app

import de.batterymonitor.app.ble.BatteryMonitorState
import de.batterymonitor.app.ble.DisplayMeasurement
import de.batterymonitor.app.ble.MeasurementSource
import de.batterymonitor.app.ble.hasActiveGattConnection
import java.util.Locale

internal const val DEVICE_PRESENCE_FRESHNESS_MS = 30_000L

/** OEM-style identifier derived from the MAC, not a separately read serial register. */
internal fun deviceSerialNumber(address: String?): String? {
    val normalized = address?.replace(":", "")?.replace("-", "")?.uppercase(Locale.ROOT) ?: return null
    return normalized.takeIf { it.length == 12 && it.all { c -> c in '0'..'9' || c in 'A'..'F' } }
}

internal fun deviceBatteryTypeName(type: Int?, german: Boolean): String = when (type) {
    1 -> if (german) "Blei-Säure" else "Lead-acid"
    2 -> "AGM"
    3 -> if (german) "Benutzerdefiniert" else "Custom"
    else -> if (german) "Unbekannt" else "Unknown"
}

internal fun wasDiscovered(address: String, addresses: Set<String>): Boolean =
    addresses.any { it.equals(address, ignoreCase = true) }

internal fun BatteryMonitorState.menuLastSeen(address: String): Long? = listOfNotNull(
    deviceLastSeenAtMillis.entries.firstOrNull { it.key.equals(address, true) }?.value,
    lastSeenAtMillis.takeIf { deviceAddress.equals(address, true) },
    advertisementReceivedAtMillis.takeIf { advertisementAddress.equals(address, true) },
).filter { it > 0L }.maxOrNull()

internal fun BatteryMonitorState.menuDevicePresent(address: String, nowMillis: Long): Boolean {
    if (!bluetoothAvailable || !blePermissionGranted) return false
    if (connected && deviceAddress.equals(address, ignoreCase = true)) return true
    val seen = menuLastSeen(address) ?: return false
    return nowMillis - seen in 0L..DEVICE_PRESENCE_FRESHNESS_MS
}

internal fun BatteryMonitorState.menuMeasurement(address: String, nowMillis: Long): DisplayMeasurement? {
    if (!bluetoothAvailable || !blePermissionGranted) return null
    fun fresh(at: Long) = at > 0L && nowMillis - at in 0L..DEVICE_PRESENCE_FRESHNESS_MS
    val candidate = devices.firstOrNull { it.address.equals(address, true) }
    fun broadcast(value: de.batterymonitor.app.protocol.ReAdvertisement?, at: Long?): DisplayMeasurement? {
        if (value == null || at == null || !fresh(at)) return null
        return DisplayMeasurement(value.voltage, value.soc, value.status, at, MeasurementSource.ADVERTISEMENT)
    }
    val active = liveReceivedAtMillis?.takeIf {
        hasActiveGattConnection(address) && liveGeneration == connectionGeneration && fresh(it)
    }?.let { at -> live?.let { DisplayMeasurement(it.voltage, it.soc, it.status, at, MeasurementSource.LIVE) } }
    return listOfNotNull(
        active,
        broadcast(advertisement.takeIf { advertisementAddress.equals(address, true) }, advertisementReceivedAtMillis),
        broadcast(candidate?.advertisement, candidate?.advertisementReceivedAtMillis),
    ).maxByOrNull { it.receivedAtMillis }
}
