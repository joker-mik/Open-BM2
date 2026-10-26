package de.batterymonitor.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import de.batterymonitor.app.protocol.HistorySample
import java.util.Locale

internal data class HistoryStoreMergeResult(
    val points: List<StoredHistoryPoint>,
    val generation: Int,
    val inserted: Int,
    val overlap: Int,
    val newGeneration: Boolean,
    val resetDetected: Boolean,
    val reason: String,
)

internal class HistoryStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE history_generation (
                device_address TEXT NOT NULL,
                generation INTEGER NOT NULL,
                created_at INTEGER NOT NULL,
                last_sync_at INTEGER NOT NULL,
                last_device_count INTEGER,
                reason TEXT NOT NULL,
                PRIMARY KEY(device_address, generation)
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE history_sample (
                device_address TEXT NOT NULL,
                generation INTEGER NOT NULL,
                time_millis INTEGER NOT NULL,
                voltage REAL NOT NULL,
                unknown_nibble INTEGER NOT NULL,
                secondary_raw INTEGER NOT NULL,
                secondary_voltage REAL NOT NULL,
                event_type INTEGER NOT NULL,
                raw_value INTEGER NOT NULL,
                first_seen_at INTEGER NOT NULL,
                last_seen_at INTEGER NOT NULL,
                PRIMARY KEY(device_address, generation, time_millis)
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX history_sample_device_time ON history_sample(device_address, time_millis)",
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    @Synchronized
    fun hasPoints(deviceAddress: String): Boolean {
        val address = normalize(deviceAddress)
        readableDatabase.rawQuery(
            "SELECT 1 FROM history_sample WHERE device_address=? LIMIT 1",
            arrayOf(address),
        ).use { return it.moveToFirst() }
    }

    @Synchronized
    fun loadPoints(deviceAddress: String): List<StoredHistoryPoint> {
        val address = normalize(deviceAddress)
        return readableDatabase.rawQuery(
            """
            SELECT device_address, generation, time_millis, voltage, unknown_nibble,
                   secondary_raw, secondary_voltage, event_type, raw_value,
                   first_seen_at, last_seen_at
            FROM history_sample
            WHERE device_address=?
            ORDER BY time_millis ASC, generation ASC
            """.trimIndent(),
            arrayOf(address),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        StoredHistoryPoint(
                            deviceAddress = cursor.getString(0),
                            generation = cursor.getInt(1),
                            timeMillis = cursor.getLong(2),
                            voltage = cursor.getFloat(3),
                            unknownNibble = cursor.getInt(4),
                            secondaryRaw = cursor.getInt(5),
                            secondaryVoltage = cursor.getFloat(6),
                            eventType = cursor.getInt(7),
                            rawValue = cursor.getLong(8),
                            firstSeenAtMillis = cursor.getLong(9),
                            lastSeenAtMillis = cursor.getLong(10),
                        ),
                    )
                }
            }
        }
    }

    @Synchronized
    fun merge(
        deviceAddress: String,
        samplesNewestFirst: List<HistorySample>,
        deviceCount: Int,
        syncAtMillis: Long,
    ): HistoryStoreMergeResult {
        val address = normalize(deviceAddress)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val meta = latestGeneration(db, address)
            val existing = meta?.let { loadGenerationNewest(db, address, it.generation) }.orEmpty()
            val plan = planHistoryMerge(
                samplesNewestFirst = samplesNewestFirst,
                existingNewestFirst = existing,
                latestGeneration = meta,
                deviceCount = deviceCount,
                syncAtMillis = syncAtMillis,
            )

            if (plan.newGeneration) {
                val values = ContentValues().apply {
                    put("device_address", address)
                    put("generation", plan.generation)
                    put("created_at", syncAtMillis)
                    put("last_sync_at", syncAtMillis)
                    put("last_device_count", deviceCount)
                    put("reason", plan.reason)
                }
                db.insertOrThrow("history_generation", null, values)
            } else {
                val values = ContentValues().apply {
                    put("last_sync_at", syncAtMillis)
                    put("last_device_count", deviceCount)
                    put("reason", plan.reason)
                }
                db.update(
                    "history_generation",
                    values,
                    "device_address=? AND generation=?",
                    arrayOf(address, plan.generation.toString()),
                )
            }

            plan.samplesToInsert.forEach { (sample, timeMillis) ->
                insertSample(db, address, plan.generation, sample, timeMillis, syncAtMillis)
            }

            if (!plan.newGeneration && plan.overlap != null) {
                val overlapTimes = existing.take(plan.overlap.length).map { it.timeMillis }
                overlapTimes.forEach { timeMillis ->
                    val values = ContentValues().apply { put("last_seen_at", syncAtMillis) }
                    db.update(
                        "history_sample",
                        values,
                        "device_address=? AND generation=? AND time_millis=?",
                        arrayOf(address, plan.generation.toString(), timeMillis.toString()),
                    )
                }
            }

            db.setTransactionSuccessful()
            val points = loadPointsFromDb(db, address)
            return HistoryStoreMergeResult(
                points = points,
                generation = plan.generation,
                inserted = plan.samplesToInsert.size,
                overlap = plan.overlap?.length ?: 0,
                newGeneration = plan.newGeneration,
                resetDetected = plan.resetDetected,
                reason = plan.reason,
            )
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun latestGenerationMeta(deviceAddress: String): HistoryGenerationMeta? =
        latestGeneration(readableDatabase, normalize(deviceAddress))

    private fun latestGeneration(db: SQLiteDatabase, address: String): HistoryGenerationMeta? =
        db.rawQuery(
            """
            SELECT generation, last_device_count, last_sync_at
            FROM history_generation
            WHERE device_address=?
            ORDER BY generation DESC
            LIMIT 1
            """.trimIndent(),
            arrayOf(address),
        ).use { cursor ->
            if (!cursor.moveToFirst()) null else HistoryGenerationMeta(
                generation = cursor.getInt(0),
                lastDeviceCount = if (cursor.isNull(1)) null else cursor.getInt(1),
                lastSyncAtMillis = cursor.getLong(2),
            )
        }

    private fun loadGenerationNewest(
        db: SQLiteDatabase,
        address: String,
        generation: Int,
    ): List<StoredHistoryPoint> =
        db.rawQuery(
            """
            SELECT device_address, generation, time_millis, voltage, unknown_nibble,
                   secondary_raw, secondary_voltage, event_type, raw_value,
                   first_seen_at, last_seen_at
            FROM history_sample
            WHERE device_address=? AND generation=?
            ORDER BY time_millis DESC
            """.trimIndent(),
            arrayOf(address, generation.toString()),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        StoredHistoryPoint(
                            deviceAddress = cursor.getString(0),
                            generation = cursor.getInt(1),
                            timeMillis = cursor.getLong(2),
                            voltage = cursor.getFloat(3),
                            unknownNibble = cursor.getInt(4),
                            secondaryRaw = cursor.getInt(5),
                            secondaryVoltage = cursor.getFloat(6),
                            eventType = cursor.getInt(7),
                            rawValue = cursor.getLong(8),
                            firstSeenAtMillis = cursor.getLong(9),
                            lastSeenAtMillis = cursor.getLong(10),
                        ),
                    )
                }
            }
        }

    private fun loadPointsFromDb(db: SQLiteDatabase, address: String): List<StoredHistoryPoint> =
        db.rawQuery(
            """
            SELECT device_address, generation, time_millis, voltage, unknown_nibble,
                   secondary_raw, secondary_voltage, event_type, raw_value,
                   first_seen_at, last_seen_at
            FROM history_sample
            WHERE device_address=?
            ORDER BY time_millis ASC, generation ASC
            """.trimIndent(),
            arrayOf(address),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        StoredHistoryPoint(
                            deviceAddress = cursor.getString(0),
                            generation = cursor.getInt(1),
                            timeMillis = cursor.getLong(2),
                            voltage = cursor.getFloat(3),
                            unknownNibble = cursor.getInt(4),
                            secondaryRaw = cursor.getInt(5),
                            secondaryVoltage = cursor.getFloat(6),
                            eventType = cursor.getInt(7),
                            rawValue = cursor.getLong(8),
                            firstSeenAtMillis = cursor.getLong(9),
                            lastSeenAtMillis = cursor.getLong(10),
                        ),
                    )
                }
            }
        }

    private fun insertSample(
        db: SQLiteDatabase,
        address: String,
        generation: Int,
        sample: HistorySample,
        timeMillis: Long,
        seenAtMillis: Long,
    ) {
        val values = ContentValues().apply {
            put("device_address", address)
            put("generation", generation)
            put("time_millis", timeMillis)
            put("voltage", sample.voltage)
            put("unknown_nibble", sample.unknownNibble)
            put("secondary_raw", sample.secondaryRaw)
            put("secondary_voltage", sample.secondaryVoltage)
            put("event_type", sample.eventType)
            put("raw_value", sample.rawValue)
            put("first_seen_at", seenAtMillis)
            put("last_seen_at", seenAtMillis)
        }
        db.insertWithOnConflict("history_sample", null, values, SQLiteDatabase.CONFLICT_IGNORE)
    }

    private fun normalize(address: String): String = address.uppercase(Locale.ROOT)

    companion object {
        private const val DB_NAME = "bm2-history.db"
        private const val DB_VERSION = 1
    }
}
