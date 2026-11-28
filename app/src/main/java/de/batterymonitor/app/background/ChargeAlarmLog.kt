package de.batterymonitor.app.background

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Bounded, device-local diagnostic history. Repeated scan packets do not fill the log. */
internal object ChargeAlarmLog {
    private const val KEY = "charge_alarm_trace"
    private val lastReason = mutableMapOf<Pair<String, String>, Pair<String, Long>>()

    @Synchronized
    fun record(context: Context, address: String, source: String, reason: String, details: String = "", now: Long = System.currentTimeMillis()) {
        val key = address to source
        val previous = lastReason[key]
        if (source != "GATT" && previous?.first == reason && now - previous.second in 0L until 30_000L) return
        lastReason[key] = reason to now
        val prefs = BackgroundScanReceiver.devicePreferences(context, address)
        val time = SimpleDateFormat("dd.MM. HH:mm:ss.SSS", Locale.GERMANY).format(Date(now))
        val line = "$time  $source  $reason $details".trimEnd()
        val old = prefs.getString(KEY, "").orEmpty().lineSequence().filter { it.isNotBlank() }.toList()
        prefs.edit().putString(KEY, (old.takeLast(199) + line).joinToString("\n")).apply()
    }

    fun read(context: Context, address: String): String =
        BackgroundScanReceiver.devicePreferences(context, address).getString(KEY, "").orEmpty()
}
