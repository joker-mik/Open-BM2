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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import de.batterymonitor.app.background.BackgroundBleMonitor
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private val SyncBg = Color(0xFF07090C)
private val SyncPanel = Color(0xFF15191F)
private val SyncAccent = Color(0xFF4AA8FF)

@Composable
internal fun HistoryUpdateSettingsScreen(vm: Bm2ViewModel, pad: PaddingValues, german: Boolean) {
    fun tr(de: String, en: String) = if (german) de else en
    val config by vm.historySyncConfiguration.collectAsState()
    // Observe the state to refresh the last-sync date when a foreground or
    // background synchronisation has just committed to local storage.
    val state by vm.state.collectAsState()
    val context = LocalContext.current

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(pad).background(SyncBg),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                tr("Aktualisierung History", "History updates"),
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                tr(
                    "Wählen Sie, wann gespeicherte Messpunkte automatisch über eine kurzzeitige Bluetooth-Verbindung abgeholt werden. Die Live-Übersicht empfängt unabhängig davon weiterhin Daten ohne diese Verbindung.",
                    "Choose when stored measurements are retrieved automatically through a temporary Bluetooth connection. The live overview continues to receive broadcasts independently of this setting.",
                ),
                color = Color.LightGray,
                modifier = Modifier.padding(top = 8.dp),
                fontSize = 13.sp,
            )
        }

        item {
            HistoryModeCard(
                selected = config.mode == HistorySyncMode.ALWAYS,
                title = tr("Immer", "Always"),
                description = tr(
                    "Sobald das ausgewählte Gerät in Reichweite ist, wird die History abgeholt. Bei dauerhafter Nähe erfolgt eine erneute Prüfung frühestens nach 15 Minuten. Die Verbindung wird danach geschlossen.",
                    "Retrieve history when the selected device comes into range. If it remains nearby, check again after at least 15 minutes. The connection is then closed.",
                ),
                onSelect = { vm.setHistorySyncMode(HistorySyncMode.ALWAYS) },
            )
        }

        item {
            HistoryModeCard(
                selected = config.mode == HistorySyncMode.NEVER,
                title = tr("Nie", "Never"),
                description = tr(
                    "Keine automatische History-Verbindung. Die Übersicht zeigt weiterhin empfangene Live-Daten. Manuelles Synchronisieren und ausdrücklich gestartete Tests bleiben möglich.",
                    "Never open a connection automatically for history. The overview still shows received live data. Manual syncing and explicitly started tests remain possible.",
                ),
                onSelect = { vm.setHistorySyncMode(HistorySyncMode.NEVER) },
            )
        }

        item {
            HistoryModeCard(
                selected = config.mode == HistorySyncMode.CHARGING,
                title = tr("Laden erkannt", "Charging detected"),
                description = tr(
                    "Beim Erkennen des Ladezustands wird die History abgerufen. Wenn der Ladezustand wieder endet, folgt ein weiterer Abruf für die letzten Messpunkte. Danach wird die Verbindung geschlossen. Laden erkannt bedeutet nicht zwingend, dass der Motor läuft.",
                    "Retrieve history when charging is detected and once more when charging ends, to include the final measurements. The connection is closed afterwards. Charging detected does not necessarily mean the engine is running.",
                ),
                onSelect = { vm.setHistorySyncMode(HistorySyncMode.CHARGING) },
            )
        }

        if (config.mode == HistorySyncMode.CHARGING) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = SyncPanel)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { vm.setHistoryBufferSafety(!config.preventBufferLoss) },
                        ) {
                            Checkbox(
                                checked = config.preventBufferLoss,
                                onCheckedChange = vm::setHistoryBufferSafety,
                            )
                            Text(
                                tr("Oder bei 80 % unbekannten Daten", "Or at 80% of unknown data"),
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Text(
                            tr(
                                "Zusätzliche Sicherung gegen Datenverlust: Auch ohne erkannten Ladevorgang wird bei Reichweite synchronisiert, wenn seit dem letzten erfolgreichen Abruf rechnerisch etwa 28 Tage vergangen sind. Grundlage: bis zu 35 Tage History mit einem Messpunkt alle 2 Minuten. Die genaue Kapazität ist noch nicht bestätigt – die 80 % sind eine Schätzung.",
                                "Extra protection against data loss: even without detected charging, sync when in range once approximately 28 days have elapsed since the last successful retrieval. Based on up to 35 days of history with one sample every 2 minutes. Exact usable capacity is unconfirmed, so 80% is an estimate.",
                            ),
                            color = Color.LightGray,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }

        item {
            val last = listOfNotNull(
                vm.lastHistorySyncMillis(),
                state.historyLastUpdatedMillis.takeIf { state.deviceAddress.equals(vm.preferredAddress, true) },
            ).maxOrNull()
            val formatted = last?.let {
                DateFormat.getDateTimeInstance(
                    DateFormat.MEDIUM, DateFormat.SHORT,
                    if (german) Locale.GERMANY else Locale.US,
                ).format(Date(it))
            } ?: tr("Noch kein erfolgreicher Abruf", "No successful retrieval yet")
            val estimated = last?.let { estimatedUnknownHistorySamples(System.currentTimeMillis(), it) }
            Card(colors = CardDefaults.cardColors(containerColor = SyncPanel)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("Zuletzt synchronisiert", "Last sync"), fontWeight = FontWeight.SemiBold)
                    Text(formatted)
                    if (config.mode == HistorySyncMode.CHARGING && config.preventBufferLoss) {
                        Text(
                            if (estimated == null) {
                                tr(
                                    "Ohne bisherigen Abruf wird bei nächster Reichweite zunächst synchronisiert.",
                                    "Without a previous sync, history is retrieved the next time the device is in range.",
                                )
                            } else {
                                val percent = (estimated * 100L / HISTORY_ESTIMATED_CAPACITY_SAMPLES).coerceAtMost(100L)
                                tr(
                                    "Geschätzter unbekannter Speicheranteil: $percent % (Schwelle 80 %).",
                                    "Estimated unknown storage share: $percent% (80% threshold).",
                                )
                            },
                            color = SyncAccent,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }

        if (config.mode != HistorySyncMode.NEVER) {
            item {
                Text(
                    tr(
                        if (BackgroundBleMonitor.hasBackgroundPermission(context)) {
                            "Automatische Abrufe im Hintergrund nutzen eine sichtbare Bluetooth-Synchronisierungsbenachrichtigung. Android kann den Start dennoch einschränken; bei fehlender Reichweite ist kein Abruf möglich."
                        } else {
                            "Für automatische Abrufe bei geschlossener App wird die Berechtigung „Standort immer zulassen“ benötigt. Bis dahin funktionieren automatische Abrufe nur, solange die App geöffnet ist."
                        },
                        if (BackgroundBleMonitor.hasBackgroundPermission(context)) {
                            "Background retrieval shows a Bluetooth sync notification. Android may still restrict starts, and the device must be in range."
                        } else {
                            "Automatic retrieval while the app is closed requires the “Allow all the time” location permission. Until then, automatic retrieval only works while the app is open."
                        },
                    ),
                    fontSize = 12.sp,
                    color = Color.LightGray,
                )
            }
        }
    }
}

@Composable
private fun HistoryModeCard(
    selected: Boolean,
    title: String,
    description: String,
    onSelect: () -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = SyncPanel)) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onSelect).padding(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            RadioButton(selected = selected, onClick = onSelect)
            Column(Modifier.padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(description, fontSize = 12.sp, color = Color.LightGray)
            }
        }
    }
}
