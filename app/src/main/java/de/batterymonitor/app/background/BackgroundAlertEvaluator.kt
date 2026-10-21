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
import java.util.Locale

object BackgroundAlertEvaluator {
    private const val CHANNEL = "batterymonitor_alerts"
    private const val OVER_VOLTAGE_THRESHOLD = 15.0f
    private const val ACTIVITY_WARN_DELAY_MS = 30_000L

    fun evaluate(context: Context, voltage: Float, soc: Int, status: Int, crankVoltage: Float, crankStatus: Int, now: Long) =
        evaluateBroadcast(context, voltage, soc, status, crankVoltage, crankStatus, now)

    fun evaluateBroadcast(context: Context, voltage: Float, soc: Int, status: Int, crankVoltage: Float, crankStatus: Int, now: Long) {
        val address = BackgroundScanReceiver.preferredAddress(context) ?: return
        val cfg = NotificationSettings.load(context)
        val p = BackgroundScanReceiver.devicePreferences(context, address)

        if (cfg.voltageAlarmEnabled) {
            // Der BM2 liefert bereits einen elektrischen Status im Broadcast.
            // Status 2/3 verwenden wir zusätzlich zum SOC als passive
            // Niedrigspannungswarnung, ohne eine GATT-Verbindung zu benötigen.
            val oldVoltageLevel = p.getInt("last_voltage_status_level", 0)
            val voltageLevel = when (status) {
                3 -> 2
                2 -> 1
                else -> 0
            }
            if (voltageLevel > oldVoltageLevel) {
                val title = if (voltageLevel == 2) {
                    "BM2: Batteriespannung sehr niedrig"
                } else {
                    "BM2: Batteriespannung niedrig"
                }
                notify(context, 1006, title, String.format(Locale.US, "%.2f V · SOC %d%% · Status %d", voltage, soc, status))
            }
            p.edit().putInt("last_voltage_status_level", voltageLevel).apply()

            val oldLevel = p.getInt("last_soc_level", 0)
            val level = when {
                soc <= cfg.criticalSoc -> 2
                soc <= cfg.warningSoc -> 1
                else -> 0
            }
            if (level > oldLevel) {
                val title = if (level == 2) "BM2: Batterie sehr niedrig" else "BM2: Batterie niedrig"
                notify(context, 1001, title, String.format(Locale.US, "%.2f V · SOC %d%%", voltage, soc))
            }
            p.edit().putInt("last_soc_level", level).apply()
        } else {
            p.edit()
                .putInt("last_voltage_status_level", 0)
                .putInt("last_soc_level", 0)
                .apply()
        }

        if (cfg.unusualStartEnabled && crankStatus != 1) {
            val fingerprint = "${(crankVoltage * 100).toInt()}:$crankStatus"
            val cooldown = cfg.unusualStartCooldownHours * 3_600_000L
            if (fingerprint != p.getString("last_crank_fp", null) && now - p.getLong("last_crank_notify", 0L) >= cooldown) {
                notify(context, 1002, "BM2: Ungewöhnlicher Startvorgang", String.format(Locale.US, "Startwert %.2f V · Bewertung %d", crankVoltage, crankStatus))
                p.edit().putLong("last_crank_notify", now).apply()
            }
            p.edit().putString("last_crank_fp", fingerprint).apply()
        }

        if (cfg.voltageReportEnabled) {
            val interval = cfg.voltageReportHours * 3_600_000L
            if (now - p.getLong("last_voltage_report", 0L) >= interval) {
                notify(context, 1003, "BM2 Spannungsstatus", String.format(Locale.US, "%.2f V · SOC %d%% · Status %d", voltage, soc, status))
                p.edit().putLong("last_voltage_report", now).apply()
            }
        }

        evaluateOverVoltage(context, voltage, cfg, p)
    }

    fun evaluateLive(context: Context, voltage: Float, status: Int, activityFlag: Int, now: Long) {
        val address = BackgroundScanReceiver.preferredAddress(context) ?: return
        val cfg = NotificationSettings.load(context)
        val p = BackgroundScanReceiver.devicePreferences(context, address)
        evaluateOverVoltage(context, voltage, cfg, p)

        if (!cfg.insufficientChargingEnabled) {
            p.edit().remove("activity_bad_since").putBoolean("activity_bad_notified", false).apply()
            return
        }

        val bad = activityFlag == 1 && status != 4
        if (!bad) {
            p.edit().remove("activity_bad_since").putBoolean("activity_bad_notified", false).apply()
            return
        }

        val since = p.getLong("activity_bad_since", 0L)
        if (since == 0L) {
            p.edit().putLong("activity_bad_since", now).apply()
            return
        }
        if (!p.getBoolean("activity_bad_notified", false) && now - since >= ACTIVITY_WARN_DELAY_MS) {
            notify(context, 1005, "BM2: Ladespannung ungenügend", String.format(Locale.US, "Aktivzustand >30 s, Status %d, %.2f V", status, voltage))
            p.edit().putBoolean("activity_bad_notified", true).apply()
        }
    }

    private fun evaluateOverVoltage(context: Context, voltage: Float, cfg: NotificationConfig, p: SharedPreferences) {
        if (!cfg.overVoltageEnabled) {
            p.edit().putBoolean("over_voltage_notified", false).apply()
            return
        }
        val high = voltage > OVER_VOLTAGE_THRESHOLD
        val notified = p.getBoolean("over_voltage_notified", false)
        if (high && !notified) {
            notify(context, 1004, "BM2: Spannung zu hoch", String.format(Locale.US, "%.2f V · über 15,00 V", voltage))
        }
        p.edit().putBoolean("over_voltage_notified", high).apply()
    }

    private fun notify(context: Context, id: Int, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Battery Monitor Meldungen", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val openApp = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(id, notification)
    }
}
