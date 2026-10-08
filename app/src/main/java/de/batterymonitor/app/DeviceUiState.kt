package de.batterymonitor.app

import de.batterymonitor.app.ble.BatteryMonitorState

internal const val MEASUREMENT_MAX_AGE_MS = 5_000L

internal data class Measurement(
    val voltage: Float,
    val soc: Int,
    val status: Int,
    val receivedAtMillis: Long,
) {
    fun isFresh(now: Long): Boolean = now - receivedAtMillis in 0 until MEASUREMENT_MAX_AGE_MS
}

/** Choose by reception time, never by transport. A handover must not revive old data. */
internal fun latestMeasurement(state: BatteryMonitorState, address: String?): Measurement? {
    if (address == null) return null
    val live = state.live?.let { value ->
        state.liveReceivedAtMillis?.takeIf { state.deviceAddress.equals(address, true) }?.let {
            Measurement(value.voltage, value.soc, value.status, it)
        }
    }
    val broadcast = state.advertisement?.let { value ->
        state.advertisementReceivedAtMillis?.takeIf { state.advertisementAddress.equals(address, true) }?.let {
            Measurement(value.voltage, value.soc, value.status, it)
        }
    }
    return listOfNotNull(live, broadcast).maxByOrNull { it.receivedAtMillis }
}

internal data class BatteryConfiguration(
    val type: Int,
    val customMode: Int,
    val curve: List<Float>?,
) {
    val usesCurve: Boolean get() = type == 3 && customMode == 2
    fun isValid(): Boolean = type in 1..3 && customMode in 1..2 &&
        (!usesCurve || (curve?.size == 11 && curve.all { it.isFinite() && it in 8f..16f }))
}
