package de.batterymonitor.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import de.batterymonitor.app.ble.BatteryMonitorState
import kotlinx.coroutines.delay

@Composable
internal fun HistorySyncControl(
    vm: Bm2ViewModel,
    state: BatteryMonitorState,
    german: Boolean,
    scope: HistorySyncScope,
    modifier: Modifier = Modifier,
) {
    fun tr(de: String, en: String) = if (german) de else en
    val manualPhase by vm.historyManualSync.collectAsState()
    val sessionActive by vm.historySyncSessionActive.collectAsState()
    val batterySaving by vm.batterySaveInProgress.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    var refreshAt by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // Both broadcasts and a background sync lease can expire without a new BLE
    // state. Refresh only while this control is composed and the app is visible.
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                refreshAt = System.currentTimeMillis()
                delay(1_000L)
            }
        }
    }
    val availability = remember(vm, state, manualPhase, sessionActive, batterySaving, refreshAt) {
        // A new broadcast can be newer than the previous timer tick.
        vm.historySyncAvailability(state, System.currentTimeMillis())
    }
    val syncing = sessionActive || state.historyLoading || availability.blocker == HistorySyncBlocker.SYNC_ACTIVE
    val connecting = syncing && (state.connecting ||
        sessionActive && manualPhase == HistoryManualSyncPhase.CONNECTING)
    val blockerMessage = historySyncBlockerMessage(availability.blocker, german)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Button(
            onClick = { vm.syncHistoryNow(scope) },
            enabled = availability.canStart && !syncing,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(when {
                connecting -> tr("Verbinde …", "Connecting …")
                syncing -> tr("Synchronisiere …", "Syncing …")
                else -> tr("Synchronisieren", "Sync")
            })
        }
        if (syncing) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        } else {
            when (manualPhase) {
                HistoryManualSyncPhase.SUCCESS -> Text(
                    tr("Synchronisierung abgeschlossen.", "Sync completed."),
                    color = Color(0xFF6BCB77),
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                HistoryManualSyncPhase.PARTIAL -> {
                    Text(
                        tr("Geräteinfo und History synchronisiert. Die Startkurve konnte nicht neu gelesen werden.",
                            "Device info and history synced. The cranking curve could not be retrieved."),
                        color = Color(0xFFFFB14A),
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    state.crankFailureDetail?.let { detail ->
                        Text(detail, color = Color(0xFFFFB14A), fontSize = 12.sp)
                    }
                }
                HistoryManualSyncPhase.ERROR -> {
                    Text(
                        tr("Synchronisierung fehlgeschlagen. ", "Sync failed. ") +
                            (blockerMessage ?: tr(
                                "Bitte BM2 und Bluetooth-Verbindung prüfen und erneut versuchen.",
                                "Check the BM2 and Bluetooth connection, then try again.",
                            )),
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    if (scope == HistorySyncScope.ALL_DATA) {
                        state.crankFailureDetail?.let { detail ->
                            Text(detail, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                        }
                    }
                }
                else -> Unit
            }
            if (blockerMessage != null && manualPhase != HistoryManualSyncPhase.ERROR) {
                Text(
                    blockerMessage,
                    color = Color(0xFFBFC5CE),
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
    }
}

private fun historySyncBlockerMessage(blocker: HistorySyncBlocker, german: Boolean): String? {
    fun tr(de: String, en: String) = if (german) de else en
    return when (blocker) {
        HistorySyncBlocker.NONE -> null
        HistorySyncBlocker.NO_DEVICE -> tr("Bitte zuerst ein BM2 auswählen.", "Select a BM2 first.")
        HistorySyncBlocker.BLUETOOTH_UNAVAILABLE -> tr("Bitte Bluetooth einschalten.", "Turn on Bluetooth.")
        HistorySyncBlocker.PERMISSION_MISSING -> tr(
            "Bluetooth-Berechtigung fehlt. Bitte in den App-Einstellungen erlauben.",
            "Bluetooth permission is missing. Allow it in the app settings.",
        )
        HistorySyncBlocker.SYNC_ACTIVE -> tr("Eine Synchronisierung läuft bereits.", "A sync is already running.")
        HistorySyncBlocker.DEVICE_BUSY -> tr("Eine andere Geräteaktion läuft. Bitte kurz warten.", "Another device operation is running. Please wait.")
        HistorySyncBlocker.OTHER_DEVICE -> tr("Ein anderes Gerät ist verbunden oder verbindet sich. Bitte zuerst trennen.", "Another device is connected or connecting. Disconnect it first.")
        HistorySyncBlocker.OUT_OF_RANGE -> tr("BM2 nicht in Reichweite. Bitte näher an das ausgewählte Gerät gehen.", "BM2 out of range. Move closer to the selected device.")
    }
}
