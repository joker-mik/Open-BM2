package de.openbm2.app.background

import android.content.Context

data class NotificationConfig(
    val voltageReportEnabled: Boolean,
    val voltageReportHours: Int,
    val unusualStartEnabled: Boolean,
    val unusualStartCooldownHours: Int,
    val voltageAlarmEnabled: Boolean,
    val warningSoc: Int,
    val criticalSoc: Int,
)

object NotificationSettings {
    private const val PREFS = "openbm2_notifications"
    private const val KEY_VOLTAGE_REPORT = "voltage_report_enabled"
    private const val KEY_VOLTAGE_REPORT_HOURS = "voltage_report_hours"
    private const val KEY_UNUSUAL_START = "unusual_start_enabled"
    private const val KEY_UNUSUAL_START_HOURS = "unusual_start_cooldown_hours"
    private const val KEY_VOLTAGE_ALARM = "voltage_alarm_enabled"
    private const val KEY_WARNING_SOC = "warning_soc"
    private const val KEY_CRITICAL_SOC = "critical_soc"

    fun load(context: Context): NotificationConfig {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return NotificationConfig(
            voltageReportEnabled = p.getBoolean(KEY_VOLTAGE_REPORT, false),
            voltageReportHours = p.getInt(KEY_VOLTAGE_REPORT_HOURS, 9).coerceIn(1, 24),
            unusualStartEnabled = p.getBoolean(KEY_UNUSUAL_START, true),
            unusualStartCooldownHours = p.getInt(KEY_UNUSUAL_START_HOURS, 6).coerceIn(1, 24),
            voltageAlarmEnabled = p.getBoolean(KEY_VOLTAGE_ALARM, true),
            warningSoc = p.getInt(KEY_WARNING_SOC, 60).coerceIn(1, 99),
            criticalSoc = p.getInt(KEY_CRITICAL_SOC, 30).coerceIn(1, 99),
        )
    }

    fun save(context: Context, config: NotificationConfig) {
        val warning = config.warningSoc.coerceIn(1, 99)
        val critical = config.criticalSoc.coerceIn(1, warning)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_VOLTAGE_REPORT, config.voltageReportEnabled)
            .putInt(KEY_VOLTAGE_REPORT_HOURS, config.voltageReportHours.coerceIn(1, 24))
            .putBoolean(KEY_UNUSUAL_START, config.unusualStartEnabled)
            .putInt(KEY_UNUSUAL_START_HOURS, config.unusualStartCooldownHours.coerceIn(1, 24))
            .putBoolean(KEY_VOLTAGE_ALARM, config.voltageAlarmEnabled)
            .putInt(KEY_WARNING_SOC, warning)
            .putInt(KEY_CRITICAL_SOC, critical)
            .apply()
    }
}
