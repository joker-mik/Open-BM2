package de.batterymonitor.app

import de.batterymonitor.app.ble.BatteryMonitorState
import de.batterymonitor.app.ble.DisplayMeasurement
import de.batterymonitor.app.ble.MeasurementSource
import de.batterymonitor.app.ble.latestMeasurement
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

/** All values and their timestamp stay together. Retained data belongs only to the selected MAC. */
internal fun BatteryMonitorState.menuMeasurement(
    address: String,
    selectedAddress: String?,
    retained: DisplayMeasurement?,
): DisplayMeasurement? {
    val candidate = devices.firstOrNull { it.address.equals(address, true) }
    val advertisementSample = candidate?.advertisement?.let { adv ->
        candidate.advertisementReceivedAtMillis?.takeIf { it > 0L }?.let { timestamp ->
            DisplayMeasurement(adv.voltage, adv.soc, adv.status, timestamp, MeasurementSource.ADVERTISEMENT)
        }
    }
    return listOfNotNull(
        latestMeasurement(address),
        advertisementSample,
        retained.takeIf { address.equals(selectedAddress, true) },
    ).filter { it.receivedAtMillis > 0L && it.voltage.isFinite() && it.soc in 0..100 }
        .maxByOrNull { it.receivedAtMillis }
}
