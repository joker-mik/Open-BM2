package de.batterymonitor.app

import java.security.MessageDigest
import kotlin.math.roundToInt

// Replayed literal table writes from V8-A, SHA-256
// 49cabebc6b485a507dac56e0f848fbbcd4d6815092f4a82b046a0e4120626ee2.
// Lead-acid: FILE 0x5CAC; AGM: FILE 0x5C1D. E9 reads the separate
// custom table, not either active built-in curve. V9 table equality
// remains unverified; these are voltage-based history estimates.
internal val HistoryLeadAcidSocCurve = listOf(
    12.60f, 12.54f, 12.48f, 12.42f, 12.36f, 12.30f,
    12.24f, 12.18f, 12.12f, 12.06f, 12.00f,
)

internal val HistoryAgmSocCurve = listOf(
    12.96f, 12.86f, 12.73f, 12.59f, 12.45f, 12.31f,
    12.16f, 12.00f, 11.84f, 11.65f, 11.39f,
)

/** Select the estimate curve from the confirmed E8 type, not E9 alone.
 * Type 3 uses its saved custom curve; the internal filtered SOC cannot
 * be reproduced from history voltage alone.
 */
internal fun historySocCurveForBatteryType(
    batteryType: Int?,
    customCurve: List<Float>?,
): List<Float>? = when (batteryType) {
    1 -> HistoryLeadAcidSocCurve
    2 -> HistoryAgmSocCurve
    3 -> validatedHistorySocCurve(customCurve)
    else -> null
}

internal fun validatedHistorySocCurve(curve: List<Float>?): List<Float>? {
    if (curve == null || curve.size != 11 || curve.any { !it.isFinite() || it !in 8f..16f }) return null
    if (curve.zipWithNext().any { (high, low) -> high < low }) return null
    return curve
}

internal fun estimateHistorySoc(voltage: Float, curve: List<Float>?): Float? {
    val valid = validatedHistorySocCurve(curve) ?: return null
    if (!voltage.isFinite()) return null
    if (voltage >= valid.first()) return 100f
    if (voltage <= valid.last()) return 0f
    for (index in 0 until valid.lastIndex) {
        val highVoltage = valid[index]
        val lowVoltage = valid[index + 1]
        if (voltage <= highVoltage && voltage >= lowVoltage) {
            val highSoc = 100f - index * 10f
            val lowSoc = highSoc - 10f
            if (highVoltage <= lowVoltage) return lowSoc
            val fraction = (voltage - lowVoltage) / (highVoltage - lowVoltage)
            return lowSoc + fraction * 10f
        }
    }
    return null
}

internal fun historySocCurveFingerprint(curve: List<Float>): String {
    val valid = requireNotNull(validatedHistorySocCurve(curve)) { "invalid SOC curve" }
    val canonical = valid.joinToString(",") { (it * 100f).roundToInt().toString() }
    val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
