package de.batterymonitor.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.batterymonitor.app.background.BackgroundBleMonitor
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.Locale

private val SyncBg = Color(0xFF07090C)
private val SyncPanel = Color(0xFF15191F)
private val SyncAccent = Color(0xFF4AA8FF)
private val SyncSubtle = Color(0xFFBFC5CE)

private enum class HistoryHelp {
    GENERAL, ALWAYS, NEVER, CHARGING, BUFFER, STORAGE, BACKGROUND, MANUAL,
}

@Composable
internal fun HistoryUpdateSettingsScreen(vm: Bm2ViewModel, pad: PaddingValues, german: Boolean) {
    fun tr(de: String, en: String) = if (german) de else en
    val config by vm.historySyncConfiguration.collectAsState()
    val manualPhase by vm.historyManualSync.collectAsState()
    val sessionActive by vm.historySyncSessionActive.collectAsState()
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    val selectedAddress = vm.preferredAddress
    var activeHelp by remember { mutableStateOf<HistoryHelp?>(null) }
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // Refresh the estimate without creating a Bluetooth connection.
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L)
            nowMillis = System.currentTimeMillis()
        }
    }

    val last = listOfNotNull(
        vm.lastHistorySyncMillis(),
        state.historyLastUpdatedMillis.takeIf { state.deviceAddress.equals(selectedAddress, true) },
    ).maxOrNull()
    val locale = if (german) Locale.GERMANY else Locale.US
    val formatCount = NumberFormat.getIntegerInstance(locale)
    val estimate = if (selectedAddress == null) null else estimatedPendingHistory(nowMillis, last)
    val possibleOverflow = estimate?.mayHaveOverwrittenOldData == true
    val visibleEstimate = estimate?.stillOnDeviceAtMost
    val lastFormatted = last?.let {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale).format(Date(it))
    } ?: tr("Noch kein erfolgreicher Abruf", "No completed sync yet")
    val busy = manualPhase == HistoryManualSyncPhase.CONNECTING || manualPhase == HistoryManualSyncPhase.READING
    val canStart = selectedAddress != null && state.bluetoothAvailable && state.blePermissionGranted &&
        !busy && !sessionActive && !state.chargeSessionActive && state.chargePhase == 0 &&
        !state.historyLoading && !state.batteryConfigLoading && !state.firmwareLoading &&
        !state.crankLoading && !state.connecting
    val hasBackgroundPermission = BackgroundBleMonitor.hasBackgroundPermission(context)

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(pad).background(SyncBg),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    tr("Aktualisierung History", "History updates"),
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                HistoryInfoButton(german) { activeHelp = HistoryHelp.GENERAL }
            }
        }

        item {
            CompactHistoryOption(
                title = tr("Immer", "Always"),
                selected = config.mode == HistorySyncMode.ALWAYS,
                german = german,
                onSelect = { vm.setHistorySyncMode(HistorySyncMode.ALWAYS) },
                onInfo = { activeHelp = HistoryHelp.ALWAYS },
            )
        }
        item {
            CompactHistoryOption(
                title = tr("Nie", "Never"),
                selected = config.mode == HistorySyncMode.NEVER,
                german = german,
                onSelect = { vm.setHistorySyncMode(HistorySyncMode.NEVER) },
                onInfo = { activeHelp = HistoryHelp.NEVER },
            )
        }
        item {
            CompactHistoryOption(
                title = tr("Laden erkannt", "Charging detected"),
                selected = config.mode == HistorySyncMode.CHARGING,
                german = german,
                onSelect = { vm.setHistorySyncMode(HistorySyncMode.CHARGING) },
                onInfo = { activeHelp = HistoryHelp.CHARGING },
            )
        }

        if (config.mode == HistorySyncMode.CHARGING) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = SyncPanel)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 6.dp, end = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = config.preventBufferLoss,
                            onCheckedChange = vm::setHistoryBufferSafety,
                        )
                        Text(
                            tr("Oder bei 80 % unbekannten Daten", "Or at 80% unknown data"),
                            fontSize = 14.sp,
                            modifier = Modifier
                                .weight(1f)
                                .clickable { vm.setHistoryBufferSafety(!config.preventBufferLoss) },
                        )
                        HistoryInfoButton(german) { activeHelp = HistoryHelp.BUFFER }
                    }
                }
            }
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = SyncPanel)) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            tr("Noch nicht synchronisiert", "Not yet synchronized"),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        HistoryInfoButton(german) { activeHelp = HistoryHelp.STORAGE }
                    }
                    Text(
                        when {
                            selectedAddress == null -> "—"
                            visibleEstimate == null -> tr("Unbekannt", "Unknown")
                            else -> {
                                val share = NumberFormat.getPercentInstance(locale).apply {
                                    maximumFractionDigits = 1
                                }.format(visibleEstimate.toDouble() / HISTORY_ESTIMATED_CAPACITY_SAMPLES)
                                val prefix = if (possibleOverflow) tr("bis zu ", "up to ") else "≈ "
                                prefix + formatCount.format(visibleEstimate) + " " +
                                    tr("Messpunkte", "samples") + " (" + share.replace(' ', '\u00a0') + ")"
                            }
                        },
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Bold,
                        color = SyncAccent,
                    )
                    if (possibleOverflow) {
                        Text(
                            tr("Ältere Daten könnten bereits überschrieben sein.", "Older data may already have been overwritten."),
                            fontSize = 12.sp,
                            color = Color(0xFFFFB14A),
                        )
                    }
                    Text(
                        tr("Letzter erfolgreicher Abruf: ", "Last completed sync: ") + lastFormatted,
                        fontSize = 12.sp,
                        color = SyncSubtle,
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = vm::syncAllHistoryNow,
                    enabled = canStart,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(tr("Jetzt vollständig synchronisieren", "Sync all history now"))
                }
                HistoryInfoButton(german) { activeHelp = HistoryHelp.MANUAL }
            }
        }
        if (busy) {
            item {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    when (manualPhase) {
                        HistoryManualSyncPhase.CONNECTING -> tr(
                            "Bluetooth-Verbindung wird aufgebaut …",
                            "Connecting via Bluetooth …",
                        )
                        else -> tr(
                            "Alle verfügbaren History-Daten werden abgerufen …",
                            "Retrieving all available history data …",
                        )
                    },
                    fontSize = 12.sp,
                    color = SyncSubtle,
                )
                if (state.historyLoading && state.historyReceivedBytes > 0) {
                    Text(
                        tr("Empfangen: ", "Received: ") +
                            formatCount.format(state.historyReceivedBytes) + " Byte",
                        fontSize = 12.sp,
                        color = SyncSubtle,
                    )
                }
            }
        } else if (sessionActive) {
            item {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    tr(
                        "Automatische History-Synchronisierung läuft …",
                        "Automatic history synchronization is running …",
                    ),
                    fontSize = 12.sp,
                    color = SyncSubtle,
                )
            }
        } else if (manualPhase == HistoryManualSyncPhase.SUCCESS) {
            item {
                Text(
                    tr("Vollständiger History-Abruf abgeschlossen.", "Full history retrieval completed."),
                    color = Color(0xFF6BCB77),
                    fontSize = 12.sp,
                )
            }
        } else if (manualPhase == HistoryManualSyncPhase.ERROR) {
            item {
                Text(
                    tr(
                        "Abruf nicht möglich oder fehlgeschlagen. Bitte Reichweite, Berechtigungen und laufende Geräteaktionen prüfen.",
                        "Retrieval failed or could not start. Check range, permissions and other device operations.",
                    ),
                    color = Color(0xFFFFB14A),
                    fontSize = 12.sp,
                )
            }
        }

        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    if (hasBackgroundPermission) tr(
                        "Hintergrundabruf: erlaubt", "Background updates: permitted",
                    ) else tr(
                        "Hintergrundabruf: Berechtigung fehlt", "Background updates: permission missing",
                    ),
                    fontSize = 12.sp,
                    color = SyncSubtle,
                    modifier = Modifier.weight(1f),
                )
                HistoryInfoButton(german) { activeHelp = HistoryHelp.BACKGROUND }
            }
        }
    }

    activeHelp?.let { help ->
        val (title, explanation) = when (help) {
            HistoryHelp.GENERAL -> tr("Aktualisierung History", "History updates") to tr(
                "Diese Einstellung steuert nur automatische History-Abrufe über GATT. Die normale Live-Übersicht wird weiterhin über Bluetooth-Broadcasts aktualisiert. Manuelle Abrufe und ausdrücklich gestartete Tests sind unabhängig davon möglich.",
                "These settings only control automatic history downloads through GATT. The live overview continues receiving Bluetooth broadcasts. Manual downloads and explicitly started tests are independent.",
            )
            HistoryHelp.ALWAYS -> tr("Immer", "Always") to tr(
                "Sobald das ausgewählte Gerät in Reichweite ist, werden die gespeicherten Messpunkte automatisch abgerufen. Bei dauerhafter Reichweite frühestens nach 15 Minuten erneut. Die GATT-Verbindung wird nach jedem Abruf getrennt.",
                "Retrieve stored measurements automatically when the selected device comes into range. While it remains nearby, retry at most once every 15 minutes. GATT disconnects after each retrieval.",
            )
            HistoryHelp.NEVER -> tr("Nie", "Never") to tr(
                "Es werden keine automatischen GATT-Verbindungen für die History aufgebaut. Live-Anzeige und Benachrichtigungen bleiben aktiv. Der Button „Jetzt vollständig synchronisieren“ funktioniert weiterhin.",
                "No automatic GATT connections are opened for history. Live data and notifications continue. The “Sync all history now” button still works.",
            )
            HistoryHelp.CHARGING -> tr("Laden erkannt", "Charging detected") to tr(
                "Bei erkanntem Ladestatus (Gerätestatus 4) wird die History abgeholt. Wenn der Ladestatus endet, erfolgt ein weiterer Abruf, damit auch die letzten Messpunkte gespeichert werden. Externes Laden kann ebenfalls Status 4 auslösen: Das ist kein sicherer Motorlaufnachweis.",
                "Retrieve history when the monitor reports charging (status 4), and once more when charging ends to include the final samples. An external charger may also trigger status 4: this does not prove the engine is running.",
            )
            HistoryHelp.BUFFER -> tr("80 % unbekannte Daten", "80% unknown data") to tr(
                "Zusätzlicher Schutz vor Datenverlust: Wenn seit dem letzten erfolgreichen Abruf ungefähr 28 Tage vergangen sind, wird auch ohne Ladeerkennung bei Reichweite synchronisiert. Grundlage sind bis zu 35 Tage History im 2-Minuten-Raster, rechnerisch 25.200 Messpunkte. Die tatsächliche nutzbare Speicherkapazität ist noch nicht exakt nachgewiesen.",
                "Additional protection against data loss: after roughly 28 days since the last successful retrieval, sync when in range even without charging. Based on up to 35 days of history at 2-minute intervals, approximately 25,200 samples. Exact usable device capacity is not yet verified.",
            )
            HistoryHelp.STORAGE -> tr("Nicht synchronisierte Messpunkte", "Unsynchronized measurements") to tr(
                "Ohne GATT können weder der genaue aktuelle Füllstand noch die exakte Anzahl unbekannter Messpunkte ausgelesen werden. Die Anzeige schätzt die Zahl aus dem letzten erfolgreichen Abruf und einem neuen Messpunkt alle zwei Minuten. Die Prozentangabe bezieht sich auf den geschätzten 35-Tage-Speicher mit 25.200 Messpunkten. Bei längerer Pause können ältere Punkte bereits überschrieben sein. Der manuelle Abruf fordert über E7/E3 alle momentan verfügbaren Messpunkte an, nicht nur die Schätzung.",
                "Without GATT, the exact device fill level and number of unknown samples cannot be read. The displayed count is an estimate based on the last completed sync and one new sample every two minutes. The percentage refers to the estimated 35-day capacity of 25,200 samples. Older data may have been overwritten after longer gaps. Manual sync requests every currently available sample through E7/E3, not merely the estimated amount.",
            )
            HistoryHelp.BACKGROUND -> tr("Hintergrundabruf", "Background retrieval") to tr(
                if (hasBackgroundPermission) {
                    "Hintergrund-Bluetooth-Abrufe verwenden kurzzeitig einen Dienst mit sichtbarer Benachrichtigung. Android kann solche Verbindungen durch Energieverwaltung einschränken oder verzögern. Reichweite ist erforderlich."
                } else {
                    "Für automatische Bluetooth-Abrufe bei geschlossener App wird die Hintergrundstandortberechtigung („Immer zulassen“) benötigt. Ohne diese sind automatische Abrufe nur bei geöffneter App möglich."
                },
                if (hasBackgroundPermission) {
                    "Background Bluetooth retrieval uses a temporary service with a visible notification. Android power management may restrict or delay these connections. The device must be in range."
                } else {
                    "Automatic Bluetooth retrieval while the app is closed needs background location permission (“Allow all the time”). Without it, automatic downloads only work while the app is open."
                },
            )
            HistoryHelp.MANUAL -> tr("Vollständig synchronisieren", "Sync all history") to tr(
                "Die App verbindet sich bei Bedarf automatisch, liest die aktuell gespeicherte Anzahl (E7) und fordert sämtliche verfügbaren History-Messpunkte (E3) an. Nach dem Speichern wird die selbst aufgebaute Verbindung wieder geschlossen. Die bereits lokal gespeicherte History bleibt erhalten, auch wenn der Abruf fehlschlägt. Der Abruf ist auch bei der Einstellung „Nie“ möglich.",
                "The app connects automatically if needed, reads the current sample count (E7) and requests all available history samples (E3). Once stored, it closes any connection it opened. Previously saved local history is preserved even if the retrieval fails. This works in “Never” mode too.",
            )
        }
        AlertDialog(
            onDismissRequest = { activeHelp = null },
            title = { Text(title) },
            text = { Text(explanation) },
            confirmButton = {
                TextButton(onClick = { activeHelp = null }) {
                    Text(tr("Schließen", "Close"))
                }
            },
        )
    }
}

@Composable
private fun CompactHistoryOption(
    title: String,
    selected: Boolean,
    german: Boolean,
    onSelect: () -> Unit,
    onInfo: () -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = SyncPanel)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = onSelect)
            Text(
                title,
                fontSize = 16.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.weight(1f).clickable(onClick = onSelect).padding(start = 6.dp, top = 10.dp, bottom = 10.dp),
            )
            HistoryInfoButton(german, onInfo)
        }
    }
}

@Composable
private fun HistoryInfoButton(german: Boolean, onClick: () -> Unit) {
    val description = if (german) "Weitere Informationen" else "More information"
    IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = description }) {
        Text("ⓘ", color = SyncAccent, fontSize = 21.sp)
    }
}
