package de.batterymonitor.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import de.batterymonitor.app.protocol.HistorySample
import java.util.Locale
import kotlin.math.roundToInt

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
                device_serial TEXT,
                generation INTEGER NOT NULL,
                created_at INTEGER NOT NULL,
                last_sync_at INTEGER NOT NULL,
                last_device_count INTEGER,
                reason TEXT NOT NULL,
                soc_curve_fingerprint TEXT,
                PRIMARY KEY(device_address, generation)
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE history_sample (
                device_address TEXT NOT NULL,
                device_serial TEXT,
                generation INTEGER NOT NULL,
                time_millis INTEGER NOT NULL,
                estimated_time_millis INTEGER,
                voltage REAL NOT NULL,
                estimated_soc REAL,
                soc_curve_fingerprint TEXT,
                unknown_nibble INTEGER NOT NULL,
                secondary_raw INTEGER NOT NULL,
                secondary_voltage REAL NOT NULL,
                start_voltage REAL,
                start_rating INTEGER,
                event_type INTEGER NOT NULL,
                raw_value INTEGER NOT NULL,
                first_seen_at INTEGER NOT NULL,
                last_seen_at INTEGER NOT NULL,
                PRIMARY KEY(device_address, generation, time_millis)
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE soc_curve_snapshot (
                device_serial TEXT NOT NULL,
                fingerprint TEXT NOT NULL,
                read_at INTEGER NOT NULL,
                values_csv TEXT NOT NULL,
                PRIMARY KEY(device_serial, fingerprint)
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX history_sample_device_time ON history_sample(device_address, time_millis)",
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE history_generation ADD COLUMN device_serial TEXT")
            db.execSQL("ALTER TABLE history_generation ADD COLUMN soc_curve_fingerprint TEXT")
            db.execSQL("ALTER TABLE history_sample ADD COLUMN device_serial TEXT")
            db.execSQL("ALTER TABLE history_sample ADD COLUMN estimated_soc REAL")
            db.execSQL("ALTER TABLE history_sample ADD COLUMN soc_curve_fingerprint TEXT")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS soc_curve_snapshot (
                    device_serial TEXT NOT NULL,
                    fingerprint TEXT NOT NULL,
                    read_at INTEGER NOT NULL,
                    values_csv TEXT NOT NULL,
                    PRIMARY KEY(device_serial, fingerprint)
                )
                """.trimIndent(),
            )
            db.execSQL(
                "UPDATE history_generation SET device_serial=REPLACE(REPLACE(device_address, ':', ''), '-', '') WHERE device_serial IS NULL",
            )
            db.execSQL(
                "UPDATE history_sample SET device_serial=REPLACE(REPLACE(device_address, ':', ''), '-', '') WHERE device_serial IS NULL",
            )
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE history_sample ADD COLUMN start_voltage REAL")
            db.execSQL("ALTER TABLE history_sample ADD COLUMN start_rating INTEGER")
            db.execSQL(
                "UPDATE history_sample SET start_voltage=secondary_voltage WHERE event_type=2 AND start_voltage IS NULL",
            )
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE history_sample ADD COLUMN estimated_time_millis INTEGER")
            // SQLiteOpenHelper wraps onUpgrade in a transaction. Preserve
            // primary keys, raw values, SOC and both observation timestamps.
            val generations = db.rawQuery(
                "SELECT DISTINCT device_address, generation FROM history_sample", null,
            ).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(0) to cursor.getInt(1)) }
            }
            for ((address, generation) in generations) {
                val rows = loadGenerationNewest(db, address, generation, includeFramingWords = true)
                applyTimeCorrections(db, address, generation, legacyHistoryEstimates(rows))
            }
        }
    }

    @Synchronized
    fun hasPoints(deviceAddress: String): Boolean {
        val address = normalize(deviceAddress)
        readableDatabase.rawQuery(
            "SELECT 1 FROM history_sample WHERE device_address=? LIMIT 1",
            arrayOf(address),
        ).use { return it.moveToFirst() }
    }

    @Synchronized
    fun loadPoints(deviceAddress: String): List<StoredHistoryPoint> =
        loadPointsFromDb(readableDatabase, normalize(deviceAddress))

    @Synchronized
    fun latestStartNeedsRating(deviceAddress: String): Boolean {
        val address = normalize(deviceAddress)
        readableDatabase.rawQuery(
            """
            SELECT start_rating
            FROM history_sample
            WHERE device_address=? AND event_type=2
                AND generation=(SELECT MAX(generation) FROM history_generation WHERE device_address=?)
            ORDER BY time_millis DESC
            LIMIT 1
            """.trimIndent(),
            arrayOf(address, address),
        ).use { cursor ->
            return cursor.moveToFirst() && cursor.isNull(0)
        }
    }

    @Synchronized
    fun attachLatestStartRating(
        deviceAddress: String,
        crankVoltage: Float,
        rating: Int,
    ): List<StoredHistoryPoint>? {
        if (!crankVoltage.isFinite() || crankVoltage <= 0f || rating !in 0..15) return null
        val address = normalize(deviceAddress)
        val crankRaw = (crankVoltage * 100f).roundToInt()
        val db = writableDatabase
        val target = db.rawQuery(
            """
            SELECT generation, time_millis, secondary_raw
            FROM history_sample
            WHERE device_address=? AND event_type=2
                AND generation=(SELECT MAX(generation) FROM history_generation WHERE device_address=?)
            ORDER BY time_millis DESC
            LIMIT 1
            """.trimIndent(),
            arrayOf(address, address),
        ).use { cursor ->
            if (!cursor.moveToFirst()) null
            else Triple(cursor.getInt(0), cursor.getLong(1), cursor.getInt(2))
        } ?: return null

        if (target.third != crankRaw) return null
        val values = ContentValues().apply {
            put("start_voltage", crankVoltage)
            put("start_rating", rating)
        }
        val updated = db.update(
            "history_sample",
            values,
            "device_address=? AND generation=? AND time_millis=?",
            arrayOf(address, target.first.toString(), target.second.toString()),
        )
        return if (updated == 1) loadPointsFromDb(db, address) else null
    }

    @Synchronized
    fun merge(
        deviceAddress: String,
        samplesNewestFirst: List<HistorySample>,
        deviceCount: Int?,
        syncAtMillis: Long,
        socCurve: List<Float>? = null,
        socCurveReadAtMillis: Long? = null,
        estimatedAnchorMillis: Long = historyOemAnchorMillis(syncAtMillis),
    ): HistoryStoreMergeResult {
        val address = normalize(deviceAddress)
        val serial = deviceSerialNumber(address)
        val validCurve = validatedHistorySocCurve(socCurve)
        val curveFingerprint = validCurve?.let(::historySocCurveFingerprint)
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (serial != null && validCurve != null && curveFingerprint != null) {
                persistCurveSnapshot(
                    db = db,
                    serial = serial,
                    fingerprint = curveFingerprint,
                    readAtMillis = socCurveReadAtMillis ?: syncAtMillis,
                    curve = validCurve,
                )
            }

            val meta = latestGeneration(db, address)
            val existing = meta?.let { loadGenerationNewest(db, address, it.generation) }.orEmpty()
            val plan = planHistoryMerge(
                samplesNewestFirst = samplesNewestFirst,
                existingNewestFirst = existing,
                latestGeneration = meta,
                deviceCount = deviceCount,
                syncAtMillis = syncAtMillis,
                estimatedAnchorMillis = estimatedAnchorMillis,
            )

            if (plan.newGeneration) {
                val values = ContentValues().apply {
                    put("device_address", address)
                    serial?.let { put("device_serial", it) }
                    put("generation", plan.generation)
                    put("created_at", syncAtMillis)
                    put("last_sync_at", syncAtMillis)
                    if (deviceCount == null) putNull("last_device_count") else put("last_device_count", deviceCount)
                    put("reason", plan.reason)
                    curveFingerprint?.let { put("soc_curve_fingerprint", it) }
                }
                db.insertOrThrow("history_generation", null, values)
            } else {
                val values = ContentValues().apply {
                    serial?.let { put("device_serial", it) }
                    put("last_sync_at", syncAtMillis)
                    if (deviceCount == null) putNull("last_device_count") else put("last_device_count", deviceCount)
                    put("reason", plan.reason)
                    curveFingerprint?.let { put("soc_curve_fingerprint", it) }
                }
                db.update(
                    "history_generation",
                    values,
                    "device_address=? AND generation=?",
                    arrayOf(address, plan.generation.toString()),
                )
            }

            applyTimeCorrections(db, address, plan.generation, plan.timeCorrections)
            plan.samplesToInsert.forEach { (sample, timeMillis) ->
                insertSample(
                    db = db,
                    address = address,
                    serial = serial,
                    generation = plan.generation,
                    sample = sample,
                    timeMillis = timeMillis,
                    estimatedTimeMillis = plan.estimatedAnchorMillis - sample.slotIndex * HISTORY_SLOT_MILLIS,
                    seenAtMillis = syncAtMillis,
                    socCurve = validCurve,
                    curveFingerprint = curveFingerprint,
                )
            }

            if (!plan.newGeneration && plan.overlap != null) {
                repeat(plan.overlap.length) { offset ->
                    val existingPoint = existing[offset]
                    val incoming = samplesNewestFirst[plan.overlap.newIndex + offset]
                    val values = ContentValues().apply {
                        put("last_seen_at", syncAtMillis)
                        serial?.let { put("device_serial", it) }
                        if (existingPoint.estimatedSoc == null && validCurve != null && curveFingerprint != null) {
                            estimateHistorySoc(incoming.voltage, validCurve)?.let { put("estimated_soc", it) }
                            put("soc_curve_fingerprint", curveFingerprint)
                        }
                    }
                    db.update(
                        "history_sample",
                        values,
                        "device_address=? AND generation=? AND time_millis=?",
                        arrayOf(address, plan.generation.toString(), existingPoint.slotKeyMillis.toString()),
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
        includeFramingWords: Boolean = false,
    ): List<StoredHistoryPoint> =
        db.rawQuery(
            """
            SELECT device_address, device_serial, generation, time_millis, voltage,
                   estimated_soc, soc_curve_fingerprint, unknown_nibble, secondary_raw,
                   secondary_voltage, start_voltage, start_rating, event_type, raw_value,
                   first_seen_at, last_seen_at, estimated_time_millis
            FROM history_sample
            WHERE device_address=? AND generation=?
            ORDER BY time_millis DESC
            """.trimIndent(),
            arrayOf(address, generation.toString()),
        ).use(::readPoints).filter { includeFramingWords || !isHistoryFramingWord(it.rawValue) }

    private fun loadPointsFromDb(db: SQLiteDatabase, address: String): List<StoredHistoryPoint> =
        db.rawQuery(
            """
            SELECT device_address, device_serial, generation, time_millis, voltage,
                   estimated_soc, soc_curve_fingerprint, unknown_nibble, secondary_raw,
                   secondary_voltage, start_voltage, start_rating, event_type, raw_value,
                   first_seen_at, last_seen_at, estimated_time_millis
            FROM history_sample
            WHERE device_address=?
            ORDER BY COALESCE(estimated_time_millis, time_millis) ASC, generation ASC
            """.trimIndent(),
            arrayOf(address),
        ).use(::readPoints).let(::visibleStoredHistory)

    private fun readPoints(cursor: Cursor): List<StoredHistoryPoint> = buildList {
        while (cursor.moveToNext()) {
            add(
                StoredHistoryPoint(
                    deviceAddress = cursor.getString(0),
                    deviceSerial = if (cursor.isNull(1)) null else cursor.getString(1),
                    generation = cursor.getInt(2),
                    timeMillis = if (cursor.isNull(15)) cursor.getLong(3) else cursor.getLong(15),
                    slotKeyMillis = cursor.getLong(3),
                    voltage = cursor.getFloat(4),
                    estimatedSoc = if (cursor.isNull(5)) null else cursor.getFloat(5),
                    socCurveFingerprint = if (cursor.isNull(6)) null else cursor.getString(6),
                    unknownNibble = cursor.getInt(7),
                    secondaryRaw = cursor.getInt(8),
                    secondaryVoltage = cursor.getFloat(9),
                    startVoltage = if (cursor.isNull(10)) null else cursor.getFloat(10).takeIf { it > 0f },
                    startRating = if (cursor.isNull(11)) null else cursor.getInt(11),
                    eventType = cursor.getInt(12),
                    rawValue = cursor.getLong(13),
                    firstSeenAtMillis = cursor.getLong(14),
                    lastSeenAtMillis = cursor.getLong(15),
                ),
            )
        }
    }

    private fun applyTimeCorrections(
        db: SQLiteDatabase,
        address: String,
        generation: Int,
        corrections: Map<Long, Long>,
    ) {
        if (corrections.isEmpty()) return
        db.compileStatement(
            "UPDATE history_sample SET estimated_time_millis=? WHERE device_address=? AND generation=? AND time_millis=?",
        ).use { statement ->
            for ((key, estimate) in corrections) {
                statement.bindLong(1, estimate)
                statement.bindString(2, address)
                statement.bindLong(3, generation.toLong())
                statement.bindLong(4, key)
                statement.executeUpdateDelete()
            }
        }
    }

    private fun insertSample(
        db: SQLiteDatabase,
        address: String,
        serial: String?,
        generation: Int,
        sample: HistorySample,
        timeMillis: Long,
        estimatedTimeMillis: Long,
        seenAtMillis: Long,
        socCurve: List<Float>?,
        curveFingerprint: String?,
    ) {
        val values = ContentValues().apply {
            put("device_address", address)
            serial?.let { put("device_serial", it) }
            put("generation", generation)
            put("time_millis", timeMillis)
            put("estimated_time_millis", estimatedTimeMillis)
            put("voltage", sample.voltage)
            estimateHistorySoc(sample.voltage, socCurve)?.let { put("estimated_soc", it) }
            curveFingerprint?.let { put("soc_curve_fingerprint", it) }
            put("unknown_nibble", sample.unknownNibble)
            put("secondary_raw", sample.secondaryRaw)
            put("secondary_voltage", sample.secondaryVoltage)
            historyStartVoltage(sample.eventType, sample.secondaryRaw)?.let { put("start_voltage", it) }
            put("event_type", sample.eventType)
            put("raw_value", sample.rawValue)
            put("first_seen_at", seenAtMillis)
            put("last_seen_at", seenAtMillis)
        }
        db.insertWithOnConflict("history_sample", null, values, SQLiteDatabase.CONFLICT_IGNORE)
    }

    private fun persistCurveSnapshot(
        db: SQLiteDatabase,
        serial: String,
        fingerprint: String,
        readAtMillis: Long,
        curve: List<Float>,
    ) {
        val values = ContentValues().apply {
            put("device_serial", serial)
            put("fingerprint", fingerprint)
            put("read_at", readAtMillis)
            put("values_csv", curve.joinToString(",") { "%.2f".format(Locale.US, it) })
        }
        db.insertWithOnConflict("soc_curve_snapshot", null, values, SQLiteDatabase.CONFLICT_IGNORE)
    }

    private fun normalize(address: String): String = address.uppercase(Locale.ROOT)

    companion object {
        private const val DB_NAME = "bm2-history.db"
        private const val DB_VERSION = 4
    }
}
