package de.batterymonitor.app.background

import de.batterymonitor.app.ble.BatteryMonitorState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Called only after the 30-second passive charging-loss delay. Wait for a
 * fresh evaluated F5 in this connection, not a second 30-second activity window. */
internal suspend fun awaitChargingProbe(
    state: StateFlow<BatteryMonitorState>, address: String, generation: Long, startedAt: Long,
): String = withTimeoutOrNull(10_000L) {
    state.combine(BackgroundAlertEvaluator.chargingCheck) { s, check ->
        when {
            !s.connected || s.connectionGeneration != generation ||
                !s.deviceAddress.equals(address, true) -> "Verbindung gewechselt oder getrennt"
            s.liveGeneration == generation && check != null && check.address.equals(address, true) &&
                check.time == s.liveReceivedAtMillis && check.time >= startedAt &&
                check.outcome != ChargingOutcome.TIMING -> check.outcome.name
            else -> null
        }
    }.first { it != null }
} ?: "Kein gültiges F5-Prüfergebnis in 10 s"
