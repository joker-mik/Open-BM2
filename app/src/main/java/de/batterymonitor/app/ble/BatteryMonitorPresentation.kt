package de.batterymonitor.app.ble

import de.batterymonitor.app.protocol.ReAdvertisement

enum class MeasurementSource { LIVE, ADVERTISEMENT }

enum class CrankMeasurementSource { E6, ADVERTISEMENT, LEGACY_UNCONFIRMED }

/** A received start result, never a value inferred from the live voltage or curve minimum. */
data class DisplayCrankMeasurement(
    val voltage: Float,
    val status: Int,
    val receivedAtMillis: Long,
    val source: CrankMeasurementSource,
    val deviceAddress: String,
    val refreshSuggested: Boolean = false,
)

data class DisplayMeasurement(
    val voltage: Float,
    val soc: Int,
    val status: Int,
    val receivedAtMillis: Long,
    val source: MeasurementSource,
)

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

/**
 * A later advertisement is a later receipt, not proof of a newer start. Keep the
 * E6 result paired with its stored curve; use advertising only until E6 has been
 * read. A changed broadcast can suggest an E6 refresh, but must not overwrite it.
 */
fun BatteryMonitorState.latestCrankMeasurement(
    address: String? = deviceAddress ?: advertisementAddress,
    retained: DisplayCrankMeasurement? = null,
): DisplayCrankMeasurement? {
    address ?: return null
    val receivedE6 = crankTest?.takeIf {
        deviceAddress.equals(address, true) && it.crankVoltage.isFinite() && it.crankVoltage > 0f
    }
        ?.let { value -> crankReceivedAtMillis?.takeIf { it > 0L }?.let { time ->
            DisplayCrankMeasurement(value.crankVoltage, value.status, time, CrankMeasurementSource.E6, address)
        } }
    val retainedResult = retained?.takeIf {
        it.source != CrankMeasurementSource.ADVERTISEMENT && it.deviceAddress.equals(address, true) && it.receivedAtMillis > 0L &&
            it.voltage.isFinite() && it.voltage > 0f
    }
    val saved = listOfNotNull(receivedE6, retainedResult).maxByOrNull { it.receivedAtMillis }
    val broadcast = advertisement?.takeIf {
        advertisementAddress.equals(address, true) && it.savedCrankVoltage.isFinite() && it.savedCrankVoltage > 0f
    }?.let { value -> advertisementReceivedAtMillis?.takeIf { it > 0L }?.let { time ->
        DisplayCrankMeasurement(value.savedCrankVoltage, value.crankStatus, time, CrankMeasurementSource.ADVERTISEMENT, address)
    } }
    return saved?.copy(refreshSuggested = saved.source == CrankMeasurementSource.LEGACY_UNCONFIRMED ||
        (broadcast != null && broadcast.receivedAtMillis > saved.receivedAtMillis &&
            (broadcast.voltage != saved.voltage || broadcast.status != saved.status))) ?: broadcast
}

/** Shared wording for every product screen; the numeric BLE codes stay unchanged. */
fun batteryStatusLabel(status: Int, german: Boolean): String = when (status) {
    1 -> if (german) "Batterie in Ordnung" else "Battery OK"
    2 -> if (german) "Batterie niedrig" else "Battery low"
    3 -> if (german) "Batterie leer" else "Battery empty"
    4 -> if (german) "Batterie wird geladen" else "Battery charging"
    else -> if (german) "Unbekannter Zustand ($status)" else "Unknown condition ($status)"
}

fun crankStatusLabel(status: Int, german: Boolean): String = when (status) {
    1 -> if (german) "Startspannung OK" else "Cranking voltage OK"
    2 -> if (german) "Startspannung niedrig" else "Cranking voltage low"
    0 -> if (german) "Keine Bewertung" else "No rating"
    else -> if (german) "Unbekannte Startbewertung ($status)" else "Unknown start rating ($status)"
}

fun batteryChemistryLabel(type: Int, german: Boolean): String = when (type) {
    1 -> if (german) "Blei-Säure" else "Lead-acid"
    2 -> "AGM"
    3 -> if (german) "Benutzerdefiniert" else "Custom"
    else -> if (german) "Unbekannter Batterietyp ($type)" else "Unknown battery type ($type)"
}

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

internal fun BatteryMonitorState.withoutConnection(status: String): BatteryMonitorState = copy(
    connected = false,
    connecting = false,
    firmwareLoading = false,
    firmwareFresh = false,
    batteryConfigLoading = false,
    batteryConfigFresh = false,
    historyLoading = false,
    crankLoading = false,
    chargePhase = 0,
    connectionGeneration = connectionGeneration + 1,
    statusText = status,
)

/** ScanResult timestamps describe observation time, including delayed/batched delivery. */
internal fun scanObservationTimeMillis(timestampNanos: Long, nowElapsedNanos: Long, nowWallMillis: Long): Long {
    if (timestampNanos <= 0L || timestampNanos > nowElapsedNanos) return nowWallMillis
    val ageMillis = (nowElapsedNanos - timestampNanos) / 1_000_000L
    return (nowWallMillis - ageMillis).coerceAtLeast(0L)
}

