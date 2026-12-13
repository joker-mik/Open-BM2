package de.batterymonitor.app

import android.Manifest
import android.os.Build
import android.content.Intent
import android.provider.Settings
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
import androidx.compose.runtime.DisposableEffect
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
import de.batterymonitor.app.background.BackgroundAlertEvaluator
import de.batterymonitor.app.background.NotificationDelivery
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import de.batterymonitor.app.background.NotificationConfig
import de.batterymonitor.app.background.NotificationSettings

@Composable
internal fun NotificationSettingsScreen(pad: PaddingValues, german: Boolean) {
    val context = LocalContext.current
    fun tr(de: String, en: String) = if (german) de else en

    var config by remember { mutableStateOf(NotificationSettings.load(context)) }
    var diagnostics by remember { mutableStateOf(BackgroundAlertEvaluator.diagnostics(context)) }
    var testResult by remember { mutableStateOf<Boolean?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        BackgroundAlertEvaluator.evaluateLatestSnapshot(context)
        diagnostics = BackgroundAlertEvaluator.diagnostics(context)
    }
    DisposableEffect(context, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                BackgroundAlertEvaluator.evaluateLatestSnapshot(context)
                diagnostics = BackgroundAlertEvaluator.diagnostics(context)
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val locale = if (german) Locale.GERMANY else Locale.US
    fun date(at: Long?): String = at?.let {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM, locale).format(Date(it))
    } ?: tr("noch nicht", "not yet")
    fun deliveryLabel(value: String): String = when (value) {
        "READY" -> tr("Freigegeben", "Allowed")
        "POSTED" -> tr("An Android übergeben", "Posted to Android")
        "PERMISSION_MISSING" -> tr("Android-Berechtigung fehlt", "Android permission missing")
        "APP_DISABLED" -> tr("App-Meldungen deaktiviert", "App notifications disabled")
        "CHANNEL_DISABLED" -> tr("Meldungskanal deaktiviert", "Notification channel disabled")
        "SYSTEM_ERROR" -> tr("Android hat die Meldung abgelehnt", "Android rejected the notification")
        else -> value
    }

    fun save(newConfig: NotificationConfig) {
        config = newConfig
        NotificationSettings.save(context, newConfig)
        BackgroundBleMonitor.startForPreferredDevice(context)
        BackgroundAlertEvaluator.evaluateLatestSnapshot(context)
        diagnostics = BackgroundAlertEvaluator.diagnostics(context)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(pad).background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("Meldungsdiagnose", "Notification diagnostics"), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(tr("Android: ", "Android: ") + deliveryLabel(diagnostics.availability.name))
                    Text(tr("Letzter BLE-Broadcast: ", "Last BLE advertisement: ") + date(diagnostics.lastAdvertisementAt))
                    Text(tr("Letzte Messwertprüfung: ", "Last reading evaluation: ") + date(diagnostics.lastEvaluationAt) +
                        (diagnostics.lastSource?.let { " · $it" } ?: ""))
                    Text(tr("Hintergrund-Standort: ", "Background location: ") +
                        if (diagnostics.backgroundAllowed) tr("erlaubt", "allowed") else tr("fehlt", "missing"))
                    diagnostics.scanError?.let { Text(tr("BLE-Scanfehler: ", "BLE scan error: ") + it) }
                    diagnostics.lastAttempt?.let {
                        Text(tr("Letzter Meldeversuch: ", "Last notification attempt: ") + date(diagnostics.lastAttemptAt) + " · " + deliveryLabel(it))
                    }
                    if (Build.VERSION.SDK_INT >= 33 && diagnostics.availability == NotificationDelivery.PERMISSION_MISSING) {
                        Button(onClick = { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) },
                            modifier = Modifier.fillMaxWidth()) { Text(tr("Benachrichtigungen erlauben", "Allow notifications")) }
                    }
                    Button(onClick = {
                        context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                    }, modifier = Modifier.fillMaxWidth()) { Text(tr("Android-Meldungseinstellungen", "Android notification settings")) }
                    Button(onClick = {
                        testResult = BackgroundAlertEvaluator.sendTestNotification(context, german)
                        diagnostics = BackgroundAlertEvaluator.diagnostics(context)
                    }, modifier = Modifier.fillMaxWidth()) { Text(tr("Testmeldung senden", "Send test notification")) }
                    testResult?.let {
                        Text(if (it) tr("An Android übergeben. Bitte Benachrichtigungsleiste prüfen.", "Posted to Android. Check the notification shade.")
                            else tr("Testmeldung blockiert. Bitte Android-Einstellungen prüfen.", "Test notification blocked. Check Android settings."))
                    }
                    Button(onClick = { diagnostics = BackgroundAlertEvaluator.diagnostics(context) },
                        modifier = Modifier.fillMaxWidth()) { Text(tr("Status aktualisieren", "Refresh status")) }
                }
            }
        }

        item {
            SettingCard(
                title = tr("Tägliche Spannungs-Meldung", "Periodic voltage report"),
                checked = config.voltageReportEnabled,
                onChecked = { save(config.copy(voltageReportEnabled = it)) },
            ) {
                Text(tr("Einmal alle ${config.voltageReportHours} Stunden beim nächsten frischen BM2-Messwert. Kein zusätzlicher Bluetooth-Abruf nur für die Meldung.", "Once every ${config.voltageReportHours} hours on the next fresh BM2 reading. No extra Bluetooth connection just to send the report."), color = Color.LightGray)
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
                Text(tr("Einmalige Prüfung 30 Sekunden nach erkanntem Ladeende. Warnung nur, wenn der BM2 dann weiterhin keine Ladung und Aktivitätsflag 1 meldet.", "One check 30 seconds after detected charging ends. Alerts only if the BM2 still reports no charging and activity flag 1."), color = Color.LightGray)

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
