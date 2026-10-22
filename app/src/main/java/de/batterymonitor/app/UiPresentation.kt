package de.batterymonitor.app

import kotlin.math.floor

/**
 * Electrical condition from the BM2 F5 live frame / advertising byte 9.
 * Not the separate E6 cranking rating or an estimate of battery health.
 */
internal fun overviewStatusName(status: Int?, german: Boolean): String = when (status) {
    1 -> if (german) "Ladezustand in Ordnung" else "Charge level OK"
    2 -> if (german) "Ladezustand niedrig" else "Charge level low"
    3 -> if (german) "Ladezustand kritisch" else "Charge level critical"
    4 -> if (german) "Laden erkannt" else "Charging detected"
    else -> if (german) "Status unbekannt" else "Status unknown"
}

/**
 * Firmware audit (V8 branch): the stored E6 *header* value below 9.60 V
 * gets a weak-start rating; the curve minimum is a different quantity.
 */
internal const val BM2_CRANK_OK_MIN_VOLTS = 9.60f

/** Graph scale only: not an independently verified upper diagnostic limit. */
internal const val CRANK_RANGE_DISPLAY_MAX_VOLTS = 12.0f

/**
 * OEM curve sampling period is approximately 10 ms per point, not proven exact
 * for every firmware. Always label chart time as approximate.
 */
internal const val CRANK_CURVE_APPROX_SAMPLE_SECONDS = 0.01f

internal fun crankCurveDurationSeconds(pointCount: Int): Float =
    (pointCount - 1).coerceAtLeast(0) * CRANK_CURVE_APPROX_SAMPLE_SECONDS

internal fun crankTimeTicksSeconds(pointCount: Int): List<Float> {
    if (pointCount < 2) return emptyList()
    val duration = crankCurveDurationSeconds(pointCount)
    val step = when {
        duration <= 2.5f -> 0.5f
        duration <= 12f -> 1f
        else -> 2f
    }
    return (0..floor(duration / step).toInt()).map { it * step }
}
