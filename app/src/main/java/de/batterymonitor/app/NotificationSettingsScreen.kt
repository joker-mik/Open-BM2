package de.batterymonitor.app

import android.content.ClipboardManager
import android.content.ClipData
import android.widget.Toast
import de.batterymonitor.app.background.ChargeAlarmLog
import android.Manifest
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.saveable.rememberSaveable
import de.batterymonitor.app.background.BackgroundAlertEvaluator
import de.batterymonitor.app.background.ChargingOutcome
import de.batterymonitor.app.ble.BatteryMonitorState
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.batterymonitor.app.background.BackgroundBleMonitor
import de.batterymonitor.app.background.NotificationConfig
import de.batterymonitor.app.background.NotificationSettings

@Composable
internal fun NotificationSettingsScreen(pad: PaddingValues, german: Boolean, state: BatteryMonitorState, vm: Bm2ViewModel) {
    val context = LocalContext.current
    fun tr(de: String, en: String) = if (german) de else en

    var diagnose by rememberSaveable { mutableStateOf(false) }
    var config by remember { mutableStateOf(NotificationSettings.load(context)) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    fun save(newConfig: NotificationConfig) {
        config = newConfig
        NotificationSettings.save(context, newConfig)
        BackgroundBleMonitor.startForPreferredDevice(context)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(pad).background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (Build.VERSION.SDK_INT >= 33) item {
            Button(
                onClick = { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(tr("Benachrichtigungen erlauben", "Allow notifications"))
            }
        }

        item {
            SettingCard(
                title = tr("Tägliche Spannungs-Meldung", "Periodic voltage report"),
                checked = config.voltageReportEnabled,
                onChecked = { save(config.copy(voltageReportEnabled = it)) },
            ) {
                Text(tr("Einmal alle ${config.voltageReportHours} Stunden", "Once every ${config.voltageReportHours} hours"), color = Color.LightGray)
                Slider(value = config.voltageReportHours.toFloat(), onValueChange = { save(config.copy(voltageReportHours = it.toInt().coerceIn(1, 24))) }, valueRange = 1f..24f, steps = 22)
            }
        }

        item {
            SettingCard(
                title = tr("Ungewöhnlicher Startvorgang", "Unusual crank event"),
                checked = config.unusualStartEnabled,
                onChecked = { save(config.copy(unusualStartEnabled = it)) },
            ) {
                Text(tr("Meldung höchstens alle ${config.unusualStartCooldownHours} Stunden", "At most one alert every ${config.unusualStartCooldownHours} hours"), color = Color.LightGray)
                Slider(value = config.unusualStartCooldownHours.toFloat(), onValueChange = { save(config.copy(unusualStartCooldownHours = it.toInt().coerceIn(1, 24))) }, valueRange = 1f..24f, steps = 22)
            }
        }

        item {
            SettingCard(
                title = tr("Spannungs-Alarm", "Battery alarm"),
                checked = config.voltageAlarmEnabled,
                onChecked = { save(config.copy(voltageAlarmEnabled = it)) },
            ) {
                Text(tr("Warnung bei SOC ≤ ${config.warningSoc}%", "Warning at SOC ≤ ${config.warningSoc}%"))
                Slider(value = config.warningSoc.toFloat(), onValueChange = { save(config.copy(warningSoc = it.toInt().coerceIn(config.criticalSoc, 99))) }, valueRange = 10f..90f, steps = 79)
                Text(tr("Kritisch bei SOC ≤ ${config.criticalSoc}%", "Critical at SOC ≤ ${config.criticalSoc}%"))
                Slider(value = config.criticalSoc.toFloat(), onValueChange = { save(config.copy(criticalSoc = it.toInt().coerceIn(1, config.warningSoc))) }, valueRange = 1f..80f, steps = 78)
            }
        }

        item {
            SettingCard(
                title = tr("Ladespannung ungenügend", "Charging voltage insufficient"),
                checked = config.insufficientChargingEnabled,
                onChecked = { save(config.copy(insufficientChargingEnabled = it)) },
            ) {
                Text(tr("Warnung, wenn der BM2 über die Verbindung mindestens 30 Sekunden lang Aktivität meldet, ohne Ladung zu erkennen.", "Alerts when live readings from the BM2 indicate activity without charging for at least 30 seconds."), color = Color.LightGray)
                TextButton(onClick = { diagnose = !diagnose }) {
                    Text(if (diagnose) tr("Diagnose ausblenden", "Hide diagnostics") else tr("Diagnose anzeigen", "Show diagnostics"))
                }
                if (diagnose) {
                    val latest by BackgroundAlertEvaluator.chargingCheck.collectAsState()
                    val check = latest?.takeIf { it.address.equals(vm.preferredAddress, true) }
                    val selected = state.deviceAddress?.equals(vm.preferredAddress, true) == true
                    val connection = when {
                        selected && state.connected -> tr("verbunden", "connected")
                        selected && state.connecting -> tr("Verbindungsaufbau", "connecting")
                        else -> tr("getrennt", "disconnected")
                    }
                    Text("GATT: $connection")
                    if (check == null) {
                        Text(tr("Noch kein Live-Paket für dieses Gerät empfangen.", "No live packet received for this device yet."))
                    } else {
                        val stamp = DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(check.time))
                        val volts = String.format(if (german) Locale.GERMANY else Locale.US, "%.2f V", check.voltage)
                        Text(tr("Letztes Live-Paket: ", "Last live packet: ") + "$stamp · $volts")
                        Text(tr("Aktivitätsflag", "Activity flag") + ": ${check.activity} · Status ${check.status}")
                        Text(tr("Prüfdauer beim letzten Paket", "Duration at last packet") + ": ${check.elapsedSeconds} / 30 s")
                        check.previousSeconds?.let { Text(tr("Vor dem letzten Rücksetzen", "Before last reset") + ": $it s") }
                        Text(when (check.outcome) {
                            ChargingOutcome.OFF -> tr("Alarm ausgeschaltet", "Alert switched off")
                            ChargingOutcome.INACTIVE -> tr("BM2 meldet keine Aktivität", "BM2 reports no activity")
                            ChargingOutcome.CHARGING -> tr("BM2 erkennt Ladung", "BM2 detects charging")
                            ChargingOutcome.TIMING -> tr("Aktiv ohne Ladung · Zeit läuft", "Active without charging · timing")
                            ChargingOutcome.SENT, ChargingOutcome.ALREADY_SENT -> tr("Alarm an Android übergeben", "Alert posted to Android")
                            ChargingOutcome.BLOCKED -> tr("Android blockiert die Benachrichtigung", "Notification blocked by Android")
                        })
                    }
                    vm.preferredAddress?.let { address ->
                        TextButton(onClick = {
                            val log = ChargeAlarmLog.read(context, address)
                            if (log.isNotBlank()) {
                                context.getSystemService(ClipboardManager::class.java)
                                    .setPrimaryClip(ClipData.newPlainText("BM2 Ladealarm", log))
                            }
                            val message = if (log.isBlank()) tr("Noch keine Einträge", "No entries yet")
                                else tr("Protokoll kopiert", "Log copied")
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        }) { Text(tr("Alarmprotokoll kopieren", "Copy alert log")) }
                    }
                    if (!state.connected && !state.connecting && vm.preferredAddress != null) {
                        TextButton(onClick = vm::connectPreferred) { Text(tr("GATT verbinden", "Connect GATT")) }
                    }
                }
            }
        }

        item {
            SettingCard(
                title = tr("Spannung zu hoch", "Voltage too high"),
                checked = config.overVoltageEnabled,
                onChecked = { save(config.copy(overVoltageEnabled = it)) },
            ) {
                Text(tr("Warnung, wenn Spannung über 15,00V. Eventuell ist der Regler defekt", "Warning if voltage exceeds 15.00 V. The regulator may be defective."), color = Color.LightGray)
            }
        }

    }
}

@Composable
private fun SettingCard(title: String, checked: Boolean, onChecked: (Boolean) -> Unit, content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, modifier = Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Switch(checked = checked, onCheckedChange = onChecked)
            }
            content()
        }
    }
}
