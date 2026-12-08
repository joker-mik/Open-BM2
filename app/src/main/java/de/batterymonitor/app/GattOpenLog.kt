package de.batterymonitor.app

import android.os.SystemClock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Passed by the operation that actually requests a new GATT transport. */
enum class GattOpenReason(val german: String, val english: String) {
    MANUAL("Manuell verbunden", "Manual connection"),
    DEVICE_IDENTIFICATION("Gerätetyp ermitteln", "Identify device type"),
    DEVICE_INFO("Geräteinformationen lesen", "Read device information"),
    BATTERY_SETTINGS("Batterieparameter lesen", "Read battery settings"),
    CHARGE_TEST("Ladetest vorbereiten", "Prepare charging test"),
    CHARGING_CHECK("Ladeprüfung: 30 s nach Ladeende", "Charging check: 30 s after charging ended"),
    CRANK_READ("Startkurvenabruf: Ladebeginn (E6)", "Cranking curve: charging started (E6)"),
    CRANK_RETRY("Startkurvenabruf: Wiederholversuch (E6)", "Cranking curve: retry (E6)"),
    HISTORY_MANUAL("History manuell synchronisieren", "Manual history sync"),
    ALL_DATA_MANUAL("Alle Daten manuell synchronisieren", "Manual full data sync"),
    HISTORY_REACHABLE("History automatisch: Gerät erreichbar / Intervall", "Automatic history: device reachable / interval"),
    HISTORY_CHARGING_STARTED("History automatisch: Ladebeginn", "Automatic history: charging started"),
    HISTORY_CHARGING_ENDED("History automatisch: Ladeende", "Automatic history: charging ended"),
    HISTORY_BUFFER_SAFETY("History automatisch: 80-%-Speicherschutz", "Automatic history: 80% buffer protection"),
    HISTORY_AUTOMATIC("History automatisch", "Automatic history");

    fun label(german: Boolean) = if (german) this.german else english
}

data class GattOpenCause(
    val reason: GattOpenReason,
    val background: Boolean = false,
    val alsoChargingCheck: Boolean = false,
    val alsoCrankRead: Boolean = false,
) {
    fun label(german: Boolean): String = buildString {
        append(reason.label(german))
        if (alsoCrankRead) append(if (german) " + Startkurve (E6)" else " + cranking curve (E6)")
        if (alsoChargingCheck) append(if (german) " + Ladeprüfung" else " + charging check")
        if (background) append(if (german) " (Hintergrund)" else " (background)")
    }
}

internal fun HistorySyncReason.toGattOpenReason(): GattOpenReason = when (this) {
    HistorySyncReason.REACHABLE -> GattOpenReason.HISTORY_REACHABLE
    HistorySyncReason.CHARGING_STARTED -> GattOpenReason.HISTORY_CHARGING_STARTED
    HistorySyncReason.CHARGING_ENDED -> GattOpenReason.HISTORY_CHARGING_ENDED
    HistorySyncReason.BUFFER_SAFETY -> GattOpenReason.HISTORY_BUFFER_SAFETY
}

internal data class GattOpenEvent(
    val wallMillis: Long,
    val elapsedMillis: Long,
    val cause: GattOpenCause,
) {
    fun line(german: Boolean): String {
        val timestamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(Date(wallMillis))
        return "$timestamp  ${cause.label(german)}"
    }
}

/** Time-bounded and size-bounded, using a monotonic clock for expiry. */
internal class GattOpenRing(private val maxEntries: Int = 256) {
    private val entries = mutableListOf<GattOpenEvent>()

    @Synchronized
    fun add(event: GattOpenEvent) {
        prune(event.elapsedMillis)
        entries.add(event)
        while (entries.size > maxEntries) entries.removeAt(0)
    }

    @Synchronized
    fun snapshot(nowElapsedMillis: Long): List<GattOpenEvent> {
        prune(nowElapsedMillis)
        return entries.sortedByDescending { it.elapsedMillis }
    }

    private fun prune(nowElapsedMillis: Long) {
        entries.removeAll { nowElapsedMillis - it.elapsedMillis >= WINDOW_MS }
    }

    companion object {
        const val WINDOW_MS = 3L * 60_000L
    }
}

/** Shared by UI and normal background BLE clients. No disk or network. */
internal object GattOpenLog {
    private val ring = GattOpenRing()

    fun record(cause: GattOpenCause, wallMillis: Long, elapsedMillis: Long) =
        ring.add(GattOpenEvent(wallMillis, elapsedMillis, cause))

    fun snapshot(): List<GattOpenEvent> = ring.snapshot(SystemClock.elapsedRealtime())
}
