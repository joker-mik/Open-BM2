package de.batterymonitor.app.background

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import de.batterymonitor.app.MainActivity
import de.batterymonitor.app.KnownDeviceStore
import de.batterymonitor.app.overviewStatusName
import de.batterymonitor.app.protocol.LiveData
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

object BackgroundAlertEvaluator {
    private val latestCheck = MutableStateFlow<ChargingCheck?>(null)
    internal val chargingCheck = latestCheck.asStateFlow()

    private const val CHANNEL = "batterymonitor_alerts"
    private const val OVER_VOLTAGE_THRESHOLD = 15.0f

    fun evaluate(context: Context, voltage: Float, soc: Int, status: Int, crankVoltage: Float, crankStatus: Int, now: Long) =
        evaluateBroadcast(context, voltage, soc, status, crankVoltage, crankStatus, now)

    @Synchronized
    fun evaluateBroadcast(context: Context, voltage: Float, soc: Int, status: Int, crankVoltage: Float, crankStatus: Int, now: Long) {
        val address = BackgroundScanReceiver.preferredAddress(context) ?: return
        if (!freshAlertReading(now, System.currentTimeMillis())) return
        val cfg = NotificationSettings.load(context)
        val p = deliveryPreferences(context, address)
        evaluateMeasurement(context, address, voltage, soc, status, now, cfg, p, "Broadcast")

        // The F5 message has no saved crank result. Only advertisements
        // advance this independent notification state.
        if (!freshOrderedAlertReading(now, p.getLong("last_crank_observed", 0L), System.currentTimeMillis())) return
        p.edit().putLong("last_crank_observed", now).apply()
        if (!cfg.unusualStartEnabled || crankStatus == 1) {
            p.edit().remove("last_crank_fp").apply()
        } else if (crankVoltage.isFinite() && crankVoltage > 0f) {
            val fingerprint = "${(crankVoltage * 100).toInt()}:$crankStatus"
            val cooldown = cfg.unusualStartCooldownHours * 3_600_000L
            if (fingerprint != p.getString("last_crank_fp", null) &&
                periodicNotificationDue(now, p.getLong("last_crank_notify", 0L), cooldown)) {
                if (notify(context, address, 1002, "Ungewöhnlicher Startvorgang",
                        String.format(Locale.GERMANY, "Startspannung %.2f V", crankVoltage))) {
                    p.edit().putLong("last_crank_notify", now).putString("last_crank_fp", fingerprint).apply()
                }
            }
        }
    }

    /** Resume/settings permission change may reuse a still-fresh observation,
     * but must never fabricate a report from stale data or open a GATT session. */
    fun evaluateLatestSnapshot(context: Context) {
        val address = BackgroundScanReceiver.preferredAddress(context) ?: return
        val snapshot = BackgroundScanReceiver.loadSnapshot(context, address) ?: return
        val adv = snapshot.advertisement
        evaluateBroadcast(context, adv.voltage, adv.soc, adv.status,
            adv.savedCrankVoltage, adv.crankStatus, snapshot.receivedAtMillis)
    }

    private fun deliveryPreferences(context: Context, address: String): SharedPreferences {
        val p = BackgroundScanReceiver.devicePreferences(context, address)
        if (p.getInt("notification_delivery_version", 0) < 2) {
            // Previous releases advanced these markers even when Android
            // rejected delivery. Re-arm once; keep all measurements/settings.
            // An already delivered, still-active warning may repeat once.
            p.edit().remove("last_soc_level").remove("last_crank_fp")
                .remove("last_crank_notify").remove("last_voltage_report")
                .remove("over_voltage_notified").putInt("notification_delivery_version", 2).apply()
        }
        return p
    }

    private fun evaluateMeasurement(
        context: Context, address: String, voltage: Float, soc: Int, status: Int, observedAt: Long,
        cfg: NotificationConfig, p: SharedPreferences, source: String,
    ) {
        if (!voltage.isFinite() || voltage <= 0f || soc !in 0..100 || status !in 1..4 ||
            !freshOrderedAlertReading(observedAt, p.getLong("last_alert_measurement_at", 0L), System.currentTimeMillis())) return
        p.edit().putLong("last_alert_measurement_at", observedAt).apply()
        val reading = String.format(Locale.GERMANY, "%.2f V · SOC %d %%", voltage, soc)
        if (p.contains("last_voltage_status_level")) {
            NotificationManagerCompat.from(context).cancel(1006)
            p.edit().remove("last_voltage_status_level").apply()
        }
        val previousLevel = p.getInt("last_soc_level", 0)
        val level = if (cfg.voltageAlarmEnabled) voltageAlarmLevel(status, soc, cfg.warningSoc, cfg.criticalSoc) else 0
        // Keep the existing charging alarm log; no extra per-F5 diagnostic log.
        if (source == "Broadcast") {
            ChargeAlarmLog.record(context, address, "Broadcast", "Status=$status Alarmstufe=$level", reading, observedAt)
        }
        val accepted = if (level > previousLevel) {
            val title = if (level == 2) "Batterie kritisch" else "Batteriewarnung"
            notify(context, address, 1001, title, reading)
        } else false
        val nextLevel = notifiedAlarmLevel(previousLevel, level, accepted)
        if (nextLevel != previousLevel) p.edit().putInt("last_soc_level", nextLevel).apply()

        if (cfg.voltageReportEnabled &&
            periodicNotificationDue(observedAt, p.getLong("last_voltage_report", 0L), cfg.voltageReportHours * 3_600_000L)) {
            if (notify(context, address, 1003, "Spannungsbericht", "$reading · ${overviewStatusName(status, german = true)}")) {
                p.edit().putLong("last_voltage_report", observedAt).apply()
            }
        }
        evaluateOverVoltage(context, address, voltage, cfg, p)
    }

    @Synchronized
    internal fun evaluateLive(context: Context, address: String, live: LiveData, now: Long) {
        if (!address.equals(BackgroundScanReceiver.preferredAddress(context), true) ||
            !freshAlertReading(now, System.currentTimeMillis())) return
        val cfg = NotificationSettings.load(context)
        val p = deliveryPreferences(context, address)
        evaluateMeasurement(context, address, live.voltage, live.soc, live.status, now, cfg, p, "F5")
        val loss = ChargingLossPreferences.observe(context, address, live.status, now)
        val elapsed = if (loss.pendingSince > 0L) (now - loss.pendingSince).coerceAtLeast(0L) / 1000 else 0L
        val outcome = when {
            !cfg.insufficientChargingEnabled -> ChargingOutcome.OFF
            live.status == 4 -> ChargingOutcome.CHARGING
            live.status !in 1..3 || live.activityFlag !in 0..1 -> ChargingOutcome.TIMING
            loss.pendingSince == 0L -> ChargingOutcome.IDLE
            now < loss.lastObservedAt || !loss.due(now) -> ChargingOutcome.TIMING
            !ChargingLossPreferences.consume(context, address, loss.pendingSince) -> ChargingOutcome.IDLE
            live.activityFlag == 0 -> ChargingOutcome.INACTIVE
            notify(context, address, 1005, "Ladespannung ungenügend", String.format(Locale.GERMANY,
                "%.2f V · 30 s nach Ladeende weiterhin Aktivitätsflag gesetzt", live.voltage)) -> ChargingOutcome.SENT
            else -> ChargingOutcome.BLOCKED
        }
        ChargeAlarmLog.record(context, address, "F5", "$outcome Flag=${live.activityFlag} Status=${live.status}",
            "Seit beobachtetem Ladeende: $elapsed s", now)
        latestCheck.value = ChargingCheck(address, now, live.voltage, live.activityFlag, live.status, elapsed, null, outcome)
    }

    private fun evaluateOverVoltage(context: Context, address: String, voltage: Float, cfg: NotificationConfig, p: SharedPreferences) {
        if (!cfg.overVoltageEnabled) {
            p.edit().putBoolean("over_voltage_notified", false).apply()
            return
        }
        val high = voltage > OVER_VOLTAGE_THRESHOLD
        val notified = p.getBoolean("over_voltage_notified", false)
        val accepted = if (high && !notified) {
            notify(context, address, 1004, "Spannung zu hoch", String.format(Locale.GERMANY, "%.2f V · über 15,00 V", voltage))
        } else false
        val next = notifiedAlarmLevel(if (notified) 1 else 0, if (high) 1 else 0, accepted) == 1
        if (next != notified) p.edit().putBoolean("over_voltage_notified", next).apply()
    }

    private fun deliveryAvailability(context: Context): NotificationDelivery {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            return NotificationDelivery.PERMISSION_MISSING
        return runCatching {
            val nm = context.getSystemService(NotificationManager::class.java)
                ?: return NotificationDelivery.SYSTEM_ERROR
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Battery Monitor Meldungen", NotificationManager.IMPORTANCE_DEFAULT))
            when {
                !nm.areNotificationsEnabled() -> NotificationDelivery.APP_DISABLED
                nm.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE -> NotificationDelivery.CHANNEL_DISABLED
                else -> NotificationDelivery.READY
            }
        }.getOrDefault(NotificationDelivery.SYSTEM_ERROR)
    }

    private fun notify(context: Context, address: String, id: Int, title: String, text: String): Boolean {
        val availability = deliveryAvailability(context)
        val accepted = availability == NotificationDelivery.READY && runCatching {
            val openApp = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            // Read the current saved name at delivery time; no BLE lookup
            // and no dependency on an open Activity or ViewModel.
            val userPrefs = context.getSharedPreferences("batterymonitor_user", Context.MODE_PRIVATE)
            val selectedAddress = userPrefs.getString("preferred_device_address", null)
            val notificationTitle = batteryNotificationTitle(
                address = address,
                subject = title,
                selectedAddress = selectedAddress,
                selectedDisplayName = userPrefs.getString("preferred_device_display_name", null),
                selectedBluetoothName = userPrefs.getString("preferred_device_bt_name", null),
                knownDevices = if (address.equals(selectedAddress, true)) emptyList()
                    else KnownDeviceStore(userPrefs).load(),
            )
            val notification = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_more)
                .setContentTitle(notificationTitle)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(openApp)
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(context).notify(id, notification)
            true
        }.getOrDefault(false)
        return accepted
    }
}

private enum class NotificationDelivery { READY, PERMISSION_MISSING, APP_DISABLED, CHANNEL_DISABLED, SYSTEM_ERROR }

internal fun voltageAlarmLevel(status: Int, soc: Int, warningSoc: Int, criticalSoc: Int): Int = when {
    status == 3 || soc <= criticalSoc -> 2
    status == 2 || soc <= warningSoc -> 1
    else -> 0
}

internal enum class ChargingOutcome { OFF, IDLE, INACTIVE, CHARGING, TIMING, SENT, BLOCKED }

internal data class ChargingCheck(
    val address: String,
    val time: Long,
    val voltage: Float,
    val activity: Int,
    val status: Int,
    val elapsedSeconds: Long,
    val previousSeconds: Long?,
    val outcome: ChargingOutcome,
)
