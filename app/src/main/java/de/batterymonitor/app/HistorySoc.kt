package de.batterymonitor.app

import java.security.MessageDigest
import kotlin.math.roundToInt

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
