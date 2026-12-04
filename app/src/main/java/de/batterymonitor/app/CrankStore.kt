package de.batterymonitor.app

import android.content.Context
import de.batterymonitor.app.background.BackgroundScanReceiver
import de.batterymonitor.app.protocol.CrankTestInfo
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Shared storage for E6 results from foreground and background readers. */
internal object CrankStore {
    private const val PREFS = "batterymonitor_crank_history"
    private const val ITEMS = "items_json"

    @Synchronized
    fun load(context: Context): List<StoredCrankTest> = runCatching {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(ITEMS, null)
            ?: return@runCatching emptyList()
        val array = JSONArray(raw)
        buildList {
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                val values = o.optJSONArray("curve") ?: JSONArray()
                val curve = buildList { for (j in 0 until values.length()) add(values.optDouble(j).toFloat()) }
                add(StoredCrankTest(
                    fetchedAtMillis = o.optLong("fetchedAtMillis"),
                    deviceAddress = o.optString("deviceAddress").takeIf { it.isNotBlank() },
                    block = o.optInt("block"),
                    crankVoltage = o.optDouble("crankVoltage").toFloat(),
                    status = o.optInt("status"),
                    curve = curve,
                    curveMinimum = if (o.isNull("curveMinimum")) null else o.optDouble("curveMinimum").toFloat(),
                    rawHex = o.optString("rawHex"),
                ))
            }
        }
    }.getOrDefault(emptyList())

    @Synchronized
    fun save(context: Context, address: String, info: CrankTestInfo): List<StoredCrankTest> {
        val previous = load(context)
        if (previous.any { it.deviceAddress.equals(address, true) && it.rawHex == info.rawHex }) return previous
        val item = StoredCrankTest(
            fetchedAtMillis = System.currentTimeMillis(),
            deviceAddress = address,
            block = info.block,
            crankVoltage = info.crankVoltage,
            status = info.status,
            curve = info.curve,
            curveMinimum = info.curveMinimum,
            rawHex = info.rawHex,
        )
        val updated = (listOf(item) + previous)
            .groupBy { it.deviceAddress?.uppercase(Locale.ROOT) }
            .values.flatMap { it.take(5) }
            .sortedByDescending { it.fetchedAtMillis }
        val array = JSONArray()
        updated.forEach { value ->
            val curve = JSONArray().apply { value.curve.forEach { put(it.toDouble()) } }
            array.put(JSONObject()
                .put("fetchedAtMillis", value.fetchedAtMillis)
                .put("deviceAddress", value.deviceAddress.orEmpty())
                .put("block", value.block)
                .put("crankVoltage", value.crankVoltage.toDouble())
                .put("status", value.status)
                .put("curve", curve)
                .put("curveMinimum", value.curveMinimum?.toDouble() ?: JSONObject.NULL)
                .put("rawHex", value.rawHex))
        }
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(ITEMS, array.toString()).commit()) {
            "Crank history could not be persisted"
        }
        val shared = context.getSharedPreferences(BackgroundScanReceiver.PREFS, Context.MODE_PRIVATE)
        val time = System.currentTimeMillis()
        shared.edit().putLong(BackgroundScanReceiver.KEY_CRANK_HISTORY_REVISION,
            maxOf(time, shared.getLong(BackgroundScanReceiver.KEY_CRANK_HISTORY_REVISION, 0L) + 1)).apply()
        return updated
    }

    @Synchronized
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
