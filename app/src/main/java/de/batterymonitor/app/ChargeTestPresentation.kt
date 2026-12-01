package de.batterymonitor.app

import de.batterymonitor.app.protocol.ChargeTestInfo
import java.util.Locale

internal const val CHARGE_STAGE2_SECONDS = 8
internal const val CHARGE_PRECHECK_MAX_AGE_MILLIS = 10_000L
internal const val CHARGE_HIGH_LIMIT_V = 14.7f
internal const val CHARGE_IDLE_LOW_LIMIT_V = 13.0f
internal const val CHARGE_HIGH_RPM_LOW_LIMIT_V = 13.5f

internal enum class ChargeVoltageRating { LOW, NORMAL, HIGH }

internal data class ChargeEvaluation(
    val idle: ChargeVoltageRating,
    val highRpm: ChargeVoltageRating,
    val overall: ChargeVoltageRating,
)

internal fun chargeVoltageRating(voltage: Float, highRpm: Boolean): ChargeVoltageRating {
    val lowLimit = if (highRpm) CHARGE_HIGH_RPM_LOW_LIMIT_V else CHARGE_IDLE_LOW_LIMIT_V
    return when {
        voltage > CHARGE_HIGH_LIMIT_V -> ChargeVoltageRating.HIGH
        voltage < lowLimit -> ChargeVoltageRating.LOW
        else -> ChargeVoltageRating.NORMAL
    }
}

internal fun evaluateChargeVoltages(idleVoltage: Float, highVoltage: Float): ChargeEvaluation {
    val idle = chargeVoltageRating(idleVoltage, highRpm = false)
    val high = chargeVoltageRating(highVoltage, highRpm = true)
    val overall = when {
        idle == ChargeVoltageRating.HIGH || high == ChargeVoltageRating.HIGH -> ChargeVoltageRating.HIGH
        idle == ChargeVoltageRating.LOW || high == ChargeVoltageRating.LOW -> ChargeVoltageRating.LOW
        else -> ChargeVoltageRating.NORMAL
    }
    return ChargeEvaluation(idle, high, overall)
}

internal fun chargePrecheckNeedsWarning(
    liveStatus: Int?,
    liveReceivedAtMillis: Long?,
    nowMillis: Long,
): Boolean {
    if (liveStatus != 4 || liveReceivedAtMillis == null) return true
    return nowMillis - liveReceivedAtMillis !in 0L..CHARGE_PRECHECK_MAX_AGE_MILLIS
}

/** Always include the header, plus one row when a complete recorded test is available. */
internal fun chargeTestCsv(address: String?, measuredAtMillis: Long?, result: ChargeTestInfo?): String {
    return buildString {
        appendLine("measured_at_ms,device_address,idle_voltage_v,high_rpm_voltage_v,status,idle_rating,high_rpm_rating,overall_rating,raw_hex")
        if (address == null || measuredAtMillis == null || result == null) return@buildString
        val evaluation = evaluateChargeVoltages(result.idleVoltage, result.highVoltage)
        appendLine(
            String.format(
                Locale.US,
                "%d,%s,%.2f,%.2f,%d,%s,%s,%s,%s",
                measuredAtMillis,
                address,
                result.idleVoltage,
                result.highVoltage,
                result.status,
                evaluation.idle.name,
                evaluation.highRpm.name,
                evaluation.overall.name,
                result.rawHex,
            ),
        )
    }
}
