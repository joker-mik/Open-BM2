package de.batterymonitor.app

import android.database.Cursor

// Shared projection for both production SELECTs and the cursor regression test.
// Resolve columns by name, never by position: schema upgrades may append fields.
internal val HISTORY_SAMPLE_PROJECTION = """
    device_address, device_serial, generation, time_millis, voltage,
    estimated_soc, soc_curve_fingerprint, unknown_nibble, secondary_raw,
    secondary_voltage, start_voltage, start_rating, event_type, raw_value,
    first_seen_at, last_seen_at, estimated_time_millis
""".trimIndent()

internal fun readHistoryPoints(cursor: Cursor): List<StoredHistoryPoint> {
    val address = cursor.getColumnIndexOrThrow("device_address")
    val serial = cursor.getColumnIndexOrThrow("device_serial")
    val generation = cursor.getColumnIndexOrThrow("generation")
    val slotKey = cursor.getColumnIndexOrThrow("time_millis")
    val estimate = cursor.getColumnIndexOrThrow("estimated_time_millis")
    val voltage = cursor.getColumnIndexOrThrow("voltage")
    val soc = cursor.getColumnIndexOrThrow("estimated_soc")
    val fingerprint = cursor.getColumnIndexOrThrow("soc_curve_fingerprint")
    val nibble = cursor.getColumnIndexOrThrow("unknown_nibble")
    val secondaryRaw = cursor.getColumnIndexOrThrow("secondary_raw")
    val secondaryVoltage = cursor.getColumnIndexOrThrow("secondary_voltage")
    val startVoltage = cursor.getColumnIndexOrThrow("start_voltage")
    val startRating = cursor.getColumnIndexOrThrow("start_rating")
    val event = cursor.getColumnIndexOrThrow("event_type")
    val raw = cursor.getColumnIndexOrThrow("raw_value")
    val firstSeen = cursor.getColumnIndexOrThrow("first_seen_at")
    val lastSeen = cursor.getColumnIndexOrThrow("last_seen_at")

    return buildList {
        while (cursor.moveToNext()) {
            add(
                StoredHistoryPoint(
                    deviceAddress = cursor.getString(address),
                    deviceSerial = if (cursor.isNull(serial)) null else cursor.getString(serial),
                    generation = cursor.getInt(generation),
                    timeMillis = if (cursor.isNull(estimate)) cursor.getLong(slotKey) else cursor.getLong(estimate),
                    slotKeyMillis = cursor.getLong(slotKey),
                    voltage = cursor.getFloat(voltage),
                    estimatedSoc = if (cursor.isNull(soc)) null else cursor.getFloat(soc),
                    socCurveFingerprint = if (cursor.isNull(fingerprint)) null else cursor.getString(fingerprint),
                    unknownNibble = cursor.getInt(nibble),
                    secondaryRaw = cursor.getInt(secondaryRaw),
                    secondaryVoltage = cursor.getFloat(secondaryVoltage),
                    startVoltage = if (cursor.isNull(startVoltage)) null else cursor.getFloat(startVoltage).takeIf { it > 0f },
                    startRating = if (cursor.isNull(startRating)) null else cursor.getInt(startRating),
                    eventType = cursor.getInt(event),
                    rawValue = cursor.getLong(raw),
                    firstSeenAtMillis = cursor.getLong(firstSeen),
                    lastSeenAtMillis = cursor.getLong(lastSeen),
                ),
            )
        }
    }
}
