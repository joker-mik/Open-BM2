package de.batterymonitor.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.batterymonitor.app.background.BackgroundAlertEvaluator
import de.batterymonitor.app.background.BackgroundBleMonitor
import de.batterymonitor.app.background.BackgroundScanReceiver
import de.batterymonitor.app.ble.BatteryMonitorBleClient
import de.batterymonitor.app.ble.ScanDevice
import de.batterymonitor.app.protocol.Bm2Protocol
import de.batterymonitor.app.protocol.CrankTestInfo
import de.batterymonitor.app.protocol.ReAdvertisement
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class StoredCrankTest(
    val fetchedAtMillis: Long,
    val deviceAddress: String?,
    val block: Int,
    val crankVoltage: Float,
    val status: Int,
    val curve: List<Float>,
    val curveMinimum: Float?,
    val rawHex: String,
)

data class TripRecord(
    val startMillis: Long,
    val endMillis: Long,
    val durationMinutes: Int,
)

class Bm2ViewModel(application: Application) : AndroidViewModel(application) {
    private val client = BatteryMonitorBleClient(application)
    private val prefs = application.getSharedPreferences(PREFS_NAME, Application.MODE_PRIVATE)
    private val crankPrefs = application.getSharedPreferences(CRANK_PREFS, Application.MODE_PRIVATE)
    private val backgroundPrefs = application.getSharedPreferences(BackgroundScanReceiver.PREFS, Context.MODE_PRIVATE)
    @Volatile private var uiVisible = false

    val state = client.state
    private var operationJob: Job? = null
    private var operationGeneration = 0
    private val _operationBusy = MutableStateFlow(false)
    val operationBusy = _operationBusy.asStateFlow()
    private val _operationMessage = MutableStateFlow("")
    val operationMessage = _operationMessage.asStateFlow()
    private val _profileRevision = MutableStateFlow(0)
    val profileRevision = _profileRevision.asStateFlow()
    private val _batteryConfiguration = MutableStateFlow<BatteryConfiguration?>(null)
    internal val batteryConfiguration = _batteryConfiguration.asStateFlow()

    private fun message(de: String, en: String) = if (isGerman()) de else en

    private fun performOperation(timeout: Long = 20_000L, task: suspend () -> Unit) {
        if (_operationBusy.value || preferredAddress == null) return
        val generation = ++operationGeneration
        val address = preferredAddress
        _operationBusy.value = true
        _operationMessage.value = message("Gerät wird vorbereitet …", "Preparing device …")
        operationJob = viewModelScope.launch {
            try {
                withGattSession(timeout,
                    connect = { connectPreferred() },
                    awaitReady = {
                        val ready = withTimeout(10_000L) {
                            state.first { it.connected || !it.connecting }
                        }
                        check(ready.connected && ready.deviceAddress.equals(address, true))
                    },
                    disconnect = { if (operationGeneration == generation) disconnect() },
                ) {
                    _operationMessage.value = message("Bitte warten …", "Please wait …")
                    task()
                }
                _operationMessage.value = message("Fertig", "Done")
            } catch (e: TimeoutCancellationException) {
                _operationMessage.value = message("Gerät antwortet nicht. Bitte erneut versuchen.", "Device is not responding. Please try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _operationMessage.value = message("Vorgang nicht bestätigt. Nähe, Bluetooth und Berechtigungen prüfen und erneut versuchen.", "Operation not confirmed. Check proximity, Bluetooth and permissions, then try again.")
            } finally {
                if (operationGeneration == generation) _operationBusy.value = false
            }
        }
    }

    fun cancelOperation() {
        operationGeneration++
        operationJob?.cancel()
        operationJob = null
        _operationBusy.value = false
        _operationMessage.value = ""
        if (state.value.connected || state.value.connecting) disconnect()
    }

    private suspend fun awaitBatteryConfig() {
        val result = state.first { !it.connected || !it.batteryConfigLoading }
        check(result.connected && result.batteryType != null)
    }

    internal fun saveBatteryConfiguration(config: BatteryConfiguration, onSaved: () -> Unit) {
        if (!config.isValid()) return
        val previous = _batteryConfiguration.value
        if (previous == config) { onSaved(); return }
        performOperation(25_000L) {
            client.setBatteryType(config.type, config.customMode)
            awaitBatteryConfig()
            val confirmed = state.value.batteryType
            check(confirmed?.typeNormalized == config.type)
            check(config.type != 3 || confirmed?.customTypeNormalized == config.customMode)
            if (config.usesCurve && config.curve != previous?.curve) {
                client.saveSocCurve(requireNotNull(config.curve))
                awaitBatteryConfig()
                val actual = state.value.socCurve?.voltages
                check(actual?.size == 11 && actual.zip(config.curve).all { (a, b) -> kotlin.math.abs(a - b) < 0.011f })
            }
            _batteryConfiguration.value = config
            prefs.edit().putInt(KEY_DEVICE_BATTERY_TYPE, config.type).apply()
            _profileRevision.value++
            // Release before navigating; the editor's disposal must not cancel a successful save.
            disconnect()
            _operationBusy.value = false
            onSaved()
        }
    }

    private val backgroundListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "time") publishBackgroundSnapshot()
    }

    private val _crankHistory = MutableStateFlow(loadCrankHistory())
    val crankHistory = _crankHistory.asStateFlow()

    private val _languageMode = MutableStateFlow(prefs.getString(KEY_LANGUAGE, LANGUAGE_SYSTEM) ?: LANGUAGE_SYSTEM)
    val languageMode = _languageMode.asStateFlow()

    init {
        backgroundPrefs.registerOnSharedPreferenceChangeListener(backgroundListener)
        BackgroundBleMonitor.startForPreferredDevice(application)
        publishBackgroundSnapshot()
        viewModelScope.launch {
            var lastCrankRaw: String? = null
            var lastLiveAt: Long? = null
            var lastAdvertisementAt: Long? = null
            var transportActive = false
            var discoveryActive = false
            var lastFirmware: Long? = null
            client.state.collect { s ->
                val activeNow = s.connected || s.connecting
                val discoveryEnded = discoveryActive && !s.discovering
                discoveryActive = s.discovering
                if (activeNow && !transportActive) BackgroundBleMonitor.stop(application)
                if (!activeNow && (transportActive || discoveryEnded) && !s.scanning) {
                    if (uiVisible && preferredAddress != null) {
                        BackgroundBleMonitor.stop(application)
                        client.startScan(preferredAddress)
                    } else {
                        BackgroundBleMonitor.startForPreferredDevice(application)
                        publishBackgroundSnapshot()
                    }
                }
                transportActive = activeNow

                if (s.deviceAddress.equals(preferredAddress, ignoreCase = true)) {
                    val ptype = s.ptype
                    if (preferredPtype == null && !ptype.isNullOrBlank()) {
                        prefs.edit().putString(KEY_DEVICE_PTYPE, ptype).apply()
                    }
                    val fw = s.firmware?.version
                    if (fw != null && fw != lastFirmware) {
                        prefs.edit().putLong(KEY_DEVICE_FIRMWARE, fw).apply()
                        lastFirmware = fw
                    }
                }

                val crank = s.crankTest
                if (crank != null && crank.rawHex.isNotBlank() && crank.rawHex != lastCrankRaw) {
                    saveCrank(crank)
                    lastCrankRaw = crank.rawHex
                }
                if (s.live != null && s.liveReceivedAtMillis != null && s.liveReceivedAtMillis != lastLiveAt) {
                    BackgroundAlertEvaluator.evaluateLive(
                        context = application,
                        voltage = s.live.voltage,
                        status = s.live.status,
                        activityFlag = s.live.activityFlag,
                        now = s.liveReceivedAtMillis,
                    )
                    lastLiveAt = s.liveReceivedAtMillis
                }

                if (
                    s.advertisement != null &&
                    s.advertisementReceivedAtMillis != null &&
                    s.advertisementReceivedAtMillis != lastAdvertisementAt &&
                    s.advertisementAddress.equals(preferredAddress, ignoreCase = true)
                ) {
                    val adv = s.advertisement
                    if (adv.batteryType in 1..3 && _batteryConfiguration.value?.type != adv.batteryType) {
                        _batteryConfiguration.value = null
                    }
                    val editor = prefs.edit()
                    if (adv.firmware > 0) editor.putLong(KEY_DEVICE_FIRMWARE, adv.firmware.toLong())
                    if (adv.batteryType in 1..3) editor.putInt(KEY_DEVICE_BATTERY_TYPE, adv.batteryType)
                    editor.apply()

                    BackgroundAlertEvaluator.evaluateBroadcast(
                        context = application,
                        voltage = adv.voltage,
                        soc = adv.soc,
                        status = adv.status,
                        crankVoltage = adv.savedCrankVoltage,
                        crankStatus = adv.crankStatus,
                        now = s.advertisementReceivedAtMillis,
                    )
                    lastAdvertisementAt = s.advertisementReceivedAtMillis
                }
            }
        }
    }

    val preferredAddress: String?
        get() = prefs.getString(KEY_DEVICE_ADDRESS, null)

    val preferredBluetoothName: String?
        get() = prefs.getString(KEY_DEVICE_BT_NAME, null)

    val preferredDisplayName: String
        get() = prefs.getString(KEY_DEVICE_DISPLAY_NAME, null)
            ?: preferredBluetoothName
            ?: "Mein BM2"

    val preferredPtype: String?
        get() = prefs.getString(KEY_DEVICE_PTYPE, null)

    val preferredFirmware: Long?
        get() = prefs.getLong(KEY_DEVICE_FIRMWARE, -1L).takeIf { it >= 0L }

    val preferredBatteryType: Int?
        get() = prefs.getInt(KEY_DEVICE_BATTERY_TYPE, -1).takeIf { it in 1..3 }

    fun scan() {
        cancelOperation()
        BackgroundBleMonitor.stop(getApplication())
        if (state.value.connected || state.value.connecting) client.disconnect()
        client.startScan()
    }

    fun scanPreferredBroadcast() {
        val address = preferredAddress ?: return
        BackgroundBleMonitor.stop(getApplication())
        publishBackgroundSnapshot()
        client.startScan(address)
    }

    fun stopScan() {
        client.stopScan()
        if (!state.value.connected && !state.value.connecting) {
            val address = preferredAddress
            if (uiVisible && address != null) {
                BackgroundBleMonitor.stop(getApplication())
                publishBackgroundSnapshot()
                client.startScan(address)
            } else {
                BackgroundBleMonitor.startForPreferredDevice(getApplication())
                publishBackgroundSnapshot()
            }
        }
    }

    fun connect(device: ScanDevice, rememberDevice: Boolean = true) {
        BackgroundBleMonitor.stop(getApplication())
        if (rememberDevice) savePreferredDevice(device)
        client.connect(device)
    }

    fun selectDevice(device: ScanDevice) {
        cancelOperation()
        _batteryConfiguration.value = null
        BackgroundBleMonitor.stop(getApplication())
        savePreferredDevice(device)
        // Selection itself needs no GATT. Model discovery happens with the first real operation.
        client.selectPassiveDevice(device.address, device.name, device.advertisement, device.advertisementReceivedAtMillis)
        if (uiVisible) client.startScan(device.address)
        else BackgroundBleMonitor.startForPreferredDevice(getApplication())
        _profileRevision.value++
    }

    fun connectPreferred() {
        val address = preferredAddress ?: return
        BackgroundBleMonitor.stop(getApplication())
        client.connectAddress(address, preferredBluetoothName ?: preferredDisplayName)
    }

    fun disconnect() {
        client.disconnect()
        val address = preferredAddress
        if (uiVisible && address != null) {
            BackgroundBleMonitor.stop(getApplication())
            client.startScan(address)
        } else {
            BackgroundBleMonitor.startForPreferredDevice(getApplication())
            publishBackgroundSnapshot()
        }
    }

    fun onUiStarted() {
        uiVisible = true
        val address = preferredAddress
        if (!state.value.connected && !state.value.connecting && address != null) {
            BackgroundBleMonitor.stop(getApplication())
            publishBackgroundSnapshot()
            client.startScan(address)
        }
    }

    fun onUiStopped() {
        uiVisible = false
        cancelOperation()
        // Im Hintergrund kein dauerhaftes GATT: sonst würde das BM2 nicht mehr
        // advertis-en und die passiven Warnungen hätten keine Datenquelle.
        if (state.value.connected || state.value.connecting) client.disconnect()
        client.stopScan()
        BackgroundBleMonitor.startForPreferredDevice(getApplication())
    }

    fun readHistory(maxPoints: Int? = null) {
        performOperation(90_000L) {
            val previousUpdate = state.value.historyLastUpdatedMillis
            client.readHistory(maxPoints)
            val result = state.first { !it.connected || it.historyCount == 0 || (it.historyLastUpdatedMillis != null && !it.historyLoading && it.historyRequestedCount != null) }
            check(result.connected && (result.historyCount == 0 || result.historyLastUpdatedMillis != previousUpdate))
        }
    }

    fun readFirmware() {
        performOperation {
            client.readFirmware()
            check(state.first { !it.connected || it.firmware != null }.firmware != null)
        }
    }

    fun readBatteryConfig() {
        performOperation {
            client.readBatteryConfig()
            awaitBatteryConfig()
            val type = requireNotNull(state.value.batteryType)
            check(type.typeNormalized in 1..3)
            val curve = state.value.socCurve?.voltages?.takeIf { it.size == 11 }
            _batteryConfiguration.value = BatteryConfiguration(type.typeNormalized, type.customTypeNormalized.coerceIn(1, 2), curve)
        }
    }

    fun readCrankTest() {
        performOperation {
            client.readCrankTest()
            val result = state.first { !it.connected || !it.crankLoading }
            check(result.connected && result.crankTest != null)
        }
    }

    fun startChargeTest() {
        performOperation(180_000L) {
            client.startChargeTest()
            val result = state.first { !it.connected || (it.chargePhase == 0 && it.chargeTest != null) }
            check(result.connected && result.chargeTest != null)
        }
    }
    fun continueChargeTest() = client.continueChargeTest()

    fun renamePreferredDevice(name: String) {
        val clean = name.trim().take(40)
        if (clean.isEmpty()) return
        prefs.edit().putString(KEY_DEVICE_DISPLAY_NAME, clean).apply()
        _profileRevision.value++
    }

    fun setLanguageMode(mode: String) {
        val value = if (mode in setOf(LANGUAGE_SYSTEM, LANGUAGE_DE, LANGUAGE_EN)) mode else LANGUAGE_SYSTEM
        prefs.edit().putString(KEY_LANGUAGE, value).apply()
        _languageMode.value = value
    }

    fun isGerman(): Boolean = when (_languageMode.value) {
        LANGUAGE_DE -> true
        LANGUAGE_EN -> false
        else -> Locale.getDefault().language.equals("de", ignoreCase = true)
    }

    fun forgetPreferredDevice() {
        cancelOperation()
        _batteryConfiguration.value = null
        BackgroundBleMonitor.stop(getApplication())
        prefs.edit()
            .remove(KEY_DEVICE_ADDRESS)
            .remove(KEY_DEVICE_BT_NAME)
            .remove(KEY_DEVICE_DISPLAY_NAME)
            .remove(KEY_DEVICE_PTYPE)
            .remove(KEY_DEVICE_FIRMWARE)
            .remove(KEY_DEVICE_BATTERY_TYPE)
            .apply()
        client.selectPassiveDevice("", "")
        _profileRevision.value++
    }

    fun trips(): List<TripRecord> {
        val s = state.value
        val anchor = s.historyLastUpdatedMillis ?: return emptyList()
        val events = s.history
            .filter { it.eventType == 2 || it.eventType == 3 }
            .map { it to (anchor - it.slotIndex * 120_000L) }
            .sortedBy { it.second }
        val out = mutableListOf<TripRecord>()
        var pendingStart: Long? = null
        for ((sample, time) in events) {
            if (sample.eventType == 2) {
                pendingStart = time
            } else if (sample.eventType == 3) {
                val start = pendingStart
                if (start != null && time >= start) {
                    out += TripRecord(start, time, ((time - start) / 60_000L).toInt())
                    pendingStart = null
                }
            }
        }
        return out.sortedByDescending { it.startMillis }
    }

    fun exportHistoryCsv(uri: Uri): Boolean = runCatching {
        val samples = state.value.history
        openWriter(uri).use { writer ->
            writer.appendLine("slot_newest_first,age_minutes,voltage_v,secondary_v,event_type,event_name,raw_hex")
            samples.forEach { sample ->
                writer.appendLine(String.format(Locale.US, "%d,%d,%.2f,%.2f,%d,%s,%08X", sample.slotIndex, sample.slotIndex * 2, sample.voltage, sample.secondaryVoltage, sample.eventType, Bm2Protocol.eventName(sample.eventType).replace(',', ';'), sample.rawValue))
            }
        }
    }.isSuccess

    fun exportCrankCsv(uri: Uri): Boolean = runCatching {
        openWriter(uri).use { writer ->
            writer.appendLine("fetched_at_ms,device_address,block,bm2_start_v,status,curve_min_v,curve_samples_v,raw_hex")
            _crankHistory.value.forEach { item ->
                val curve = item.curve.joinToString(";") { String.format(Locale.US, "%.2f", it) }
                writer.appendLine(String.format(Locale.US, "%d,%s,%d,%.2f,%d,%s,%s,%s", item.fetchedAtMillis, item.deviceAddress.orEmpty(), item.block, item.crankVoltage, item.status, item.curveMinimum?.let { String.format(Locale.US, "%.2f", it) }.orEmpty(), curve, item.rawHex))
            }
        }
    }.isSuccess

    fun exportTripsCsv(uri: Uri): Boolean = runCatching {
        openWriter(uri).use { writer ->
            writer.appendLine("start_ms,end_ms,duration_minutes,source_note")
            trips().forEach { trip ->
                writer.appendLine("${trip.startMillis},${trip.endMillis},${trip.durationMinutes},derived_from_2_minute_history")
            }
        }
    }.isSuccess

    fun clearCrankHistory() {
        crankPrefs.edit().clear().apply()
        _crankHistory.value = emptyList()
    }

    fun localStorageBytes(): Long {
        val app = getApplication<Application>()
        return app.filesDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun openWriter(uri: Uri) = requireNotNull(getApplication<Application>().contentResolver.openOutputStream(uri, "w")).bufferedWriter(Charsets.UTF_8)

    private fun saveCrank(info: CrankTestInfo) {
        val old = _crankHistory.value
        if (old.any { it.rawHex == info.rawHex }) return
        val item = StoredCrankTest(
            fetchedAtMillis = System.currentTimeMillis(),
            deviceAddress = preferredAddress,
            block = info.block,
            crankVoltage = info.crankVoltage,
            status = info.status,
            curve = info.curve,
            curveMinimum = info.curveMinimum,
            rawHex = info.rawHex,
        )
        val updated = (listOf(item) + old).take(5)
        persistCrankHistory(updated)
        _crankHistory.value = updated
    }

    private fun loadCrankHistory(): List<StoredCrankTest> = runCatching {
        val text = crankPrefs.getString(KEY_CRANK_ITEMS, null) ?: return@runCatching emptyList()
        val array = JSONArray(text)
        buildList {
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                val ca = o.optJSONArray("curve") ?: JSONArray()
                val curve = buildList { for (j in 0 until ca.length()) add(ca.optDouble(j).toFloat()) }
                add(
                    StoredCrankTest(
                        fetchedAtMillis = o.optLong("fetchedAtMillis"),
                        deviceAddress = o.optString("deviceAddress").takeIf { it.isNotBlank() },
                        block = o.optInt("block"),
                        crankVoltage = o.optDouble("crankVoltage").toFloat(),
                        status = o.optInt("status"),
                        curve = curve,
                        curveMinimum = if (o.isNull("curveMinimum")) null else o.optDouble("curveMinimum").toFloat(),
                        rawHex = o.optString("rawHex"),
                    ),
                )
            }
        }.take(5)
    }.getOrDefault(emptyList())

    private fun persistCrankHistory(items: List<StoredCrankTest>) {
        val array = JSONArray()
        items.take(5).forEach { item ->
            val curve = JSONArray()
            item.curve.forEach { curve.put(it.toDouble()) }
            array.put(
                JSONObject()
                    .put("fetchedAtMillis", item.fetchedAtMillis)
                    .put("deviceAddress", item.deviceAddress.orEmpty())
                    .put("block", item.block)
                    .put("crankVoltage", item.crankVoltage.toDouble())
                    .put("status", item.status)
                    .put("curve", curve)
                    .put("curveMinimum", item.curveMinimum?.toDouble() ?: JSONObject.NULL)
                    .put("rawHex", item.rawHex),
            )
        }
        crankPrefs.edit().putString(KEY_CRANK_ITEMS, array.toString()).apply()
    }

    private fun savePreferredDevice(device: ScanDevice) {
        val oldAddress = preferredAddress
        val editor = prefs.edit()
            .putString(KEY_DEVICE_ADDRESS, device.address)
            .putString(KEY_DEVICE_BT_NAME, device.name)
        if (oldAddress == null || !oldAddress.equals(device.address, ignoreCase = true)) {
            editor.remove(KEY_DEVICE_DISPLAY_NAME)
            editor.remove(KEY_DEVICE_PTYPE)
            editor.remove(KEY_DEVICE_FIRMWARE)
            editor.remove(KEY_DEVICE_BATTERY_TYPE)
        }
        editor.apply()
    }

    private fun publishBackgroundSnapshot() {
        val preferred = preferredAddress ?: return
        val address = backgroundPrefs.getString("address", null) ?: return
        if (!address.equals(preferred, ignoreCase = true)) return
        val time = backgroundPrefs.getLong("time", 0L)
        if (time <= 0L) return
        val adv = ReAdvertisement(
            voltage = backgroundPrefs.getFloat("voltage", 0f),
            soc = backgroundPrefs.getInt("soc", 0),
            status = backgroundPrefs.getInt("status", 0),
            batteryType = backgroundPrefs.getInt("battery_type", 0),
            savedCrankVoltage = backgroundPrefs.getFloat("crank_voltage", 0f),
            crankStatus = backgroundPrefs.getInt("crank_status", 0),
            firmware = backgroundPrefs.getInt("firmware", 0),
            unknown15 = backgroundPrefs.getInt("unknown15", 0),
            plainHex = backgroundPrefs.getString("plain_hex", "") ?: "",
        )
        client.applyBackgroundAdvertisement(address, adv, time)
        val editor = prefs.edit()
        if (adv.firmware > 0) editor.putLong(KEY_DEVICE_FIRMWARE, adv.firmware.toLong())
        if (adv.batteryType in 1..3) editor.putInt(KEY_DEVICE_BATTERY_TYPE, adv.batteryType)
        editor.apply()
    }

    override fun onCleared() {
        backgroundPrefs.unregisterOnSharedPreferenceChangeListener(backgroundListener)
        client.close()
        BackgroundBleMonitor.startForPreferredDevice(getApplication())
    }

    companion object {
        const val LANGUAGE_SYSTEM = "system"
        const val LANGUAGE_DE = "de"
        const val LANGUAGE_EN = "en"
        private const val PREFS_NAME = "batterymonitor_user"
        private const val CRANK_PREFS = "batterymonitor_crank_history"
        private const val KEY_CRANK_ITEMS = "items_json"
        private const val KEY_DEVICE_ADDRESS = "preferred_device_address"
        private const val KEY_DEVICE_BT_NAME = "preferred_device_bt_name"
        private const val KEY_DEVICE_DISPLAY_NAME = "preferred_device_display_name"
        private const val KEY_DEVICE_PTYPE = "preferred_device_ptype"
        private const val KEY_DEVICE_FIRMWARE = "preferred_device_firmware"
        private const val KEY_DEVICE_BATTERY_TYPE = "preferred_device_battery_type"
        private const val KEY_LANGUAGE = "language_mode"
    }
}

