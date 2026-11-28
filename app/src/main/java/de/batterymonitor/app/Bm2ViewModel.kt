package de.batterymonitor.app

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.net.Uri
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.batterymonitor.app.background.BackgroundAlertEvaluator
import de.batterymonitor.app.background.ChargeAlarmLog
import de.batterymonitor.app.background.ChargingOutcome
import de.batterymonitor.app.background.NotificationSettings
import de.batterymonitor.app.background.BackgroundBleMonitor
import de.batterymonitor.app.background.BackgroundScanReceiver
import de.batterymonitor.app.background.HistorySyncConfiguration
import de.batterymonitor.app.background.HistorySyncPreferences
import de.batterymonitor.app.ble.BatteryMonitorBleClient
import de.batterymonitor.app.ble.BatteryMonitorState
import de.batterymonitor.app.ble.ScanDevice
import de.batterymonitor.app.ble.latestBatteryType
import de.batterymonitor.app.ble.latestMeasurement
import de.batterymonitor.app.protocol.Bm2Protocol
import de.batterymonitor.app.protocol.CrankTestInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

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
    private val knownDeviceStore = KnownDeviceStore(prefs)
    private val crankPrefs = application.getSharedPreferences(CRANK_PREFS, Application.MODE_PRIVATE)
    private val backgroundPrefs = application.getSharedPreferences(BackgroundScanReceiver.PREFS, Context.MODE_PRIVATE)
    @Volatile private var uiVisible = false
    private enum class SettingsPage { NONE, DEVICE_INFO, BATTERY }
    private var settingsPage = SettingsPage.NONE
    private var settingsConnectionOwned = false
    private var settingsConnectionAttempted = false
    private var settingsReadGeneration: Long? = null
    private var batterySaveJob: Job? = null
    private val _historySyncConfiguration = MutableStateFlow(HistorySyncPreferences.configuration(application))
    internal val historySyncConfiguration = _historySyncConfiguration.asStateFlow()
    private var autoHistoryAddress: String? = null
    private var autoHistoryOwnsConnection = false
    private var autoHistoryReadStarted = false
    private var autoHistoryStartMillis = 0L
    private var autoHistoryManual = false
    private val _historyManualSync = MutableStateFlow(HistoryManualSyncPhase.IDLE)
    internal val historyManualSync = _historyManualSync.asStateFlow()
    private val _historySyncSessionActive = MutableStateFlow(false)
    internal val historySyncSessionActive = _historySyncSessionActive.asStateFlow()
    private var autoHistoryTimer: Job? = null
    private var autoHistoryFinish: Job? = null
    private var alarmProbe: Job? = null
    private var lastProbeAddress: String? = null
    private var nextProbeAt = 0L

    private val _knownDevices = MutableStateFlow(knownDeviceStore.load())
    val knownDevices = _knownDevices.asStateFlow()
    private val _displayName = MutableStateFlow(preferredDisplayName)
    val displayName = _displayName.asStateFlow()
    private val _batterySaveInProgress = MutableStateFlow(false)
    val batterySaveInProgress = _batterySaveInProgress.asStateFlow()
    private val _batterySaveError = MutableStateFlow<String?>(null)
    val batterySaveError = _batterySaveError.asStateFlow()
    private val _batterySaveCompleted = MutableStateFlow(0L)
    val batterySaveCompleted = _batterySaveCompleted.asStateFlow()

    val state = client.state
    private val _retainedMeasurement = MutableStateFlow(loadRetainedMeasurement())
    val retainedMeasurement = _retainedMeasurement.asStateFlow()
    private val _voltageTrends = MutableStateFlow<List<VoltagePoint>>(emptyList())
    val voltageTrends = _voltageTrends.asStateFlow()
    private var trendAddress: String? = null

    private val backgroundListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == BackgroundScanReceiver.KEY_SNAPSHOT_REVISION || key == "time") publishBackgroundSnapshot()
        if (key == BackgroundScanReceiver.KEY_HISTORY_SYNC_REVISION) client.refreshStoredHistory()
    }

    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            client.refreshBluetoothAvailability()
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_ON -> if (uiVisible) {
                    if (settingsPage != SettingsPage.NONE) {
                        settingsConnectionAttempted = false
                        startSettingsConnectionIfNeeded()
                    } else scanPreferredBroadcast(force = true)
                }
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                    client.stopScan()
                    client.disconnect()
                }
            }
        }
    }

    private val _crankHistory = MutableStateFlow(loadCrankHistory())
    val crankHistory = _crankHistory.asStateFlow()

    private val _languageMode = MutableStateFlow(prefs.getString(KEY_LANGUAGE, LANGUAGE_SYSTEM) ?: LANGUAGE_SYSTEM)
    val languageMode = _languageMode.asStateFlow()

    init {
        preferredAddress?.let { address ->
            _knownDevices.value = knownDeviceStore.upsertSelected(address, preferredBluetoothName ?: "BM2", prefs.getString(KEY_DEVICE_DISPLAY_NAME, null))
        }
        backgroundPrefs.registerOnSharedPreferenceChangeListener(backgroundListener)
        ContextCompat.registerReceiver(application, bluetoothReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED)
        BackgroundBleMonitor.startForKnownDevices(application)
        publishBackgroundSnapshot()
        viewModelScope.launch {
            var lastCrankRaw: String? = null
            var lastAdvertisementAt = client.state.value.advertisementReceivedAtMillis
            var transportActive = false
            var discoveryBefore = false
            var connectedBefore = false
            client.state.collect { s ->
                val activeNow = s.connected || s.connecting
                if (discoveryBefore && !s.scanning && !activeNow && uiVisible &&
                    s.bluetoothAvailable && s.blePermissionGranted && settingsPage == SettingsPage.NONE) {
                    preferredAddress?.let { client.startScan(it, knownAddresses = knownAddresses()) }
                }
                discoveryBefore = s.discoveryScanning
                if (!activeNow && transportActive) {
                    // A ptype-only connection may have been running when the
                    // settings page opened. Start its one real read connection
                    // only after that transport has completely closed.
                    if (settingsPage != SettingsPage.NONE && !settingsConnectionAttempted) startSettingsConnectionIfNeeded()
                    if (uiVisible && preferredAddress != null && !state.value.scanning && !state.value.connected && !state.value.connecting) {
                        client.startScan(preferredAddress, knownAddresses = knownAddresses())
                    }
                    publishBackgroundSnapshot()
                }
                transportActive = activeNow
                if (s.connected && !connectedBefore && s.deviceAddress.equals(preferredAddress, ignoreCase = true)) {
                    preferredAddress?.let { address ->
                        _knownDevices.value = knownDeviceStore.upsertConnected(address, preferredBluetoothName ?: "BM2", prefs.getString(KEY_DEVICE_DISPLAY_NAME, null), System.currentTimeMillis())
                    }
                }
                connectedBefore = s.connected
                advanceAutoHistorySync(s)
                refreshSettingsIfNeeded(s)
                if (settingsPage == SettingsPage.DEVICE_INFO && settingsConnectionOwned &&
                    settingsReadGeneration == s.connectionGeneration && s.connected &&
                    !state.value.firmwareLoading && (s.firmwareFresh || s.firmwareError != null)) {
                    settingsConnectionOwned = false
                    disconnect()
                }

                cachePreferredMetadata(s)
                val sample = s.latestMeasurement(preferredAddress)
                if (sample != null) {
                    if (sample.receivedAtMillis > (_retainedMeasurement.value?.receivedAtMillis ?: 0L)) {
                        _retainedMeasurement.value = sample
                        preferredAddress?.let { address ->
                            prefs.edit().putString("last_measurement_" + address.uppercase(Locale.ROOT),
                                JSONObject().put("voltage", sample.voltage.toDouble()).put("soc", sample.soc)
                                    .put("status", sample.status).put("time", sample.receivedAtMillis).toString()).apply()
                        }
                    }
                    if (!preferredAddress.equals(trendAddress, true)) {
                        trendAddress = preferredAddress
                        _voltageTrends.value = emptyList()
                    }
                    if (_voltageTrends.value.lastOrNull()?.timeMillis != sample.receivedAtMillis) {
                        val cutoff = sample.receivedAtMillis - 300_000L
                        _voltageTrends.value = (_voltageTrends.value + VoltagePoint(sample.receivedAtMillis, sample.voltage)).filter { it.timeMillis >= cutoff }.takeLast(600)
                    }
                }

                val crank = s.crankTest
                if (crank != null && crank.rawHex.isNotBlank() && crank.rawHex != lastCrankRaw) {
                    saveCrank(crank)
                    lastCrankRaw = crank.rawHex
                }

                if (
                    s.advertisement != null &&
                    s.advertisementReceivedAtMillis != null &&
                    s.advertisementReceivedAtMillis != lastAdvertisementAt &&
                    s.advertisementAddress.equals(preferredAddress, ignoreCase = true)
                ) {
                    val adv = s.advertisement
                    BackgroundScanReceiver.storeSnapshot(application, requireNotNull(s.advertisementAddress), adv, s.advertisementReceivedAtMillis)
                    considerAutoHistorySync(s, requireNotNull(s.advertisementAddress), adv.status, s.advertisementReceivedAtMillis)
                    if (isRecentMeasurement(s.advertisementReceivedAtMillis)) {
                        considerAlarmProbe(requireNotNull(s.advertisementAddress), adv.status)
                        BackgroundAlertEvaluator.evaluateBroadcast(
                            context = application,
                            voltage = adv.voltage,
                            soc = adv.soc,
                            status = adv.status,
                            crankVoltage = adv.savedCrankVoltage,
                            crankStatus = adv.crankStatus,
                            now = s.advertisementReceivedAtMillis,
                        )
                    }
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
        if (state.value.connected || state.value.connecting) client.disconnect()
        client.startScan(force = true)
    }

    fun scanPreferredBroadcast(force: Boolean = false) {
        val address = preferredAddress ?: return
        publishBackgroundSnapshot()
        BackgroundBleMonitor.startForKnownDevices(getApplication())
        client.startScan(address, force = force, knownAddresses = knownAddresses())
    }

    fun stopScan() {
        client.stopScan()
        BackgroundBleMonitor.startForKnownDevices(getApplication())
        publishBackgroundSnapshot()
    }

    fun connect(device: ScanDevice, rememberDevice: Boolean = true) {
        if (rememberDevice) savePreferredDevice(device.address, device.name)
        client.connect(device)
    }

    fun selectDevice(device: ScanDevice) {
        val sameDevice = preferredAddress?.equals(device.address, ignoreCase = true) == true
        val existingPtype = if (sameDevice) preferredPtype else null

        savePreferredDevice(device.address, device.name)
        _retainedMeasurement.value = loadRetainedMeasurement()
        client.selectPassiveDevice(device.address, device.name, device.advertisement, device.advertisementReceivedAtMillis)
        publishBackgroundSnapshot()

        cachePreferredMetadata(state.value)

        val ptypeKnown = when {
            !existingPtype.isNullOrBlank() -> true
            device.name.equals("Li Battery Monitor", ignoreCase = true) -> {
                prefs.edit().putString(KEY_DEVICE_PTYPE, "bm2li").apply()
                true
            }
            else -> false
        }

        if (!ptypeKnown) {
            // One short GATT service discovery is enough to distinguish
            // batterymonitor2 from bm2ch852. The client closes GATT immediately
            // afterwards; the cached ptype is not recalculated for this device.
            client.identifyPtype(device)
        } else if (uiVisible) {
            client.startScan(device.address, force = true, knownAddresses = knownAddresses())
        }
        BackgroundBleMonitor.startForKnownDevices(getApplication())
    }

    fun selectKnownDevice(device: KnownDevice) {
        if (_batterySaveInProgress.value) return
        savePreferredDevice(device.address, device.bluetoothName)
        _retainedMeasurement.value = loadRetainedMeasurement()
        val cached = BackgroundScanReceiver.loadSnapshot(getApplication(), device.address)
        client.selectPassiveDevice(device.address, device.bluetoothName, cached?.advertisement, cached?.receivedAtMillis)
        publishBackgroundSnapshot()
        if (uiVisible) client.startScan(device.address, force = true, knownAddresses = knownAddresses())
        BackgroundBleMonitor.startForKnownDevices(getApplication())
    }

    fun connectPreferred() {
        cancelAlarmProbe()
        connectSelectedDevice()
    }

    private fun connectSelectedDevice() {
        val address = preferredAddress ?: return
        if ((state.value.connected || state.value.connecting) && state.value.deviceAddress.equals(address, ignoreCase = true)) return
        client.connectAddress(address, preferredBluetoothName ?: preferredDisplayName)
    }

    fun disconnect() {
        cancelAlarmProbe()
        client.disconnect()
        val address = preferredAddress
        if (uiVisible && address != null) {
            client.startScan(address, knownAddresses = knownAddresses())
        }
        BackgroundBleMonitor.startForKnownDevices(getApplication())
        publishBackgroundSnapshot()
    }

    fun onUiStarted() {
        val enteringForeground = !uiVisible
        uiVisible = true
        client.refreshStoredHistory()
        BackgroundBleMonitor.setUiVisible(getApplication(), true)
        client.refreshBluetoothAvailability()
        BackgroundBleMonitor.startForKnownDevices(getApplication())
        publishBackgroundSnapshot()
        if (settingsPage != SettingsPage.NONE) {
            if (enteringForeground) settingsConnectionAttempted = false
            startSettingsConnectionIfNeeded()
            refreshSettingsIfNeeded(state.value)
        } else if (preferredAddress != null && !state.value.connected && !state.value.connecting) {
            client.startScan(preferredAddress, force = enteringForeground, knownAddresses = knownAddresses())
        }
    }

    fun onUiStopped() {
        uiVisible = false
        cancelAlarmProbe()
        nextProbeAt = 0L
        if (autoHistoryAddress != null) finishAutoHistorySync(successful = false)
        BackgroundBleMonitor.setUiVisible(getApplication(), false)
        cancelBatterySave()
        // Im Hintergrund kein dauerhaftes GATT: sonst würde das BM2 nicht mehr
        // advertis-en und die passiven Warnungen hätten keine Datenquelle.
        if (state.value.connected || state.value.connecting) client.disconnect()
        client.stopScan()
        BackgroundBleMonitor.startForKnownDevices(getApplication())
    }

    private fun knownAddresses(): List<String> = _knownDevices.value.map { it.address }

    internal fun setHistorySyncMode(mode: HistorySyncMode) {
        val value = _historySyncConfiguration.value.copy(mode = mode)
        _historySyncConfiguration.value = value
        HistorySyncPreferences.saveConfiguration(getApplication(), value)
        if (mode == HistorySyncMode.NEVER) {
            if (autoHistoryAddress != null && !autoHistoryManual) finishAutoHistorySync(false)
            // Also cancel a background foreground-service session if the user
            // changes the mode while it is running.
            runCatching {
                getApplication<Application>().startService(
                    Intent(getApplication(), de.batterymonitor.app.background.HistoryAutoSyncService::class.java)
                        .setAction(de.batterymonitor.app.background.HistoryAutoSyncService.ACTION_CANCEL),
                )
            }
        }
    }

    fun setHistoryBufferSafety(enabled: Boolean) {
        val value = _historySyncConfiguration.value.copy(preventBufferLoss = enabled)
        _historySyncConfiguration.value = value
        HistorySyncPreferences.saveConfiguration(getApplication(), value)
    }

    fun lastHistorySyncMillis(): Long? = preferredAddress?.let {
        HistorySyncPreferences.lastSuccessMillis(getApplication(), it)
    }

    fun lastAutoHistoryOutcome(): String? = preferredAddress?.let {
        HistorySyncPreferences.lastOutcome(getApplication(), it)
    }

    /**
     * Fetches the *entire* current device history, not just a displayed date
     * range. E7 determines the currently stored count; E3 requests that count.
     * Explicit requests work even when automatic history updates are "Never".
     */
    fun syncAllHistoryNow() {
        val address = preferredAddress
        val snapshot = state.value
        if (address == null || !snapshot.bluetoothAvailable || !snapshot.blePermissionGranted ||
            autoHistoryAddress != null || snapshot.connecting ||
            snapshot.historyLoading || snapshot.batteryConfigLoading ||
            snapshot.crankLoading || snapshot.firmwareLoading ||
            snapshot.chargeSessionActive || snapshot.chargePhase != 0 ||
            settingsPage != SettingsPage.NONE || _batterySaveInProgress.value ||
            (snapshot.connected && !snapshot.deviceAddress.equals(address, true))
        ) {
            _historyManualSync.value = HistoryManualSyncPhase.ERROR
            return
        }
        if (!HistorySyncPreferences.tryAcquire(getApplication(), address, manual = true)) {
            // An automatic background session may already own the GATT lease.
            _historyManualSync.value = HistoryManualSyncPhase.ERROR
            return
        }
        beginHistorySession(address, snapshot, manual = true)
    }

    /** The policy never creates a GATT connection merely by opening the menu. */
    private fun cancelAlarmProbe() {
        alarmProbe?.cancel()
        alarmProbe = null
    }

    private fun considerAlarmProbe(address: String, status: Int) {
        if (status == 4) {
            nextProbeAt = 0L
            ChargeAlarmLog.record(getApplication(), address, "Prüfung", "Laden erkannt")
            return
        }
        val s = state.value
        val waitReason = when {
            !uiVisible -> "App im Hintergrund"
            s.connected -> "GATT bereits verbunden"
            s.connecting -> "GATT verbindet"
            s.discoveryScanning -> "Gerätesuche"
            s.chargeSessionActive -> "Ladetest"
            settingsPage != SettingsPage.NONE -> "Geräteeinstellungen"
            autoHistoryAddress != null -> "History-Abruf"
            alarmProbe?.isActive == true -> "Prüfung läuft"
            !NotificationSettings.load(getApplication()).insufficientChargingEnabled -> "Alarm ausgeschaltet"
            address.equals(lastProbeAddress, true) && SystemClock.elapsedRealtime() < nextProbeAt -> "Wiederholpause"
            else -> null
        }
        if (waitReason != null) {
            ChargeAlarmLog.record(getApplication(), address, "Prüfung", waitReason)
            return
        }
        connectSelectedDevice()
        startAlarmProbe(address)
    }

    /** Keep a foreground GATT session through the first live reading and any pending alarm window. */
    private fun startAlarmProbe(address: String) {
        cancelAlarmProbe()
        ChargeAlarmLog.record(getApplication(), address, "Prüfung", "GATT-Prüfung gestartet")
        lastProbeAddress = address
        nextProbeAt = SystemClock.elapsedRealtime() + 120_000L
        alarmProbe = viewModelScope.launch {
            val connected = kotlinx.coroutines.withTimeoutOrNull(25_000L) {
                state.first { it.connected || !it.connecting }
            }
            if (connected?.connected == true && connected.deviceAddress.equals(address, true)) {
                val generation = connected.connectionGeneration
                fun ended(s: BatteryMonitorState) = !s.connected || s.connectionGeneration != generation ||
                    !s.deviceAddress.equals(address, true)
                ChargeAlarmLog.record(getApplication(), address, "Prüfung", "GATT verbunden", "Generation $generation")
                // Activity can change after the first F5. Allow it to appear before starting
                // the separate 30-second interval that qualifies the alarm.
                val candidate = kotlinx.coroutines.withTimeoutOrNull(30_000L) {
                    state.first { s -> ended(s) || (s.liveGeneration == generation &&
                        s.live?.activityFlag == 1 && s.live.status != 4) }
                }
                val endReason = when {
                    candidate == null -> "Kein passendes Live-Paket in 30 s"
                    ended(candidate) -> "Verbindung gewechselt oder getrennt"
                    else -> {
                        val done = kotlinx.coroutines.withTimeoutOrNull(45_000L) {
                            state.combine(BackgroundAlertEvaluator.chargingCheck) { s, check ->
                                when {
                                    ended(s) -> "Verbindung gewechselt oder getrennt"
                                    check != null && check.address.equals(address, true) &&
                                        check.time == s.liveReceivedAtMillis && check.time >= (candidate.liveReceivedAtMillis ?: 0L) &&
                                        check.outcome != ChargingOutcome.TIMING -> check.outcome.name
                                    else -> null
                                }
                            }.first { it != null }
                        }
                        done ?: "Zeitlimit ohne abschließenden Messwert"
                    }
                }
                ChargeAlarmLog.record(getApplication(), address, "Prüfende", endReason)
            } else {
                ChargeAlarmLog.record(getApplication(), address, "Prüfende", "GATT nicht aufgebaut", state.value.statusText)
            }
            val s = state.value
            if (uiVisible && s.deviceAddress.equals(address, true) && (s.connected || s.connecting) &&
                (connected == null || s.connectionGeneration == connected.connectionGeneration) &&
                settingsPage == SettingsPage.NONE && autoHistoryAddress == null && !s.chargeSessionActive &&
                !s.historyLoading && !s.crankLoading && !s.firmwareLoading && !s.batteryConfigLoading) {
                disconnect()
            }
        }
    }

    private fun considerAutoHistorySync(snapshot: BatteryMonitorState, address: String, status: Int, receivedAt: Long) {
        if (!uiVisible) return
        // Keep the charging-state edge even while a manual operation is running.
        val reason = HistorySyncPreferences.onAdvertisement(
            getApplication(), address, status, receivedAt,
        ) ?: return
        if (autoHistoryAddress != null || settingsPage != SettingsPage.NONE ||
            _batterySaveInProgress.value || snapshot.chargeSessionActive ||
            snapshot.chargePhase != 0 || snapshot.historyLoading ||
            snapshot.batteryConfigLoading || snapshot.firmwareLoading ||
            snapshot.crankLoading || snapshot.connecting ||
            (snapshot.connected && !snapshot.deviceAddress.equals(address, true))
        ) return
        if (!HistorySyncPreferences.tryAcquire(getApplication(), address)) return
        beginHistorySession(address, snapshot, manual = false)
    }

    private fun beginHistorySession(address: String, snapshot: BatteryMonitorState, manual: Boolean) {
        _historySyncSessionActive.value = true
        autoHistoryAddress = address
        autoHistoryOwnsConnection = !snapshot.connected
        autoHistoryReadStarted = false
        autoHistoryManual = manual
        autoHistoryStartMillis = System.currentTimeMillis()
        if (manual) {
            _historyManualSync.value = if (snapshot.connected) {
                HistoryManualSyncPhase.READING
            } else HistoryManualSyncPhase.CONNECTING
        }
        autoHistoryTimer?.cancel()
        autoHistoryTimer = viewModelScope.launch {
            delay(240_000L)
            if (autoHistoryAddress.equals(address, true)) finishAutoHistorySync(false)
        }
        if (snapshot.connected) {
            advanceAutoHistorySync(snapshot)
        } else {
            connectPreferred()
        }
    }

    private fun advanceAutoHistorySync(snapshot: BatteryMonitorState) {
        val address = autoHistoryAddress ?: return
        if (!snapshot.deviceAddress.equals(address, true)) {
            finishAutoHistorySync(false)
            return
        }
        if (!snapshot.connected && !snapshot.connecting) {
            finishAutoHistorySync(false)
            return
        }
        if (snapshot.connected && !autoHistoryReadStarted) {
            if (snapshot.chargeSessionActive || snapshot.historyLoading || snapshot.batteryConfigLoading ||
                snapshot.crankLoading || snapshot.firmwareLoading
            ) {
                finishAutoHistorySync(false)
                return
            }
            autoHistoryReadStarted = true
            if (autoHistoryManual) _historyManualSync.value = HistoryManualSyncPhase.READING
            client.readHistory(null)
            return
        }
        if (!autoHistoryReadStarted || autoHistoryFinish != null) return
        val completed = (snapshot.historyLastUpdatedMillis ?: 0L) >= autoHistoryStartMillis &&
            !snapshot.historyLoading
        val failed = !snapshot.historyLoading && !snapshot.batteryConfigLoading &&
            (snapshot.batteryConfigError != null || snapshot.statusText.contains("History abgebrochen") ||
                snapshot.statusText.contains("Keine Antwort"))
        if (completed || failed) {
            autoHistoryFinish = viewModelScope.launch {
                if (completed) {
                    // E6 enrichment can start just after the SQLite history merge.
                    delay(400L)
                    if (state.value.crankLoading) {
                        kotlinx.coroutines.withTimeoutOrNull(7_000L) { state.first { !it.crankLoading } }
                    }
                }
                finishAutoHistorySync(completed)
            }
        }
    }

    private fun finishAutoHistorySync(successful: Boolean) {
        val address = autoHistoryAddress ?: return
        val owned = autoHistoryOwnsConnection
        val wasManual = autoHistoryManual
        if (wasManual) {
            _historyManualSync.value =
                if (successful) HistoryManualSyncPhase.SUCCESS else HistoryManualSyncPhase.ERROR
        }
        autoHistoryAddress = null
        _historySyncSessionActive.value = false
        autoHistoryOwnsConnection = false
        autoHistoryReadStarted = false
        autoHistoryManual = false
        autoHistoryTimer?.cancel()
        autoHistoryTimer = null
        autoHistoryFinish?.cancel()
        autoHistoryFinish = null
        HistorySyncPreferences.completeAttempt(getApplication(), address, successful)
        if (owned && state.value.deviceAddress.equals(address, true)) {
            if (uiVisible && state.value.connected && NotificationSettings.load(getApplication()).insufficientChargingEnabled &&
                settingsPage == SettingsPage.NONE && !state.value.chargeSessionActive) {
                startAlarmProbe(address)
            } else disconnect()
        }
    }

    fun onDeviceInfoOpened() = openSettingsPage(SettingsPage.DEVICE_INFO)
    fun onDeviceInfoClosed() = closeSettingsPage(SettingsPage.DEVICE_INFO)
    fun onBatteryParametersOpened() = openSettingsPage(SettingsPage.BATTERY)
    fun onBatteryParametersClosed() = closeSettingsPage(SettingsPage.BATTERY)

    private fun openSettingsPage(page: SettingsPage) {
        if (alarmProbe?.isActive == true) {
            cancelAlarmProbe()
            settingsConnectionOwned = true
        }
        settingsPage = page
        settingsConnectionAttempted = false
        settingsReadGeneration = null
        settingsConnectionOwned = settingsConnectionOwned || (!state.value.connected && !state.value.connecting)
        if (page == SettingsPage.BATTERY) _batterySaveError.value = null
        startSettingsConnectionIfNeeded()
        refreshSettingsIfNeeded(state.value)
    }

    private fun closeSettingsPage(page: SettingsPage) {
        if (settingsPage != page) return
        settingsPage = SettingsPage.NONE
        settingsReadGeneration = null
        if (page == SettingsPage.BATTERY) cancelBatterySave()
        if (settingsConnectionOwned) disconnect()
        settingsConnectionOwned = false
        settingsConnectionAttempted = false
    }

    private fun startSettingsConnectionIfNeeded() {
        if (!uiVisible || settingsPage == SettingsPage.NONE || settingsConnectionAttempted || preferredAddress == null) return
        if (state.value.connected || state.value.connecting) return
        settingsConnectionAttempted = true
        settingsConnectionOwned = true
        connectPreferred()
    }

    private fun refreshSettingsIfNeeded(snapshot: BatteryMonitorState) {
        if (!uiVisible || settingsPage == SettingsPage.NONE || !snapshot.connected || !snapshot.deviceAddress.equals(preferredAddress, ignoreCase = true)) return
        if (settingsReadGeneration == snapshot.connectionGeneration || _batterySaveInProgress.value) return
        if (snapshot.historyLoading || snapshot.crankLoading || snapshot.chargeSessionActive || snapshot.chargePhase != 0 || snapshot.firmwareLoading || snapshot.batteryConfigLoading) return
        val accepted = when (settingsPage) {
            SettingsPage.DEVICE_INFO -> client.readFirmwareIfNeeded(force = true)
            SettingsPage.BATTERY -> client.readBatteryConfigIfNeeded()
            SettingsPage.NONE -> false
        }
        if (accepted) settingsReadGeneration = snapshot.connectionGeneration
    }

    fun readHistory(maxPoints: Int? = null) = client.readHistory(maxPoints)
    fun readFirmware() = client.readFirmware()
    fun readBatteryConfig() = client.readBatteryConfig()
    fun setBatteryType(type: Int, customType: Int = 1) = client.setBatteryType(type, customType)
    fun saveSocCurve(values: List<Float>) = client.saveSocCurve(values)
    fun readCrankTest() = client.readCrankTest()
    fun prepareChargeTest() = client.prepareChargeTest(preferredAddress, preferredBluetoothName ?: preferredDisplayName)
    fun startChargeTest() = client.startChargeTest()
    fun continueChargeTest() = client.continueChargeTest()
    fun cancelChargeTest() = client.cancelChargeTest()
    fun resetChargeTest() = client.resetChargeTest()

    /** Apply the user's draft in order and report success only after device readback. */
    fun saveBatteryParameters(type: Int, customMode: Int, curve: List<Float>?) {
        if (_batterySaveInProgress.value) return
        val before = state.value
        val address = preferredAddress
        val custom = if (type == 3) customMode else 1
        val values = curve?.toList()
        _batterySaveError.value = null
        if (type !in 1..3 || custom !in 1..2 || (values != null && (type != 3 || custom != 2 || values.size != 11 || values.any { !it.isFinite() || it !in 8f..16f }))) {
            _batterySaveError.value = text("Die Batterieparameter sind ungültig.", "The battery parameters are invalid.")
            return
        }
        if (address == null || !before.connected || !before.deviceAddress.equals(address, true) || !before.batteryConfigFresh || before.batteryConfigLoading || before.firmwareLoading || before.historyLoading || before.crankLoading || before.chargeSessionActive || before.chargePhase != 0) {
            _batterySaveError.value = text("Die aktuellen Batterieparameter müssen zuerst vollständig geladen sein.", "The current battery parameters must finish loading first.")
            return
        }
        val generation = before.connectionGeneration
        _batterySaveInProgress.value = true
        batterySaveJob = viewModelScope.launch {
            try {
                val previousType = before.batteryType
                if (previousType?.matchesSelection(type, custom) != true) {
                    client.setBatteryType(type, custom)
                    val confirmed = awaitBatteryReadback(address, generation)
                    val confirmedType = confirmed.batteryType
                    check(confirmedType?.matchesSelection(type, custom) == true) {
                        text("Das Modul hat den Batterietyp nicht bestätigt.", "The module did not confirm the battery type.")
                    }
                }
                if (values != null && !curvesMatch(state.value.socCurve?.voltages, values)) {
                    client.saveSocCurve(values)
                    val confirmed = awaitBatteryReadback(address, generation)
                    check(curvesMatch(confirmed.socCurve?.voltages, values)) {
                        text("Das Modul hat die Spannungskennlinie nicht bestätigt.", "The module did not confirm the voltage table.")
                    }
                }
                val confirmed = state.value
                check(confirmed.connected && confirmed.connectionGeneration == generation && confirmed.deviceAddress.equals(address, true)) {
                    text("Die Verbindung wurde beim Speichern unterbrochen.", "The connection was interrupted while saving.")
                }
                prefs.edit().putInt(KEY_DEVICE_BATTERY_TYPE, type).apply()
                // Returning to the device list resumes passive reception, including
                // when this editor reused an idle connection opened by another tab.
                if (settingsPage == SettingsPage.BATTERY && autoHistoryAddress == null &&
                    !confirmed.historyLoading && !confirmed.firmwareLoading && !confirmed.crankLoading &&
                    !confirmed.chargeSessionActive && confirmed.chargePhase == 0) {
                    settingsConnectionOwned = true
                }
                _batterySaveCompleted.value += 1L
            } catch (_: TimeoutCancellationException) {
                _batterySaveError.value = text("Das Modul hat die Speicherung nicht rechtzeitig bestätigt. Bitte die angezeigten Werte prüfen.", "The module did not confirm the save in time. Please check the displayed values.")
            } catch (cancelled: CancellationException) {
                _batterySaveError.value = text("Die Speicherung wurde unterbrochen. Beim nächsten Öffnen werden die Modulwerte neu gelesen.", "Saving was interrupted. Module values will be read again when you reopen this screen.")
                throw cancelled
            } catch (failure: IllegalStateException) {
                _batterySaveError.value = failure.message ?: text("Die Speicherung wurde nicht bestätigt.", "Saving was not confirmed.")
            } finally {
                _batterySaveInProgress.value = false
            }
        }
    }

    private suspend fun awaitBatteryReadback(address: String, generation: Long): BatteryMonitorState {
        val result = withTimeout(20_000L) {
            state.first { !it.connected || it.connectionGeneration != generation || !it.deviceAddress.equals(address, true) || !it.batteryConfigLoading }
        }
        check(result.connected && result.connectionGeneration == generation && result.deviceAddress.equals(address, true)) {
            text("Die Verbindung wurde beim Speichern unterbrochen.", "The connection was interrupted while saving.")
        }
        check(result.batteryConfigError == null && result.batteryConfigFresh) {
            result.batteryConfigError ?: text("Das Modul hat die Einstellungen nicht bestätigt.", "The module did not confirm the settings.")
        }
        return result
    }

    private fun curvesMatch(actual: List<Float>?, expected: List<Float>): Boolean =
        actual != null && actual.size == expected.size && actual.zip(expected).all { (a, b) -> (a * 100f).roundToInt() == (b * 100f).roundToInt() }

    private fun isRecentMeasurement(receivedAtMillis: Long): Boolean =
        System.currentTimeMillis() - receivedAtMillis in 0L..30_000L

    private fun cancelBatterySave() {
        batterySaveJob?.cancel()
        batterySaveJob = null
    }

    private fun text(de: String, en: String) = if (isGerman()) de else en

    fun renamePreferredDevice(name: String) {
        val clean = name.trim().take(40)
        val address = preferredAddress ?: return
        if (clean.isEmpty() || clean == preferredDisplayName) return
        prefs.edit().putString(KEY_DEVICE_DISPLAY_NAME, clean).apply()
        _displayName.value = clean
        _knownDevices.value = knownDeviceStore.updateDisplayName(address, clean)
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
        if (_batterySaveInProgress.value) return
        preferredAddress?.let { _knownDevices.value = knownDeviceStore.remove(it) }
        prefs.edit()
            .remove(KEY_DEVICE_ADDRESS)
            .remove(KEY_DEVICE_BT_NAME)
            .remove(KEY_DEVICE_DISPLAY_NAME)
            .remove(KEY_DEVICE_PTYPE)
            .remove(KEY_DEVICE_FIRMWARE)
            .remove(KEY_DEVICE_BATTERY_TYPE)
            .apply()
        settingsPage = SettingsPage.NONE
        client.clearSelectedDevice()
        _displayName.value = preferredDisplayName
        BackgroundBleMonitor.startForKnownDevices(getApplication())
    }

    fun trips(): List<TripRecord> {
        val out = mutableListOf<TripRecord>()
        state.value.storedHistory
            .asSequence()
            .filter { it.eventType == 2 || it.eventType == 3 }
            .groupBy { it.generation }
            .values
            .forEach { generationEvents ->
                var pendingStart: Long? = null
                generationEvents.sortedBy { it.timeMillis }.forEach { point ->
                    if (point.eventType == 2) {
                        pendingStart = point.timeMillis
                    } else if (point.eventType == 3) {
                        val start = pendingStart
                        if (start != null && point.timeMillis >= start) {
                            out += TripRecord(
                                startMillis = start,
                                endMillis = point.timeMillis,
                                durationMinutes = ((point.timeMillis - start) / 60_000L).toInt(),
                            )
                            pendingStart = null
                        }
                    }
                }
            }
        return out.sortedByDescending { it.startMillis }
    }

    fun exportHistoryCsv(uri: Uri): Boolean = runCatching {
        val samples = state.value.storedHistory
        openWriter(uri).use { writer ->
            writer.appendLine("time_ms,device_serial,generation,voltage_v,estimated_soc_pct,soc_curve_fingerprint,start_voltage_v,start_rating,secondary_raw,secondary_v,event_type,event_name,raw_hex,first_seen_ms,last_seen_ms")
            samples.forEach { sample ->
                writer.appendLine(
                    String.format(
                        Locale.US,
                        "%d,%s,%d,%.2f,%s,%s,%s,%s,%d,%.2f,%d,%s,%08X,%d,%d",
                        sample.timeMillis,
                        sample.deviceSerial.orEmpty(),
                        sample.generation,
                        sample.voltage,
                        sample.estimatedSoc?.let { "%.2f".format(Locale.US, it) }.orEmpty(),
                        sample.socCurveFingerprint.orEmpty(),
                        sample.startVoltage?.let { "%.2f".format(Locale.US, it) }.orEmpty(),
                        sample.startRating?.toString().orEmpty(),
                        sample.secondaryRaw,
                        sample.secondaryVoltage,
                        sample.eventType,
                        Bm2Protocol.eventName(sample.eventType).replace(',', ';'),
                        sample.rawValue,
                        sample.firstSeenAtMillis,
                        sample.lastSeenAtMillis,
                    ),
                )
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

    fun exportChargeCsv(uri: Uri): Boolean {
        val snapshot = state.value
        val result = snapshot.chargeTest ?: return false
        val measuredAt = snapshot.chargeTestRecordedAtMillis ?: return false
        val address = preferredAddress ?: return false
        if (!snapshot.deviceAddress.equals(address, ignoreCase = true)) return false
        return runCatching {
            openWriter(uri).use { writer ->
                writer.write(chargeTestCsv(address, measuredAt, result))
            }
        }.isSuccess
    }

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
        if (old.any { it.rawHex == info.rawHex && it.deviceAddress.equals(preferredAddress, ignoreCase = true) }) return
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
        val updated = (listOf(item) + old).groupBy { it.deviceAddress?.uppercase(Locale.ROOT) }.values.flatMap { it.take(5) }.sortedByDescending { it.fetchedAtMillis }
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
        }
    }.getOrDefault(emptyList())

    private fun persistCrankHistory(items: List<StoredCrankTest>) {
        val array = JSONArray()
        items.forEach { item ->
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

    private fun savePreferredDevice(address: String, bluetoothName: String) {
        val oldAddress = preferredAddress
        if (!oldAddress.equals(address, ignoreCase = true)) {
            if (autoHistoryManual && autoHistoryAddress != null) finishAutoHistorySync(false)
            _historyManualSync.value = HistoryManualSyncPhase.IDLE
        }
        val saved = _knownDevices.value.firstOrNull { it.address.equals(address, true) }
        val editor = prefs.edit()
            .putString(KEY_DEVICE_ADDRESS, address)
            .putString(KEY_DEVICE_BT_NAME, bluetoothName)
        if (oldAddress == null || !oldAddress.equals(address, ignoreCase = true)) {
            if (saved?.displayName != null) editor.putString(KEY_DEVICE_DISPLAY_NAME, saved.displayName)
            else editor.remove(KEY_DEVICE_DISPLAY_NAME)
            editor.remove(KEY_DEVICE_PTYPE)
            editor.remove(KEY_DEVICE_FIRMWARE)
            editor.remove(KEY_DEVICE_BATTERY_TYPE)
        }
        editor.apply()
        _displayName.value = preferredDisplayName
        _knownDevices.value = knownDeviceStore.upsertSelected(address, bluetoothName, prefs.getString(KEY_DEVICE_DISPLAY_NAME, null))
        BackgroundBleMonitor.startForKnownDevices(getApplication())
    }

    private fun loadRetainedMeasurement(): de.batterymonitor.app.ble.DisplayMeasurement? = runCatching {
        val address = preferredAddress ?: return@runCatching null
        val json = JSONObject(prefs.getString("last_measurement_" + address.uppercase(Locale.ROOT), null) ?: return@runCatching null)
        de.batterymonitor.app.ble.DisplayMeasurement(json.getDouble("voltage").toFloat(), json.getInt("soc"),
            json.getInt("status"), json.getLong("time"), de.batterymonitor.app.ble.MeasurementSource.ADVERTISEMENT)
    }.getOrNull()

    private fun publishBackgroundSnapshot() {
        val preferred = preferredAddress ?: return
        val snapshot = BackgroundScanReceiver.loadSnapshot(getApplication(), preferred) ?: return
        val adv = snapshot.advertisement
        client.applyBackgroundAdvertisement(snapshot.address, adv, snapshot.receivedAtMillis)
        cachePreferredMetadata(state.value)
    }

    private fun cachePreferredMetadata(snapshot: BatteryMonitorState) {
        val address = preferredAddress ?: return
        val selected = snapshot.deviceAddress.equals(address, ignoreCase = true)
        val adv = snapshot.advertisement.takeIf { snapshot.advertisementAddress.equals(address, ignoreCase = true) }
        val liveFirmware = snapshot.firmware?.version?.takeIf { selected }
        val advFirmware = adv?.firmware?.toLong()?.takeIf { it > 0L }
        val firmware = if (liveFirmware != null && (advFirmware == null || (snapshot.firmwareReceivedAtMillis ?: 0L) >= (snapshot.advertisementReceivedAtMillis ?: 0L))) liveFirmware else advFirmware
        val batteryType = snapshot.latestBatteryType(address)
        val ptype = snapshot.ptype?.takeIf { selected && it.isNotBlank() }
        if ((firmware == null || firmware == preferredFirmware) && (batteryType == null || batteryType == preferredBatteryType) && (ptype == null || ptype == preferredPtype)) return
        val edit = prefs.edit()
        if (firmware != null) edit.putLong(KEY_DEVICE_FIRMWARE, firmware)
        if (batteryType != null) edit.putInt(KEY_DEVICE_BATTERY_TYPE, batteryType)
        if (ptype != null) edit.putString(KEY_DEVICE_PTYPE, ptype)
        edit.apply()
    }

    override fun onCleared() {
        cancelBatterySave()
        backgroundPrefs.unregisterOnSharedPreferenceChangeListener(backgroundListener)
        getApplication<Application>().unregisterReceiver(bluetoothReceiver)
        client.close()
        BackgroundBleMonitor.startForKnownDevices(getApplication())
        super.onCleared()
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
