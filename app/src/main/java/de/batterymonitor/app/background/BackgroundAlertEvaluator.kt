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
        val cfg = NotificationSettings.load(context)
        val p = BackgroundScanReceiver.devicePreferences(context, address)

        val reading = String.format(Locale.GERMANY, "%.2f V · SOC %d %%", voltage, soc)
        // Retire the separate device-status notification from older app versions.
        if (p.contains("last_voltage_status_level")) {
            NotificationManagerCompat.from(context).cancel(1006)
            p.edit().remove("last_voltage_status_level").apply()
        }

        val previousLevel = p.getInt("last_soc_level", 0)
        val level = if (cfg.voltageAlarmEnabled) {
            voltageAlarmLevel(status, soc, cfg.warningSoc, cfg.criticalSoc)
        } else 0
        ChargeAlarmLog.record(context, address, "Broadcast", "Status=$status Alarmstufe=$level", reading, now)
        if (level > previousLevel) {
            val title = if (level == 2) "BM2: Batterie kritisch" else "BM2: Batteriewarnung"
            notify(context, 1001, title, reading)
        }
        if (level != previousLevel) p.edit().putInt("last_soc_level", level).apply()

        if (cfg.unusualStartEnabled && crankStatus != 1) {
            val fingerprint = "${(crankVoltage * 100).toInt()}:$crankStatus"
            val cooldown = cfg.unusualStartCooldownHours * 3_600_000L
            if (fingerprint != p.getString("last_crank_fp", null) && now - p.getLong("last_crank_notify", 0L) >= cooldown) {
                notify(context, 1002, "BM2: Ungewöhnlicher Startvorgang", String.format(Locale.GERMANY, "Startspannung %.2f V", crankVoltage))
                p.edit().putLong("last_crank_notify", now).apply()
            }
            p.edit().putString("last_crank_fp", fingerprint).apply()
        }

        if (cfg.voltageReportEnabled) {
            val interval = cfg.voltageReportHours * 3_600_000L
            if (now - p.getLong("last_voltage_report", 0L) >= interval) {
                notify(context, 1003, "BM2: Spannungsbericht", "$reading · ${overviewStatusName(status, german = true)}")
                p.edit().putLong("last_voltage_report", now).apply()
            }
        }

        evaluateOverVoltage(context, voltage, cfg, p)
    }

    internal fun evaluateLive(context: Context, address: String, live: LiveData, now: Long, window: ChargingActivityWindow) {
        val cfg = NotificationSettings.load(context)
        val p = BackgroundScanReceiver.devicePreferences(context, address)
        evaluateOverVoltage(context, live.voltage, cfg, p)
        val insufficient = cfg.insufficientChargingEnabled && live.activityFlag == 1 && live.status != 4
        val due = window.observe(insufficient, now)
        val alreadySent = p.getBoolean("activity_bad_notified", false)
        val outcome = if (!insufficient) {
            if (p.getBoolean("activity_bad_notified", false)) p.edit().remove("activity_bad_notified").apply()
            when {
                !cfg.insufficientChargingEnabled -> ChargingOutcome.OFF
                live.activityFlag != 1 -> ChargingOutcome.INACTIVE
                else -> ChargingOutcome.CHARGING
            }
        } else if (!due) {
            ChargingOutcome.TIMING
        } else if (alreadySent) {
            ChargingOutcome.ALREADY_SENT
        } else if (notify(context, 1005, "BM2: Ladespannung ungenügend", String.format(Locale.GERMANY, "%.2f V · Seit mindestens 30 s keine Ladung erkannt", live.voltage))) {
            p.edit().putBoolean("activity_bad_notified", true).apply()
            ChargingOutcome.SENT
        } else {
            ChargingOutcome.BLOCKED
        }
        val previous = latestCheck.value?.takeIf { it.address.equals(address, true) }
        val elapsed = window.elapsedMillis / 1000
        val lastWindow = if (previous != null && previous.elapsedSeconds > elapsed) previous.elapsedSeconds else previous?.previousSeconds
        ChargeAlarmLog.record(context, address, "F5", "$outcome Flag=${live.activityFlag} Status=${live.status} Fenster=${minOf(elapsed, 30L) / 5 * 5}s",
            String.format(Locale.GERMANY, "%.2f V · Dauer %d s · vorher %s s", live.voltage, elapsed, lastWindow ?: "–"), now)
        latestCheck.value = ChargingCheck(address, now, live.voltage, live.activityFlag, live.status, elapsed, lastWindow, outcome)
    }

    private fun evaluateOverVoltage(context: Context, voltage: Float, cfg: NotificationConfig, p: SharedPreferences) {
        if (!cfg.overVoltageEnabled) {
            p.edit().putBoolean("over_voltage_notified", false).apply()
            return
        }
        val high = voltage > OVER_VOLTAGE_THRESHOLD
        val notified = p.getBoolean("over_voltage_notified", false)
        if (high && !notified) {
            notify(context, 1004, "BM2: Spannung zu hoch", String.format(Locale.GERMANY, "%.2f V · über 15,00 V", voltage))
        }
        p.edit().putBoolean("over_voltage_notified", high).apply()
    }

    private fun notify(context: Context, id: Int, title: String, text: String): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        val nm = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Battery Monitor Meldungen", NotificationManager.IMPORTANCE_DEFAULT))
        }
        if (!nm.areNotificationsEnabled() || nm.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return false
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
        return true
    }
}

internal fun voltageAlarmLevel(status: Int, soc: Int, warningSoc: Int, criticalSoc: Int): Int = when {
    status == 3 || soc <= criticalSoc -> 2
    status == 2 || soc <= warningSoc -> 1
    else -> 0
}

internal class ChargingActivityWindow {
    private var since: Long? = null
    private var last: Long? = null

    val elapsedMillis: Long get() = (last ?: 0L) - (since ?: 0L)

    fun observe(insufficient: Boolean, now: Long): Boolean {
        if (!insufficient) {
            reset()
            return false
        }
        val previous = last
        if (previous == null || now - previous !in 0L..30_000L) since = now
        last = now
        return now - requireNotNull(since) >= 30_000L
    }

    fun reset() {
        since = null
        last = null
    }
}

internal enum class ChargingOutcome { OFF, INACTIVE, CHARGING, TIMING, SENT, ALREADY_SENT, BLOCKED }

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
