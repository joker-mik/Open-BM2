package de.openbm2.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.openbm2.app.background.BackgroundBleMonitor
import de.openbm2.app.background.NotificationConfig
import de.openbm2.app.background.NotificationSettings

class NotificationSettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                NotificationSettingsScreen(onBack = { finish() })
            }
        }
    }
}

@Composable
private fun NotificationSettingsScreen(onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var config by remember { mutableStateOf(NotificationSettings.load(context)) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    fun save(newConfig: NotificationConfig) {
        config = newConfig
        NotificationSettings.save(context, newConfig)
        BackgroundBleMonitor.startForPreferredDevice(context)
    }

    Column(
        Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onBack) { Text("Zurueck") }
            Text("Meldungen", fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp))
        }

        if (Build.VERSION.SDK_INT >= 33) {
            Button(
                onClick = { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Benachrichtigungen erlauben") }
        }

        SettingCard(
            title = "Taegliche Spannungs-Meldung",
            checked = config.voltageReportEnabled,
            onChecked = { save(config.copy(voltageReportEnabled = it)) },
        ) {
            Text("Einmal uebertragen alle ${config.voltageReportHours} Stunden", color = Color.LightGray)
            Slider(
                value = config.voltageReportHours.toFloat(),
                onValueChange = { save(config.copy(voltageReportHours = it.toInt().coerceIn(1, 24))) },
                valueRange = 1f..24f,
                steps = 22,
            )
        }

        SettingCard(
            title = "Ungewoehnlicher Startvorgang Meldung",
            checked = config.unusualStartEnabled,
            onChecked = { save(config.copy(unusualStartEnabled = it)) },
        ) {
            Text("Meldung hoechstens alle ${config.unusualStartCooldownHours} Stunden", color = Color.LightGray)
            Slider(
                value = config.unusualStartCooldownHours.toFloat(),
                onValueChange = { save(config.copy(unusualStartCooldownHours = it.toInt().coerceIn(1, 24))) },
                valueRange = 1f..24f,
                steps = 22,
            )
        }

        SettingCard(
            title = "Spannungs-Alarm",
            checked = config.voltageAlarmEnabled,
            onChecked = { save(config.copy(voltageAlarmEnabled = it)) },
        ) {
            Text("Warnung bei SOC <= ${config.warningSoc}%")
            Slider(
                value = config.warningSoc.toFloat(),
                onValueChange = { save(config.copy(warningSoc = it.toInt().coerceIn(config.criticalSoc, 99))) },
                valueRange = 10f..90f,
                steps = 79,
            )
            Text("Kritisch bei SOC <= ${config.criticalSoc}%")
            Slider(
                value = config.criticalSoc.toFloat(),
                onValueChange = { save(config.copy(criticalSoc = it.toInt().coerceIn(1, config.warningSoc))) },
                valueRange = 1f..80f,
                steps = 78,
            )
        }

        SettingCard(
            title = "Ladespannung ungenuegend",
            checked = config.insufficientChargingEnabled,
            onChecked = { save(config.copy(insufficientChargingEnabled = it)) },
        ) {
            Text("Warnung, wenn BM2-Aktivzustand mindestens 30 s anliegt und Status nicht 4 ist.", color = Color.LightGray)
        }

        SettingCard(
            title = "Spannung zu hoch",
            checked = config.overVoltageEnabled,
            onChecked = { save(config.copy(overVoltageEnabled = it)) },
        ) {
            Text("Warnung bei mehr als 15,00 V. Kein automatischer Reglerdefekt-Nachweis.", color = Color.LightGray)
        }

        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF20262E))) {
            Column(Modifier.padding(14.dp)) {
                Text("Hintergrundmodus", fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text("Broadcast wird ohne GATT passiv ueberwacht. Fuer die 30-s-Aktivregel ist F5/GATT erforderlich; Status 4 und Activity-Flag sind kein sicherer Motorlaufnachweis.", color = Color.LightGray)
            }
        }
    }
}

@Composable
private fun SettingCard(
    title: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
    content: @Composable () -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF15191F))) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold)
                Switch(checked = checked, onCheckedChange = onChecked)
            }
            content()
        }
    }
}
