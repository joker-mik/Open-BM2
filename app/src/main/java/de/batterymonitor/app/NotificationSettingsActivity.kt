package de.batterymonitor.app

import android.Manifest
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import de.batterymonitor.app.background.BackgroundBleMonitor
import de.batterymonitor.app.background.NotificationConfig
import de.batterymonitor.app.background.NotificationSettings
import java.util.Locale

private val NotificationBackground = Color(0xFF07090C)
private val NotificationSurface = Color(0xFF15191F)
private val NotificationSurface2 = Color(0xFF20262E)
private val NotificationAccent = Color(0xFF4AA8FF)

class NotificationSettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = NotificationAccent,
                    onPrimary = Color.White,
                    background = NotificationBackground,
                    onBackground = Color.White,
                    surface = NotificationSurface,
                    onSurface = Color.White,
                    surfaceVariant = NotificationSurface2,
                    onSurfaceVariant = Color.LightGray,
                ),
            ) {
                NotificationSettingsScreen(onBack = { finish() })
            }
        }
    }
}

@Composable
private fun NotificationSettingsScreen(onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val userPrefs = context.getSharedPreferences("batterymonitor_user", Context.MODE_PRIVATE)
    val languageMode = userPrefs.getString("language_mode", Bm2ViewModel.LANGUAGE_SYSTEM) ?: Bm2ViewModel.LANGUAGE_SYSTEM
    val german = when (languageMode) {
        Bm2ViewModel.LANGUAGE_DE -> true
        Bm2ViewModel.LANGUAGE_EN -> false
        else -> Locale.getDefault().language.equals("de", ignoreCase = true)
    }
    fun tr(de: String, en: String) = if (german) de else en

    var config by remember { mutableStateOf(NotificationSettings.load(context)) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    fun save(newConfig: NotificationConfig) {
        config = newConfig
        NotificationSettings.save(context, newConfig)
        BackgroundBleMonitor.startForPreferredDevice(context)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(NotificationBackground),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = onBack,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NotificationAccent,
                        contentColor = Color.White,
                    ),
                ) { Text(tr("Zurück", "Back")) }
                Text(tr("Meldungen", "Notifications"), fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp))
            }
        }

        if (Build.VERSION.SDK_INT >= 33) item {
            Button(
                onClick = { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = NotificationAccent,
                    contentColor = Color.White,
                ),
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
                Text(tr("Warnung nach mindestens 30 s BM2-Aktivzustand bei Status ≠ 4. Dafür werden F5/GATT-Daten benötigt.", "Alert after at least 30 s BM2 activity while status ≠ 4. This requires F5/GATT data."), color = Color.LightGray)
            }
        }

        item {
            SettingCard(
                title = tr("Spannung zu hoch", "Voltage too high"),
                checked = config.overVoltageEnabled,
                onChecked = { save(config.copy(overVoltageEnabled = it)) },
            ) {
                Text(tr("Warnung bei mehr als 15,00 V. Das ist kein automatischer Reglerdefekt-Nachweis.", "Alert above 15.00 V. This does not by itself prove a regulator fault."), color = Color.LightGray)
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = NotificationSurface2,
                    contentColor = Color.White,
                ),
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text(tr("Hintergrundmodus", "Background mode"), fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(tr("Broadcast wird passiv ohne GATT überwacht. Status 4 und Activity-Flag sind kein sicherer Motorlaufnachweis.", "Broadcast is monitored passively without GATT. Status 4 and the activity flag do not prove engine running."), color = Color.LightGray)
                }
            }
        }
    }
}

@Composable
private fun SettingCard(title: String, checked: Boolean, onChecked: (Boolean) -> Unit, content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = NotificationSurface,
            contentColor = Color.White,
        ),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold)
                Switch(checked = checked, onCheckedChange = onChecked)
            }
            content()
        }
    }
}
