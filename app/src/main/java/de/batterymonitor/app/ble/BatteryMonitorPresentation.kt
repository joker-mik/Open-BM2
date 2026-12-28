package de.batterymonitor.app.ble

import de.batterymonitor.app.protocol.ReAdvertisement
import de.batterymonitor.app.StoredCrankTest

enum class MeasurementSource { LIVE, ADVERTISEMENT }

data class DisplayMeasurement(
    val voltage: Float,
    val soc: Int,
    val status: Int,
    val receivedAtMillis: Long,
    val source: MeasurementSource,
)

/**
 * The saved start value and rating come from the BLE advertisement, NOT E6
 * or the last locally cached curve. The receipt time is not the engine-start
 * time; firmware may continue advertising an older stored start register.
 */
data class DisplayBroadcastStart(
    val voltage: Float,
    val rating: Int,
    val receivedAtMillis: Long,
)

fun BatteryMonitorState.broadcastSavedStart(address: String?): DisplayBroadcastStart? {
    if (address.isNullOrBlank() || !advertisementAddress.equals(address, ignoreCase = true)) return null
    val adv = advertisement ?: return null
    val receivedAt = advertisementReceivedAtMillis?.takeIf { it > 0L } ?: return null
    if (!adv.savedCrankVoltage.isFinite() || adv.savedCrankVoltage <= 0f || adv.savedCrankVoltage > 20f) return null
    return DisplayBroadcastStart(adv.savedCrankVoltage, adv.crankStatus, receivedAt)
}

/** A broadcast receipt says nothing about when the monitor wrote its
 * start register. Select the last downloaded curve independently. */
internal fun latestSavedCurve(address: String?, curves: List<StoredCrankTest>): StoredCrankTest? {
    if (address.isNullOrBlank()) return null
    return curves.asSequence()
        .filter { it.deviceAddress.equals(address, true) && it.fetchedAtMillis > 0L }
        .maxByOrNull { it.fetchedAtMillis }
}

/** A transport change is not a measurement. Always show the newest received sample. */
fun BatteryMonitorState.latestMeasurement(address: String? = deviceAddress ?: advertisementAddress): DisplayMeasurement? {
    if (address == null) return null
    val latestLive = live?.takeIf { deviceAddress.equals(address, ignoreCase = true) }
        ?.let { value -> liveReceivedAtMillis?.takeIf { it > 0L }?.let { time ->
            DisplayMeasurement(value.voltage, value.soc, value.status, time, MeasurementSource.LIVE)
        } }
    val latestAdvertisement = advertisement?.takeIf { advertisementAddress.equals(address, ignoreCase = true) }
        ?.let { value -> advertisementReceivedAtMillis?.takeIf { it > 0L }?.let { time ->
            DisplayMeasurement(value.voltage, value.soc, value.status, time, MeasurementSource.ADVERTISEMENT)
        } }
    return if (latestLive != null && (latestAdvertisement == null || latestLive.receivedAtMillis >= latestAdvertisement.receivedAtMillis)) {
        latestLive
    } else latestAdvertisement
}

internal const val BROADCAST_INDICATOR_MS = 5_000L

/** The green indicator means a *recent broadcast*, never just an old GATT timestamp.
 * Bluetooth must still be enabled, otherwise a cached advertising timestamp is misleading.
 */
fun BatteryMonitorState.hasRecentAdvertisement(address: String?, nowMillis: Long, maxAgeMillis: Long = BROADCAST_INDICATOR_MS): Boolean {
    if (!bluetoothAvailable || !blePermissionGranted || address == null || !advertisementAddress.equals(address, ignoreCase = true)) return false
    val receivedAt = advertisementReceivedAtMillis ?: return false
    return nowMillis - receivedAt in 0L..maxAgeMillis
}

/** The blue debug indicator means a completed, currently active GATT connection. */
fun BatteryMonitorState.hasActiveGattConnection(address: String?): Boolean =
    bluetoothAvailable && connected && address != null && deviceAddress.equals(address, ignoreCase = true)

/** E8 and advertising both confirm a battery type; prefer the more recent reply. */
fun BatteryMonitorState.latestBatteryType(address: String? = deviceAddress ?: advertisementAddress): Int? {
    if (address == null) return null
    val fromGatt = batteryType?.typeNormalized?.takeIf { deviceAddress.equals(address, true) && it in 1..3 }
    val fromAdvertisement = advertisement?.batteryType?.takeIf { advertisementAddress.equals(address, true) && it in 1..3 }
    return if (fromGatt != null && (fromAdvertisement == null || (batteryTypeReceivedAtMillis ?: 0L) >= (advertisementReceivedAtMillis ?: 0L))) {
        fromGatt
    } else fromAdvertisement
}

/** Cached data belongs to an address, never to whichever device happens to connect next. */
internal fun BatteryMonitorState.forDevice(address: String, name: String? = deviceName): BatteryMonitorState {
    val sameDevice = deviceAddress.equals(address, ignoreCase = true) ||
        (deviceAddress == null && advertisementAddress.equals(address, ignoreCase = true))
    if (sameDevice) return copy(deviceAddress = address, deviceName = name)
    return BatteryMonitorState(
        deviceAddress = address,
        deviceName = name,
        devices = devices,
        discoveredDeviceAddresses = discoveredDeviceAddresses,
        disconnectedAtByAddress = disconnectedAtByAddress,
        deviceLastSeenAtMillis = deviceLastSeenAtMillis,
        deviceAdvertisementReceivedAtMillis = deviceAdvertisementReceivedAtMillis,
        lastSeenAtMillis = deviceLastSeenAtMillis[address.uppercase(java.util.Locale.ROOT)],
        bluetoothAvailable = bluetoothAvailable,
        blePermissionGranted = blePermissionGranted,
        connectionGeneration = connectionGeneration + 1,
    )
}

internal fun BatteryMonitorState.withAdvertisement(address: String, value: ReAdvertisement, receivedAtMillis: Long): BatteryMonitorState {
    if (receivedAtMillis <= 0L || (deviceAddress != null && !deviceAddress.equals(address, ignoreCase = true))) return this
    if (advertisementAddress.equals(address, ignoreCase = true) && receivedAtMillis <= (advertisementReceivedAtMillis ?: 0L)) return this
    return copy(
        deviceAddress = deviceAddress ?: address,
        advertisement = value,
        advertisementAddress = address,
        advertisementReceivedAtMillis = receivedAtMillis,
        lastSeenAtMillis = maxOf(lastSeenAtMillis ?: 0L, receivedAtMillis),
    )
}

internal fun BatteryMonitorState.withoutConnection(status: String, at: Long = System.currentTimeMillis()): BatteryMonitorState = copy(
    disconnectedAtByAddress = if (connected && deviceAddress != null)
        disconnectedAtByAddress + (deviceAddress.uppercase(java.util.Locale.ROOT) to at) else disconnectedAtByAddress,
    connected = false,
    connecting = false,
    firmwareLoading = false,
    firmwareFresh = false,
    batteryConfigLoading = false,
    batteryConfigFresh = false,
    historyLoading = false,
    crankLoading = false,
    chargeSessionActive = false,
    chargeSessionConnectedAtMillis = null,
    chargePhase = 0,
    chargeStage2StartedAtMillis = null,
    connectionGeneration = connectionGeneration + 1,
    statusText = status,
)

/** ScanResult timestamps describe observation time, including delayed/batched delivery. */
internal fun scanObservationTimeMillis(timestampNanos: Long, nowElapsedNanos: Long, nowWallMillis: Long): Long {
    if (timestampNanos <= 0L || timestampNanos > nowElapsedNanos) return nowWallMillis
    val ageMillis = (nowElapsedNanos - timestampNanos) / 1_000_000L
    return (nowWallMillis - ageMillis).coerceAtLeast(0L)
}
