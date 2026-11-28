package de.batterymonitor.app.background

import de.batterymonitor.app.ble.BatteryMonitorState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first

internal suspend fun awaitChargingProbe(state: StateFlow<BatteryMonitorState>, address: String, generation: Long): String {
    fun ended(s: BatteryMonitorState) = !s.connected || s.connectionGeneration != generation ||
        !s.deviceAddress.equals(address, true)
    // Activity can change after the first F5. Allow it to appear before starting
    // the separate 30-second interval that qualifies the alarm.
    val candidate = kotlinx.coroutines.withTimeoutOrNull(30_000L) {
        state.first { s -> ended(s) || (s.liveGeneration == generation &&
            s.live?.activityFlag == 1 && s.live.status != 4) }
    }
    return when {
        candidate == null -> "Kein passendes Live-Paket in 30 s"
        ended(candidate) -> "Verbindung gewechselt oder getrennt"
        else -> {
            val done = kotlinx.coroutines.withTimeoutOrNull(45_000L) {
                state.combine(BackgroundAlertEvaluator.chargingCheck) { s, check ->
                    when {
                        ended(s) -> "Verbindung gewechselt oder getrennt"
                        check != null && check.address.equals(address, true) &&
                            check.time == s.liveReceivedAtMillis && check.time >= (candidate.liveReceivedAtMillis ?: 0L) &&
                            check.outcome != ChargingOutcome.TIMING -> check.outcome.name
                        else -> null
                    }
                }.first { it != null }
            }
            done ?: "Zeitlimit ohne abschließenden Messwert"
        }
    }
}

internal fun shouldProbeInBackground(enabled: Boolean, status: Int, lastAttempt: Long, now: Long): Boolean =
    enabled && status != 4 && (lastAttempt == 0L || now - lastAttempt !in 0L until 120_000L)
