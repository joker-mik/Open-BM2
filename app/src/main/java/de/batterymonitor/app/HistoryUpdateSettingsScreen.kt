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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.saveable.rememberSaveable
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
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    val selectedAddress = vm.preferredAddress
    var showHelp by rememberSaveable { mutableStateOf(false) }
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
    val hasBackgroundPermission = BackgroundBleMonitor.hasBackgroundPermission(context)

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(pad).background(SyncBg),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    tr("Automatischer Abruf", "Automatic retrieval"),
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                TestHelpButton(tr("Hilfe zur History-Aktualisierung", "History update help")) { showHelp = true }
            }
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = SyncPanel)) {
                Column(Modifier.fillMaxWidth()) {
                    CompactHistoryOption(
                        title = tr("Immer", "Always"),
                        selected = config.mode == HistorySyncMode.ALWAYS,
                        onSelect = { vm.setHistorySyncMode(HistorySyncMode.ALWAYS) },
        
                    )
                    CompactHistoryOption(
                        title = tr("Nie", "Never"),
                        selected = config.mode == HistorySyncMode.NEVER,
                        onSelect = { vm.setHistorySyncMode(HistorySyncMode.NEVER) },
        
                    )
                    CompactHistoryOption(
                        title = tr("Bei Motorstart", "At engine start"),
                        selected = config.mode == HistorySyncMode.CHARGING,
                        onSelect = { vm.setHistorySyncMode(HistorySyncMode.CHARGING) },
        
                    )
                }
            }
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
                            tr("Oder bei über 80 % unbekannten Daten", "Or above 80% unknown data"),
                            fontSize = 14.sp,
                            modifier = Modifier
                                .weight(1f)
                                .clickable { vm.setHistoryBufferSafety(!config.preventBufferLoss) },
                        )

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
            HistorySyncControl(vm, state, german)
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

            }
        }
    }

    if (showHelp) {
        AlertDialog(
            onDismissRequest = { showHelp = false },
            title = { Text(tr("Hilfe zur History-Aktualisierung", "History update help")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    HistoryHelp.values().forEach { topic ->
                        val (title, explanation) = historyHelpText(topic, german, hasBackgroundPermission)
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(title, fontWeight = FontWeight.SemiBold)
                            Text(explanation, fontSize = 14.sp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showHelp = false }) { Text(tr("Schließen", "Close")) } },
        )
    }
}

private fun historyHelpText(help: HistoryHelp, german: Boolean, hasBackgroundPermission: Boolean): Pair<String, String> {
    fun tr(de: String, en: String) = if (german) de else en
    return when (help) {
        HistoryHelp.GENERAL -> tr("Aktualisierung History", "History updates") to tr(
            "Diese Einstellung steuert automatische History- und Startkurvenabrufe über GATT. Die normale Live-Übersicht wird weiterhin über Bluetooth-Broadcasts aktualisiert. Manuelle Abrufe und ausdrücklich gestartete Tests sind unabhängig davon möglich.",
            "These settings control automatic history and cranking curve downloads through GATT. The live overview continues receiving Bluetooth broadcasts. Manual downloads and explicitly started tests are independent.",
        )
        HistoryHelp.ALWAYS -> tr("Immer", "Always") to tr(
            "Sobald das ausgewählte Gerät in Reichweite ist, werden History und die verfügbare Startkurve abgerufen. Bei dauerhafter Reichweite erneut nach 15 Minuten und zusätzlich bei Ladeende. Ladebeginn allein löst keinen zusätzlichen Abruf aus. Die GATT-Verbindung wird nach jedem Abruf getrennt.",
            "Retrieve history and the available cranking curve when the selected device comes into range, again after 15 minutes of continuous presence, and at charging end. Charging start alone does not trigger an extra retrieval. GATT disconnects after each retrieval.",
        )
        HistoryHelp.NEVER -> tr("Nie", "Never") to tr(
            "History und Startkurven werden ausschließlich manuell abgerufen: durch Herunterziehen der jeweiligen Ansicht oder über den vollständigen Sync-Button. Live-Anzeige und aktivierte Benachrichtigungen einschließlich der Ladeprüfung bleiben unabhängig davon aktiv.",
            "History and cranking curves are retrieved only manually: by pulling down the corresponding view or using the full Sync button. Live readings and enabled notifications, including the charging check, remain independent.",
        )
        HistoryHelp.CHARGING -> tr("Bei Motorstart", "At engine start") to tr(
            "Bei Ladebeginn (Gerätestatus 4) werden die Startkurve und die History über dieselbe GATT-Verbindung abgeholt. Bei Ladeende wird nur die History erneut abgeholt. Externes Laden kann ebenfalls Status 4 auslösen: Das ist kein sicherer Motorlaufnachweis.",
            "Retrieve the cranking curve and history over one GATT connection when charging starts (status 4). When charging ends, retrieve history only. An external charger may also trigger status 4: this does not prove the engine is running.",
        )
        HistoryHelp.BUFFER -> tr("80 % unbekannte Daten", "80% unknown data") to tr(
            "Zusätzlicher Schutz vor Datenverlust: Sobald die geschätzte Menge unbekannter Daten über 80 % liegt (mehr als ungefähr 28 Tage), werden History und verfügbare Startkurve bei Kontakt auch ohne Ladeerkennung abgerufen. Bei unbekanntem letztem Abruf wird vorsorglich synchronisiert. Grundlage sind bis zu 35 Tage History im 2-Minuten-Raster, rechnerisch 25.200 Messpunkte. Die tatsächliche nutzbare Speicherkapazität ist noch nicht exakt nachgewiesen.",
            "Additional protection against data loss: when the estimated unknown data exceeds 80% (more than roughly 28 days), retrieve history and the available cranking curve when in range regardless of charging. If the last retrieval is unknown, sync as a precaution. Based on up to 35 days of history at 2-minute intervals, approximately 25,200 samples. Exact usable device capacity is not yet verified.",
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
        HistoryHelp.MANUAL -> tr("Synchronisieren", "Sync") to tr(
            "Hier werden die Geräteinformationen, die gesamte verfügbare History und der letzte im BM2 verfügbare Startvorgang abgerufen. Die App verbindet sich bei Bedarf automatisch mit dem Gerät in Reichweite. Ein neuer Start- oder Ladetest wird dabei nicht gestartet. Bereits gespeicherte Daten bleiben erhalten, auch wenn ein Abruf fehlschlägt. Dieser Button führt den vollständigen Abruf auch bei „Nie“ aus. Herunterziehen in Fahrten oder History lädt nur die History, im Startvorgang nur die verfügbare Startkurve. Eine bereits abgeholte Startkurve kann ohne Antwort bleiben; das ist kein Fehler.",
            "This retrieves device information, all available history and the last cranking record available on the BM2. The app connects automatically when the device is in range. It does not start a new cranking or charging test. Previously saved data is preserved even if a retrieval fails. This button performs the complete retrieval, including in “Never” mode. Pulling down in Trips or History retrieves only history, while Cranking retrieves only the available cranking curve. A previously retrieved cranking curve may return no reply; this is normal.",
        )
    }
}

@Composable
private fun CompactHistoryOption(
    title: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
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
    }
}
