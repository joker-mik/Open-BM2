package de.batterymonitor.app

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

data class KnownDevice(
    val address: String,
    val bluetoothName: String,
    val displayName: String?,
    val lastConnectedMillis: Long,
) {
    val title: String
        get() = displayName?.takeIf { it.isNotBlank() } ?: bluetoothName.ifBlank { "BM2" }
}

internal class KnownDeviceStore(private val prefs: SharedPreferences) {
    fun load(): List<KnownDevice> = runCatching {
        val raw = prefs.getString(KEY, null) ?: return@runCatching emptyList()
        val array = JSONArray(raw)
        buildList {
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                val address = o.optString("address").trim()
                if (address.isBlank()) continue
                add(
                    KnownDevice(
                        address = address,
                        bluetoothName = o.optString("bluetoothName", "BM2"),
                        displayName = if (o.isNull("displayName")) null else o.optString("displayName").takeIf { it.isNotBlank() },
                        lastConnectedMillis = o.optLong("lastConnectedMillis", 0L),
                    ),
                )
            }
        }.sortedByDescending { it.lastConnectedMillis }
    }.getOrDefault(emptyList())

    /** Remember a selection without inventing a successful connection time. */
    fun upsertSelected(address: String, bluetoothName: String, displayName: String?): List<KnownDevice> {
        val previous = load()
        val existing = previous.firstOrNull { it.address.equals(address, ignoreCase = true) }
        return save(
            listOf(
                KnownDevice(
                    address = address,
                    bluetoothName = bluetoothName.ifBlank { "BM2" },
                    displayName = displayName?.takeIf { it.isNotBlank() } ?: existing?.displayName,
                    lastConnectedMillis = existing?.lastConnectedMillis ?: 0L,
                ),
            ) + previous.filterNot { it.address.equals(address, ignoreCase = true) },
        )
    }

    fun upsertConnected(address: String, bluetoothName: String, displayName: String?, now: Long): List<KnownDevice> {
        val updated = listOf(
            KnownDevice(
                address = address,
                bluetoothName = bluetoothName.ifBlank { "BM2" },
                displayName = displayName?.takeIf { it.isNotBlank() },
                lastConnectedMillis = now,
            ),
        ) + load().filterNot { it.address.equals(address, ignoreCase = true) }
        return save(updated)
    }

    fun updateDisplayName(address: String, displayName: String): List<KnownDevice> {
        val clean = displayName.trim().take(40)
        val updated = load().map {
            if (it.address.equals(address, ignoreCase = true)) it.copy(displayName = clean.takeIf(String::isNotEmpty)) else it
        }
        return save(updated)
    }

    fun remove(address: String): List<KnownDevice> =
        save(load().filterNot { it.address.equals(address, ignoreCase = true) })

    private fun save(devices: List<KnownDevice>): List<KnownDevice> {
        val normalized = devices
            .distinctBy { it.address.uppercase() }
            .sortedByDescending { it.lastConnectedMillis }
            .take(MAX_DEVICES)
        val array = JSONArray()
        normalized.forEach { d ->
            array.put(
                JSONObject()
                    .put("address", d.address)
                    .put("bluetoothName", d.bluetoothName)
                    .put("displayName", d.displayName ?: JSONObject.NULL)
                    .put("lastConnectedMillis", d.lastConnectedMillis),
            )
        }
        prefs.edit().putString(KEY, array.toString()).apply()
        return normalized
    }

    companion object {
        private const val KEY = "known_devices_json"
        private const val MAX_DEVICES = 20
    }
}
