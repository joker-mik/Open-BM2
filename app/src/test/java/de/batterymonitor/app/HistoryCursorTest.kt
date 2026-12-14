package de.batterymonitor.app

import android.database.Cursor
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

class HistoryCursorTest {
    private val columns = HISTORY_SAMPLE_PROJECTION.split(",").map { it.trim() }
    // A real cursor's primitive/name access contract without an Android device.
    // Fail on unsupported calls so the production decoder cannot bypass it.
    private fun cursor(columns: List<String>, rows: List<Map<String, Any?>>): Cursor {
        var row = -1
        return Proxy.newProxyInstance(Cursor::class.java.classLoader, arrayOf(Cursor::class.java)) { _, method, args ->
            when (method.name) {
                "moveToNext" -> { row++; row < rows.size }
                "getColumnIndexOrThrow" -> columns.indexOf(args!![0] as String).also { require(it >= 0) }
                "isNull", "getString", "getInt", "getLong", "getFloat" -> {
                    val value = rows[row].getValue(columns[args!![0] as Int])
                    when (method.name) {
                        "isNull" -> value == null
                        "getString" -> value as String?
                        "getInt" -> (value as Number).toInt()
                        "getLong" -> (value as Number).toLong()
                        else -> (value as Number).toFloat()
                    }
                }
                else -> error("Unexpected cursor method: ${method.name}")
            }
        } as Cursor
    }

    private val syncedAt = 1_800_000_000_000L
    private fun row(key: Long, estimate: Long?, event: Int) = mapOf<String, Any?>(
        "device_address" to "test", "device_serial" to null, "generation" to 1,
        "time_millis" to key, "estimated_time_millis" to estimate, "voltage" to 12.5f,
        "estimated_soc" to 65f, "soc_curve_fingerprint" to "curve", "unknown_nibble" to 1,
        "secondary_raw" to 0x111, "secondary_voltage" to 2.73f,
        "start_voltage" to null, "start_rating" to null, "event_type" to event,
        "raw_value" to (0x4E211110L + event),
        "first_seen_at" to (syncedAt - 60_000L), "last_seen_at" to syncedAt,
    )

    @Test fun sharedLastSeenDoesNotCollapseTripTimes() {
        val key = syncedAt - 2_000_000L
        val start = syncedAt - 1_800_000L
        val duration = 28 * 60_000L
        val rows = listOf(row(key, start, 2), row(key + duration, start + duration, 3))
        // Same latest sync, distinct event times. Test both the exact SELECT
        // order and a reordered projection, including the appended estimate.
        for (projection in listOf(columns, columns.reversed())) {
            val points = readHistoryPoints(cursor(projection, rows))
            assertEquals(listOf(start, start + duration), points.map { it.timeMillis })
            assertEquals(listOf(key, key + duration), points.map { it.slotKeyMillis })
            assertEquals(listOf(syncedAt, syncedAt), points.map { it.lastSeenAtMillis })
            assertEquals(listOf(syncedAt - 60_000L, syncedAt - 60_000L), points.map { it.firstSeenAtMillis })
            assertEquals(listOf(2, 3), points.map { it.eventType })
            assertEquals(duration, points[1].timeMillis - points[0].timeMillis)
            assertFalse(historyEstimatesNeedRepair(points))
        }
    }

    @Test fun missingEstimateUsesOriginalSlotKeyNotLastSeen() {
        val key = syncedAt - 1_000_000L
        val point = readHistoryPoints(cursor(columns, listOf(row(key, null, 2)))).single()
        assertEquals(key, point.timeMillis)
        assertEquals(key, point.slotKeyMillis)
        assertEquals(syncedAt, point.lastSeenAtMillis)
    }

    @Test fun collapsedPersistedEstimatesCanBeRecoveredWithoutChangingSlotKeys() {
        val key = syncedAt - 1_000_000L
        val rows = listOf(row(key, syncedAt - 120_000L, 2),
            row(key + 120_000L, syncedAt - 120_000L, 3))
        val points = readHistoryPoints(cursor(columns, rows))
        assertTrue(historyEstimatesNeedRepair(points))
        val repaired = legacyHistoryEstimates(points.asReversed(), java.time.ZoneId.of("UTC"))
        assertEquals(points.map { it.slotKeyMillis }.toSet(), repaired.keys)
        assertEquals(120_000L, repaired.getValue(key + 120_000L) - repaired.getValue(key))
        assertTrue(points.all { repaired.getValue(it.slotKeyMillis) <= it.firstSeenAtMillis })
        val fixed = points.map { it.copy(timeMillis = repaired.getValue(it.slotKeyMillis)) }
        assertFalse(historyEstimatesNeedRepair(fixed))
    }
}
