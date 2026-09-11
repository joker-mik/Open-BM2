package de.openbm2.app.background

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import de.openbm2.app.MainActivity
import java.util.Locale

object BackgroundAlertEvaluator {
    private const val CHANNEL = "openbm2_alerts"

    fun evaluate(context: Context, voltage: Float, soc: Int, status: Int, crankVoltage: Float, crankStatus: Int, now: Long) {
        val cfg = NotificationSettings.load(context)
        val p = context.getSharedPreferences(BackgroundScanReceiver.PREFS, Context.MODE_PRIVATE)

        if (cfg.voltageAlarmEnabled) {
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
        }

        if (cfg.unusualStartEnabled && crankStatus != 1) {
            val fingerprint = "${(crankVoltage * 100).toInt()}:$crankStatus"
            val cooldown = cfg.unusualStartCooldownHours * 3600000L
            if (fingerprint != p.getString("last_crank_fp", null) && now - p.getLong("last_crank_notify", 0L) >= cooldown) {
                notify(context, 1002, "BM2: Ungewöhnlicher Startvorgang", String.format(Locale.US, "Startwert %.2f V · Bewertung %d", crankVoltage, crankStatus))
                p.edit().putLong("last_crank_notify", now).apply()
            }
            p.edit().putString("last_crank_fp", fingerprint).apply()
        }

        if (cfg.voltageReportEnabled) {
            val interval = cfg.voltageReportHours * 3600000L
            if (now - p.getLong("last_voltage_report", 0L) >= interval) {
                notify(context, 1003, "BM2 Spannungsstatus", String.format(Locale.US, "%.2f V · SOC %d%% · Status %d", voltage, soc, status))
                p.edit().putLong("last_voltage_report", now).apply()
            }
        }
    }

    private fun notify(context: Context, id: Int, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Open BM2 Meldungen", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val openApp = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(id, notification)
    }
}
