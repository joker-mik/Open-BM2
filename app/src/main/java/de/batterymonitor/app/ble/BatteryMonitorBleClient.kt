package de.batterymonitor.app.ble

import android.Manifest
import de.batterymonitor.app.ParkingLocation
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import de.batterymonitor.app.BroadcastDebug
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import de.batterymonitor.app.HistoryStore
import de.batterymonitor.app.historyDownloadCount
import de.batterymonitor.app.HistoryPrefixMismatch
import de.batterymonitor.app.historyOemAnchorMillis
import de.batterymonitor.app.historySocCurveForBatteryType
import de.batterymonitor.app.HistorySyncMode
import de.batterymonitor.app.CrankStore
import de.batterymonitor.app.background.BackgroundScanReceiver
import de.batterymonitor.app.background.CrankAutoReadPreferences
import de.batterymonitor.app.background.ChargeAlarmLog
import de.batterymonitor.app.background.BackgroundAlertEvaluator
import de.batterymonitor.app.background.HistorySyncPreferences
import de.batterymonitor.app.StoredHistoryPoint
import de.batterymonitor.app.protocol.BatteryTypeInfo
import de.batterymonitor.app.protocol.Bm2Protocol
import de.batterymonitor.app.protocol.ChargeTestInfo
import de.batterymonitor.app.protocol.CrankTestInfo
import de.batterymonitor.app.protocol.FirmwareInfo
import de.batterymonitor.app.protocol.HistorySample
import de.batterymonitor.app.protocol.LiveData
import de.batterymonitor.app.protocol.ReAdvertisement
import de.batterymonitor.app.protocol.ReAdvertising
import de.batterymonitor.app.protocol.SocCurveInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import kotlin.math.roundToInt

data class BatteryMonitorState(
    val scanning: Boolean = false,
    // Only a user-initiated all-device discovery scan, not passive selected-device monitoring.
    val discoveryScanning: Boolean = false,
    // Addresses seen by the latest explicit discovery, retained after it finishes.
    val discoveredDeviceAddresses: Set<String> = emptySet(),
    val connecting: Boolean = false,
    val connected: Boolean = false,
    val deviceName: String? = null,
    val deviceAddress: String? = null,
    val devices: List<ScanDevice> = emptyList(),
    val scanResultCount: Int = 0,
    val scanBm2Count: Int = 0,
    val disconnectedAtByAddress: Map<String, Long> = emptyMap(),
    val deviceLastSeenAtMillis: Map<String, Long> = emptyMap(),
    val deviceAdvertisementReceivedAtMillis: Map<String, Long> = emptyMap(),
    val lastSeenAtMillis: Long? = null,
    val bluetoothAvailable: Boolean = false,
    val blePermissionGranted: Boolean = false,
    val advertisement: ReAdvertisement? = null,
    val advertisementAddress: String? = null,
    val advertisementReceivedAtMillis: Long? = null,
    val live: LiveData? = null,
    val liveReceivedAtMillis: Long? = null,
    val liveGeneration: Long? = null,
    val firmware: FirmwareInfo? = null,
    val firmwareReceivedAtMillis: Long? = null,
    val firmwareLoading: Boolean = false,
    val firmwareFresh: Boolean = false,
    val firmwareError: String? = null,
    val connectionGeneration: Long = 0L,
    val ptype: String? = null,
    val batteryType: BatteryTypeInfo? = null,
    val batteryTypeReceivedAtMillis: Long? = null,
    val socCurve: SocCurveInfo? = null,
    val socCurveReceivedAtMillis: Long? = null,
    val batteryConfigLoading: Boolean = false,
    val batteryConfigFresh: Boolean = false,
    val batteryConfigError: String? = null,
    val batteryConfigStatus: String = "Noch nicht gelesen",
    val historyCount: Int? = null,
    val history: List<HistorySample> = emptyList(),
    val storedHistory: List<StoredHistoryPoint> = emptyList(),
    val historyLoading: Boolean = false,
    val historyRequestedCount: Int? = null,
    val historyReceivedBytes: Int = 0,
    val historyRawBytes: Int = 0,
    val historyLastUpdatedMillis: Long? = null,
    // Advance only after a successful device read is committed, never on a cache reload.
    val historyResultRevision: Long = 0L,
    // Preserve the source of a committed E3/E7 result across GATT teardown.
    val historyResultConnectionGeneration: Long? = null,
    val historyFromCache: Boolean = false,
    val crankTest: CrankTestInfo? = null,
    // Identical E6 data may be read again; rawHex is not a completion token.
    val crankResultRevision: Long = 0L,
    // Preserve the source GATT session when the BM2 disconnects immediately
    // after delivering the last E6 notification.
    val crankResultConnectionGeneration: Long? = null,
    // A confirmed empty E6 read is not a new curve or a transport failure.
    val crankEmptyResultRevision: Long = 0L,
    val crankEmptyResultConnectionGeneration: Long? = null,
    val crankLoading: Boolean = false,
    val crankReceivedBytes: Int = 0,
    val crankStageText: String = "Bereit",
    val crankFailureDetail: String? = null,
    val crankEstimatedAgeSeconds: Float? = null,
    val chargeTest: ChargeTestInfo? = null,
    val chargeTestRecordedAtMillis: Long? = null,
    val chargeSessionActive: Boolean = false,
    val chargeSessionConnectedAtMillis: Long? = null,
    val chargeError: String? = null,
    // 0=bereit/Ergebnis, 1=E1 wartet auf ACK, 2=E1 fertig/wartet auf Benutzer, 3=E2 Messung
    val chargePhase: Int = 0,
    val chargeStage2StartedAtMillis: Long? = null,
    val chargeStatusText: String = "Bereit",
    val statusText: String = "Bereit",
)

class BatteryMonitorBleClient(private val context: Context) {
    private val manager = context.getSystemService(BluetoothManager::class.java)
    private val adapter: BluetoothAdapter? get() = manager?.adapter
    private val handler = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val historyStore = HistoryStore(context)

    private val _state = MutableStateFlow(BatteryMonitorState())
    val state: StateFlow<BatteryMonitorState> = _state.asStateFlow()

    private var gatt: BluetoothGatt? = null
    private var identifyPtypeOnly = false
    private var writeCharacteristic: BluetoothGattCharacteristic? = null
    private var notifyCharacteristic: BluetoothGattCharacteristic? = null
    private var scanTargetAddress: String? = null
    private var scanKnownAddresses: Set<String> = emptySet()
    private var discoveryScanGeneration = 0
    private val discoverySeenAddresses = linkedSetOf<String>()
    private var historyMode = false
    private var historyRequestStartedElapsedNanos: Long? = null
    private var historyRequestConnectionGeneration: Long? = null
    private var historyEstimatedAnchorMillis: Long? = null
    private var pendingHistoryRequest: Int? = null
    private var historyCountRequestGeneration = 0L
    private var historyCountRequestedElapsedNanos: Long? = null
    private var historyCoverageAtMillis: Long = 0L
    private var pendingHistoryAfterBatteryConfig: Int? = null
    private var enrichHistoryStartDetails = true
    private val historyBuffer = HistoryBuffer()
    private var crankTransfer: CrankTransfer? = null
    private val crankMode: Boolean get() = crankTransfer != null
    private var crankTimeout: Runnable? = null
    private var crankPendingRevision: Long? = null
    private var crankForHistoryEnrichment = false
    private var historyStatusBeforeCrankEnrichment: String? = null
    private var socCurvePart1: ByteArray? = null
    private var socCurvePart2: ByteArray? = null
    private var batteryConfigGeneration = 0L
    private var batteryConfigStartedElapsedNanos: Long? = null
    private var firmwareRequestGeneration = 0L
    private var firmwareRequestStartedElapsedNanos: Long? = null
    private var retriedBatteryTypeRead = false
    private var expectedBatteryType: Pair<Int, Int>? = null
    private var expectedSocCurve: List<Float>? = null
    private var awaitingBatteryReadback = false
    private var awaitingCurveReadback = false
    private var deviceInfoReadPending = false
    private var awaitingInfoHistoryCount = false
    private var chargeGeneration = 0L
    private var chargeSessionOwnsGatt = false

    init {
        val userPrefs = context.getSharedPreferences(USER_PREFS_NAME, Context.MODE_PRIVATE)
        userPrefs.getString(KEY_PREFERRED_DEVICE_ADDRESS, null)?.let { address ->
            _state.value = _state.value.forDevice(address, userPrefs.getString("preferred_device_bt_name", null))
            loadCachedDeviceData(address)
        }
        refreshBluetoothAvailability()
        loadPersistentHistory()
    }

    private var scanCallback: ScanCallback? = null

    private fun newScanCallback(generation: Int) = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handler.post { if (generation == discoveryScanGeneration) receiveScan(result) }
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            val batch = results.toList()
            handler.post { if (generation == discoveryScanGeneration) batch.forEach(::receiveScan) }
        }

        override fun onScanFailed(errorCode: Int) {
            handler.post {
                if (generation == discoveryScanGeneration) {
                    _state.value = _state.value.copy(scanning = false, discoveryScanning = false, statusText = "Scanfehler: $errorCode")
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun receiveScan(result: ScanResult) {
        val old = _state.value
        if (!old.scanning) return

        val device = result.device
        val raw = result.scanRecord?.bytes
        val advertisedName = result.scanRecord?.deviceName
        val systemName = runCatching { device.name }.getOrNull()
        val rawName = advertisedName ?: systemName
        val exactKnownName = rawName?.let { name ->
            ACCEPTED_NAMES.any { it.equals(name, ignoreCase = true) }
        } == true
        val matchesTarget = scanTargetAddress != null && device.address.equals(scanTargetAddress, ignoreCase = true)
        // Bei der expliziten Gerätesuche nur die drei aus der Original-App bekannten
        // BLE-Namen zulassen. Beim bereits ausgewählten Gerät reicht die gespeicherte MAC.
        val isBm2 = if (scanTargetAddress == null) exactKnownName else matchesTarget || scanKnownAddresses.any { it.equals(device.address, ignoreCase = true) }
        if (isBm2 && scanTargetAddress == null) {
            discoverySeenAddresses += device.address.uppercase()
        }
        val selectedAddress = context.getSharedPreferences(USER_PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PREFERRED_DEVICE_ADDRESS, null)
        // A manufacturer frame can arrive without a scan-response name.
        // Discovery still filters new devices by name. A known monitor's
        // selected address is sufficient for its decoded measurements.
        val selected = selectedAddress.equals(device.address, ignoreCase = true)
        val elapsed = SystemClock.elapsedRealtimeNanos()
        val receivedAt = scanObservationTimeMillis(result.timestampNanos, elapsed, System.currentTimeMillis())
        var startOnly = false
        val adv = raw?.let { packet ->
            ReAdvertising.parse(packet, device.address) { register ->
                if (selected && result.timestampNanos in 1L..elapsed) {
                    startOnly = true
                    BackgroundScanReceiver.storeStartOnly(context, device.address, register, receivedAt, result.timestampNanos)
                }
            }
        }
        if (selected && raw != null) BroadcastDebug.record(device.address, raw, receivedAt, result.timestampNanos,
            result.rssi, "Scan", if (adv != null) "OK" else if (startOnly) "Start only" else "Rejected / no BM2")
        val acceptedAdv = adv?.takeIf { matchesTarget || selected }
        val displayName = rawName?.takeIf { it.isNotBlank() }
            ?: if (isBm2) "BM2" else "Unbenanntes BLE-Gerät"
        val existing = old.devices.firstOrNull { it.address.equals(device.address, ignoreCase = true) }
        // Stabilize discovery cards: once a valid BM2 advertisement has been
        // decoded for this address, keep it if a later scan result contains only
        // the name (or an undecodable packet). This prevents the card from
        // flickering between "battery type known" and "unknown".
        if (acceptedAdv != null && device.address.equals(selectedAddress, true)) {
            ParkingLocation.onSample(context, device.address, acceptedAdv.status, receivedAt)
            // Do not depend on the ViewModel's conflated StateFlow collector:
            // a real foreground scan result must reach the same alert policy
            // as PendingIntent/background and connected F5 observations.
            BackgroundAlertEvaluator.evaluateBroadcast(context, acceptedAdv.voltage, acceptedAdv.soc,
                acceptedAdv.status, acceptedAdv.savedCrankVoltage, acceptedAdv.crankStatus, receivedAt)
        }
        val addressKey = device.address.uppercase(java.util.Locale.ROOT)
        val lastAdvertisementAt = old.deviceAdvertisementReceivedAtMillis[addressKey] ?: 0L
        val stableAdv = if (adv != null && receivedAt > lastAdvertisementAt) adv else existing?.advertisement ?: adv
        val stableName = displayName.takeIf { it.isNotBlank() } ?: existing?.name ?: "BM2"
        val candidate = ScanDevice(stableName, device.address, device, stableAdv,
            if (adv != null && receivedAt > lastAdvertisementAt) receivedAt else existing?.advertisementReceivedAtMillis)

        val withoutSame = old.devices.filterNot { it.address.equals(device.address, ignoreCase = true) }
        val merged = if (isBm2) (listOf(candidate) + withoutSame).take(MAX_SCAN_DEVICES) else old.devices
        val resultCount = old.scanResultCount + 1
        val bm2Count = old.scanBm2Count + if (isBm2) 1 else 0

        val status = when {
            acceptedAdv != null -> "Broadcast vom gespeicherten BM2 empfangen"
            scanTargetAddress != null -> "BLE-Empfang $resultCount · warte auf gespeicherten BM2"
            isBm2 -> "BM2 gefunden · BLE-Pakete $resultCount"
            else -> "BLE-Empfang $resultCount · BM2 noch nicht eindeutig erkannt"
        }

        val lastSeen = if (isBm2) old.deviceLastSeenAtMillis + (addressKey to maxOf(old.deviceLastSeenAtMillis[addressKey] ?: 0L, receivedAt)) else old.deviceLastSeenAtMillis
        val advertisementTimes = if (isBm2 && adv != null && receivedAt > lastAdvertisementAt) old.deviceAdvertisementReceivedAtMillis + (addressKey to receivedAt) else old.deviceAdvertisementReceivedAtMillis
        val withSample = if (acceptedAdv != null) old.withAdvertisement(device.address, acceptedAdv, receivedAt) else old
        _state.value = withSample.copy(
            devices = merged,
            discoveredDeviceAddresses = if (isBm2 && old.discoveryScanning) old.discoveredDeviceAddresses + addressKey else old.discoveredDeviceAddresses,
            scanResultCount = resultCount,
            scanBm2Count = bm2Count,
            deviceLastSeenAtMillis = lastSeen.filterKeys { key -> merged.any { it.address.equals(key, true) } },
            deviceAdvertisementReceivedAtMillis = advertisementTimes.filterKeys { key -> merged.any { it.address.equals(key, true) } },
            lastSeenAtMillis = if (matchesTarget || selectedAddress?.equals(device.address, true) == true) maxOf(old.lastSeenAtMillis ?: 0L, receivedAt) else withSample.lastSeenAtMillis,
            statusText = status,
        )
        // Save directly from the scan callback. A conflated UI collector can
        // skip a frame and cannot recover its original monotonic timestamp.
        if (selected && acceptedAdv != null && withSample !== old) {
            BackgroundScanReceiver.storeSnapshot(context, device.address, acceptedAdv, receivedAt,
                result.timestampNanos.takeIf { it in 1L..SystemClock.elapsedRealtimeNanos() })
        }
    }

    @SuppressLint("MissingPermission")
    fun startScan(preferredAddress: String? = null, force: Boolean = false, knownAddresses: List<String> = emptyList()) {
        if (_state.value.connected || _state.value.connecting) {
            _state.value = _state.value.copy(statusText = "GATT aktiv · BM2 sendet währenddessen keinen Broadcast")
            return
        }
        refreshBluetoothAvailability()
        if (!_state.value.blePermissionGranted) {
            _state.value = _state.value.copy(statusText = "Bluetooth-Berechtigung fehlt")
            return
        }
        val bt = adapter
        if (bt == null || !runCatching { bt.isEnabled }.getOrDefault(false)) {
            _state.value = _state.value.copy(scanning = false, discoveryScanning = false, statusText = "Bluetooth ist ausgeschaltet")
            return
        }
        val scanner = runCatching { bt.bluetoothLeScanner }.getOrNull() ?: run {
            _state.value = _state.value.copy(statusText = "Bluetooth-LE-Scanner ist nicht verfügbar")
            return
        }
        if (preferredAddress != null && !BluetoothAdapter.checkBluetoothAddress(preferredAddress.uppercase(java.util.Locale.ROOT))) {
            _state.value = _state.value.copy(statusText = "Gespeicherte Bluetooth-Adresse ist ungültig")
            return
        }
        val targets = (knownAddresses + listOfNotNull(preferredAddress)).map { it.uppercase(java.util.Locale.ROOT) }
            .filter { BluetoothAdapter.checkBluetoothAddress(it) }.toSet()
        if (!force && _state.value.scanning && scanTargetAddress.equals(preferredAddress, ignoreCase = true) && scanKnownAddresses == targets) return
        stopScan()
        scanTargetAddress = preferredAddress
        scanKnownAddresses = targets
        val scanGeneration = ++discoveryScanGeneration
        if (preferredAddress == null) discoverySeenAddresses.clear()
        val old = preferredAddress?.let { _state.value.forDevice(it) } ?: _state.value
        _state.value = old.copy(
            scanning = true,
            discoveryScanning = preferredAddress == null,
            discoveredDeviceAddresses = if (preferredAddress == null) emptySet() else old.discoveredDeviceAddresses,
            // Do not blank the previous discovery result while a refresh is in
            // progress. The OEM app keeps the last card visible until the refresh
            // has conclusively finished.
            devices = old.devices,
            scanResultCount = 0,
            scanBm2Count = 0,
            statusText = if (preferredAddress == null) "Suche nach BM2 …" else "Warte auf Broadcast des gespeicherten BM2 …",
        )
        if (preferredAddress != null) loadCachedDeviceData(preferredAddress)
        val filters = if (preferredAddress != null) {
            targets.map { android.bluetooth.le.ScanFilter.Builder().setDeviceAddress(it).build() }
        } else {
            // Wie die OEM-App: breit scannen und erst im Callback exakt nach
            // Battery Monitor / ZX-1689 / Li Battery Monitor filtern.
            emptyList()
        }
        val settings = ScanSettings.Builder()
            // Foreground scans are deliberately low-latency. The BM2 advertises
            // considerably faster than Android's power-saving scan cadence, so
            // BALANCED/LOW_POWER made voltage changes appear tens of seconds late.
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
            .setReportDelay(0L)
            .build()
        val callback = newScanCallback(scanGeneration)
        scanCallback = callback
        runCatching {
            scanner.startScan(filters, settings, callback)
        }.onFailure { error ->
            _state.value = _state.value.copy(scanning = false, discoveryScanning = false, statusText = "Scan konnte nicht gestartet werden: ${error.message ?: error.javaClass.simpleName}")
            return
        }

        handler.postDelayed({
            val current = _state.value
            if (discoveryScanGeneration == scanGeneration && current.scanning && current.scanResultCount == 0) {
                _state.value = current.copy(
                    statusText = "Noch kein BLE-Paket empfangen · Bluetooth/Nearby/Standort prüfen",
                )
            }
        }, SCAN_DIAGNOSTIC_DELAY_MS)
        if (preferredAddress == null) {
            handler.postDelayed({
                val current = _state.value
                if (
                    current.scanning &&
                    scanTargetAddress == null &&
                    discoveryScanGeneration == scanGeneration
                ) {
                    val seen = discoverySeenAddresses.toSet()
                    val foundThisRefresh = current.devices.filter {
                        it.address.uppercase() in seen
                    }
                    stopScan()
                    _state.value = _state.value.copy(
                        devices = foundThisRefresh,
                        statusText = if (foundThisRefresh.isEmpty()) {
                            "Keine unterstützten BM2 gefunden"
                        } else {
                            "${foundThisRefresh.size} unterstützte BM2 gefunden"
                        },
                    )
                }
            }, DISCOVERY_SCAN_TIMEOUT_MS)
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        val callback = scanCallback
        scanCallback = null
        discoveryScanGeneration += 1
        if (callback != null && hasBlePermissions()) runCatching { adapter?.bluetoothLeScanner?.stopScan(callback) }
        _state.value = _state.value.copy(scanning = false, discoveryScanning = false)
    }

    @SuppressLint("MissingPermission")
    fun identifyPtype(device: ScanDevice) {
        refreshBluetoothAvailability()
        if (!_state.value.blePermissionGranted || !_state.value.bluetoothAvailable) return
        stopScan()
        closeGatt()
        identifyPtypeOnly = true
        _state.value = _state.value.forDevice(device.address, device.name).copy(
            scanning = false,
            connecting = true,
            connected = false,
            deviceName = device.name,
            deviceAddress = device.address,
            statusText = "Ermittle Gerätetyp …",
        )
        openGatt(device.device)
    }

    @SuppressLint("MissingPermission")
    fun connect(device: ScanDevice) {
        refreshBluetoothAvailability()
        if (!_state.value.blePermissionGranted || !_state.value.bluetoothAvailable) return
        if ((_state.value.connected || _state.value.connecting) && _state.value.deviceAddress.equals(device.address, true)) return
        // Keep the selected device's filtered scan alive during the GATT handover.
        if (!scanTargetAddress.equals(device.address, ignoreCase = true)) stopScan()
        closeGatt()
        identifyPtypeOnly = false
        val historyBelongsToDevice = prefs.getString(KEY_HISTORY_ADDRESS, null)?.equals(device.address, ignoreCase = true) == true
        val old = _state.value.forDevice(device.address, device.name)
        _state.value = old.copy(
            connecting = true,
            connected = false,
            deviceName = device.name,
            deviceAddress = device.address,
            firmwareFresh = false,
            firmwareError = null,
            batteryConfigFresh = false,
            batteryConfigError = null,
            historyCount = null,
            history = if (historyBelongsToDevice) old.history else emptyList(),
            storedHistory = if (historyBelongsToDevice) old.storedHistory else emptyList(),
            historyRequestedCount = null,
            historyReceivedBytes = if (historyBelongsToDevice) old.historyReceivedBytes else 0,
            historyRawBytes = if (historyBelongsToDevice) old.historyRawBytes else 0,
            historyLastUpdatedMillis = if (historyBelongsToDevice) old.historyLastUpdatedMillis else null,
            historyFromCache = historyBelongsToDevice && old.historyFromCache,
            statusText = "Verbinde …",
        )
        loadCachedDeviceData(device.address)
        loadPersistentHistory(device.address)
        openGatt(device.device)
    }

    @SuppressLint("MissingPermission")
    fun connectAddress(address: String, name: String) {
        val device = runCatching { adapter?.getRemoteDevice(address) }.getOrNull() ?: run {
            _state.value = _state.value.copy(statusText = "Gespeichertes Gerät ist nicht verfügbar")
            return
        }
        connect(ScanDevice(name, address, device))
    }

    fun selectPassiveDevice(address: String, name: String, adv: ReAdvertisement? = null, receivedAtMillis: Long? = null) {
        stopScan()
        closeGatt()
        val historyBelongsToDevice = prefs.getString(KEY_HISTORY_ADDRESS, null)
            ?.equals(address, ignoreCase = true) == true
        val old = _state.value.forDevice(address, name)
        _state.value = old.copy(
            scanning = false,
            connecting = false,
            connected = false,
            deviceName = name,
            deviceAddress = address,
            batteryConfigLoading = false,
            historyCount = null,
            history = if (historyBelongsToDevice) old.history else emptyList(),
            storedHistory = if (historyBelongsToDevice) old.storedHistory else emptyList(),
            historyRequestedCount = null,
            historyReceivedBytes = if (historyBelongsToDevice) old.historyReceivedBytes else 0,
            historyRawBytes = if (historyBelongsToDevice) old.historyRawBytes else 0,
            historyLastUpdatedMillis = if (historyBelongsToDevice) old.historyLastUpdatedMillis else null,
            historyFromCache = historyBelongsToDevice && old.historyFromCache,
            chargePhase = 0,
            chargeStage2StartedAtMillis = null,
            statusText = if (adv != null) "Broadcast empfangen" else "Gerät ausgewählt · warte auf Broadcast",
        )
        loadCachedDeviceData(address)
        loadPersistentHistory(address)
        if (adv != null && receivedAtMillis != null) _state.value = _state.value.withAdvertisement(address, adv, receivedAtMillis)
    }

    fun applyBackgroundAdvertisement(address: String, adv: ReAdvertisement, receivedAtMillis: Long) {
        val current = _state.value
        val updated = current.withAdvertisement(address, adv, receivedAtMillis)
        if (updated != current) _state.value = updated.copy(
            statusText = if (current.connected || current.connecting) current.statusText else "Broadcast empfangen",
        )
    }

    fun readFirmware(): Boolean {
        if (!canStartOperation()) return false
        val request = ++firmwareRequestGeneration
        firmwareRequestStartedElapsedNanos = SystemClock.elapsedRealtimeNanos()
        val connection = _state.value.connectionGeneration
        deviceInfoReadPending = true
        awaitingInfoHistoryCount = false
        _state.value = _state.value.copy(firmwareLoading = true, firmwareFresh = false, firmwareError = null)
        if (!send(Bm2Protocol.cmdVersion)) {
            failFirmware("Geräteinformationen konnten nicht angefordert werden")
            return false
        }
        handler.postDelayed({
            if (_state.value.connectionGeneration == connection && firmwareRequestGeneration == request && _state.value.firmwareLoading) {
                failFirmware("Keine vollständige Antwort auf die Geräteabfrage")
            }
        }, SETTINGS_TIMEOUT_MS)
        return true
    }

    fun readFirmwareIfNeeded(force: Boolean = false): Boolean {
        val current = _state.value
        if ((!force && current.firmwareFresh && current.firmware != null && current.historyCount != null) || current.firmwareLoading) return true
        if (!canStartOperation()) return false
        readFirmware()
        // An accepted attempt can fail synchronously while sending. Its error
        // is a completed outcome, not a reason for an automatic retry loop.
        return true
    }

    fun readBatteryConfig() {
        if (!canStartOperation()) return
        beginBatteryConfig("Lese E8 Batterietyp …")
        awaitingBatteryReadback = true
        if (!send(Bm2Protocol.cmdBatteryType)) failBatteryConfig("Batterieparameter konnten nicht angefordert werden")
    }

    fun readBatteryConfigIfNeeded(): Boolean {
        val current = _state.value
        if ((current.batteryConfigFresh && current.batteryType != null && current.socCurve?.voltages?.size == 11) || current.batteryConfigLoading) return true
        if (!canStartOperation()) return false
        readBatteryConfig()
        return true
    }

    fun setBatteryType(type: Int, customType: Int = 1) {
        if (!canStartOperation()) return
        if (type !in 1..3 || customType !in 1..2) return
        val normalizedCustom = if (type == 3) customType else 1
        beginBatteryConfig("Schreibe E8 Batterietyp …")
        expectedBatteryType = type to normalizedCustom
        val operation = batteryConfigGeneration
        if (!send(Bm2Protocol.batteryTypeWrite(type, normalizedCustom))) {
            failBatteryConfig("Batterietyp konnte nicht geschrieben werden")
            return
        }
        handler.postDelayed({
            if (_state.value.connected && operation == batteryConfigGeneration && _state.value.batteryConfigLoading) {
                awaitingBatteryReadback = true
                if (!send(Bm2Protocol.cmdBatteryType)) failBatteryConfig("Batterietyp konnte nicht zurückgelesen werden")
            }
        }, BATTERY_WRITE_READBACK_DELAY_MS)
    }

    fun saveSocCurve(values: List<Float>) {
        if (!canStartOperation() || values.size != 11 || values.any { !it.isFinite() || it !in 8f..16f }) return
        beginBatteryConfig("Schreibe 11 E9 Kennlinienpunkte …")
        expectedSocCurve = values.toList()
        val operation = batteryConfigGeneration
        values.forEachIndexed { displayIndex, voltage ->
            val socPercent = 100 - displayIndex * 10
            handler.postDelayed({
                if (_state.value.connected && operation == batteryConfigGeneration && _state.value.batteryConfigLoading) {
                    if (!send(Bm2Protocol.socCurveWritePoint(socPercent, voltage))) failBatteryConfig("Kennlinienpunkt konnte nicht geschrieben werden")
                }
            }, displayIndex * SOC_WRITE_SPACING_MS)
        }
        handler.postDelayed({
            if (_state.value.connected && operation == batteryConfigGeneration && _state.value.batteryConfigLoading) {
                awaitingCurveReadback = true
                _state.value = _state.value.copy(batteryConfigStatus = "Kennlinie geschrieben · lese E9 zurück …")
                if (!send(Bm2Protocol.cmdSocCurve)) failBatteryConfig("Kennlinie konnte nicht zurückgelesen werden")
            }
        }, values.size * SOC_WRITE_SPACING_MS + BATTERY_WRITE_READBACK_DELAY_MS)
    }

    private fun beginBatteryConfig(status: String) {
        batteryConfigStartedElapsedNanos = SystemClock.elapsedRealtimeNanos()
        retriedBatteryTypeRead = false
        socCurvePart1 = null
        socCurvePart2 = null
        expectedBatteryType = null
        expectedSocCurve = null
        awaitingBatteryReadback = false
        awaitingCurveReadback = false
        val operation = ++batteryConfigGeneration
        val connection = _state.value.connectionGeneration
        _state.value = _state.value.copy(batteryConfigLoading = true, batteryConfigFresh = false, batteryConfigError = null, batteryConfigStatus = status)
        handler.postDelayed({
            if (_state.value.connectionGeneration == connection && batteryConfigGeneration == operation && _state.value.batteryConfigLoading) {
                failBatteryConfig("Keine vollständige Antwort auf die Batterieparameter-Abfrage")
            }
        }, SETTINGS_TIMEOUT_MS)
    }

    private fun failBatteryConfig(message: String) {
        val historyWasPending = pendingHistoryAfterBatteryConfig != null
        pendingHistoryAfterBatteryConfig = null
        if (historyWasPending) enrichHistoryStartDetails = true
        batteryConfigGeneration += 1
        batteryConfigStartedElapsedNanos = null
        awaitingBatteryReadback = false
        awaitingCurveReadback = false
        expectedBatteryType = null
        expectedSocCurve = null
        _state.value = _state.value.copy(
            batteryConfigLoading = false,
            batteryConfigFresh = false,
            batteryConfigError = message,
            batteryConfigStatus = message,
            historyLoading = if (historyWasPending) false else _state.value.historyLoading,
            statusText = if (historyWasPending) "History abgebrochen: $message" else _state.value.statusText,
        )
    }

    private fun failFirmware(message: String) {
        deviceInfoReadPending = false
        awaitingInfoHistoryCount = false
        firmwareRequestGeneration += 1
        firmwareRequestStartedElapsedNanos = null
        historyCountRequestedElapsedNanos = null
        historyCountRequestGeneration += 1
        _state.value = _state.value.copy(firmwareLoading = false, firmwareFresh = false, firmwareError = message)
    }

    fun readHistory(maxPoints: Int? = null, enrichStartDetails: Boolean = true): Boolean {
        if (!canStartOperation()) return false

        // Read E8/E9 before E7/E3. E8 selects the built-in lead-acid/AGM
        // estimate curve; E9 returns the saved custom table for type 3.
        pendingHistoryAfterBatteryConfig = maxPoints ?: ALL_HISTORY
        enrichHistoryStartDetails = enrichStartDetails
        historyRequestStartedElapsedNanos = null
        historyRequestConnectionGeneration = null
        historyEstimatedAnchorMillis = null
        runCatching { gatt?.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) }
        beginBatteryConfig("Lese E8/E9 für History-SOC …")
        awaitingBatteryReadback = true
        _state.value = _state.value.copy(
            historyLoading = true, historyRequestedCount = null, historyReceivedBytes = 0,
            statusText = "Lese Batteriekennlinie für History-SOC …",
        )
        if (!send(Bm2Protocol.cmdBatteryType)) {
            failBatteryConfig("Batteriekennlinie konnte nicht angefordert werden")
            return false
        }
        return true
    }

    private fun startHistoryCountRequest(requested: Int) {
        pendingHistoryRequest = requested
        val connection = _state.value.connectionGeneration
        val request = ++historyCountRequestGeneration
        // E7 fixes the requested population of history slots. Do not clear a
        // charging edge observed after this point when the E3 commit finishes.
        historyCoverageAtMillis = System.currentTimeMillis()
        historyCountRequestedElapsedNanos = SystemClock.elapsedRealtimeNanos()
        _state.value = _state.value.copy(historyCount = null, statusText = "Lese History-Anzahl …")
        if (!send(Bm2Protocol.cmdHistoryCount)) {
            pendingHistoryRequest = null
            historyCountRequestedElapsedNanos = null
            historyCountRequestGeneration += 1
            enrichHistoryStartDetails = true
            _state.value = _state.value.copy(historyLoading = false, statusText = "History-Anzahl konnte nicht angefordert werden")
            return
        }
        handler.postDelayed({
            if (_state.value.connectionGeneration == connection && historyCountRequestGeneration == request && pendingHistoryRequest != null) {
                pendingHistoryRequest = null
                historyCountRequestedElapsedNanos = null
                historyCountRequestGeneration += 1
                enrichHistoryStartDetails = true
                _state.value = _state.value.copy(historyLoading = false, statusText = "Keine Antwort auf die History-Anzahl")
            }
        }, SETTINGS_TIMEOUT_MS)
    }

    private fun resumePendingHistoryAfterBatteryConfig() {
        val requested = pendingHistoryAfterBatteryConfig ?: return
        val current = _state.value
        val curve = current.socCurve?.voltages
        if (!current.batteryConfigFresh || curve == null || curve.size != 11 || current.socCurveReceivedAtMillis == null) {
            failBatteryConfig("E9-Kennlinie ist nicht vollständig")
            return
        }
        pendingHistoryAfterBatteryConfig = null
        startHistoryCountRequest(requested)
    }

    fun clearCrankFailure() {
        _state.value = _state.value.copy(crankFailureDetail = null)
    }

    fun readCrankTest(enrichHistory: Boolean = false, automatic: Boolean = false, allowWithoutPending: Boolean = false): Boolean {
        if (!canStartOperation()) return false
        if (automatic && HistorySyncPreferences.configuration(context).mode == HistorySyncMode.NEVER) return false
        val address = _state.value.deviceAddress ?: return false
        crankPendingRevision = CrankAutoReadPreferences.beginRead(context, address)
        if (automatic && !allowWithoutPending && crankPendingRevision == null) return false
        crankForHistoryEnrichment = enrichHistory
        historyStatusBeforeCrankEnrichment = if (enrichHistory) _state.value.statusText else null
        // Timestamp immediately before the write, without an intervening state
        // publication. Android callbacks are posted back to this same looper.
        val transfer = CrankTransfer(_state.value.connectionGeneration, SystemClock.elapsedRealtimeNanos())
        crankTransfer = transfer
        if (!send(Bm2Protocol.cmdCrankTest)) {
            abortCrank("Startvorgang konnte nicht angefordert werden")
            return false
        }
        // Keep the last confirmed curve visible. Only a new complete response
        // advances crankResultRevision, so it cannot make this read succeed.
        _state.value = _state.value.copy(crankLoading = true, crankReceivedBytes = 0, crankStageText = "Anfrage gesendet", crankFailureDetail = null, statusText = "Lese letzten Startvorgang …")
        if (crankTransfer === transfer) scheduleCrankTimeout(transfer)
        return true
    }

    private fun scheduleCrankTimeout(transfer: CrankTransfer) {
        crankTimeout?.let(handler::removeCallbacks)
        val timeout = Runnable {
            // A timer belonging to an older read must never abort a new one.
            if (crankTransfer !== transfer) return@Runnable
            val now = SystemClock.elapsedRealtimeNanos()
            when (val outcome = transfer.deadlineUpdate(now)) {
                is CrankTransfer.Update.Complete -> finishCrank(transfer, outcome)
                is CrankTransfer.Update.Failed -> abortCrank(outcome.message)
                CrankTransfer.Update.Empty -> finishCrankWithoutNewData(0)
                else -> scheduleCrankTimeout(transfer)
            }
        }
        crankTimeout = timeout
        handler.postDelayed(timeout, transfer.remainingMillis(SystemClock.elapsedRealtimeNanos()).coerceAtLeast(1L))
    }

    private fun clearCrankTransfer() {
        crankTimeout?.let(handler::removeCallbacks)
        crankTimeout = null
        crankTransfer?.cancel()
        crankTransfer = null
        crankPendingRevision = null
    }

    /**
     * A charge test owns a short-lived GATT connection only if it opened one.
     * Existing manual connections remain untouched when the test finishes.
     */
    fun prepareChargeTest(address: String?, name: String?) {
        if (address.isNullOrBlank()) {
            _state.value = _state.value.copy(chargeError = "Bitte zuerst ein Gerät auswählen.")
            return
        }
        val current = _state.value
        if (current.chargeSessionActive || current.chargePhase != 0) return
        if ((current.connected || current.connecting) && !current.deviceAddress.equals(address, true)) {
            _state.value = current.copy(chargeError = "Es besteht bereits eine Verbindung zu einem anderen Gerät.")
            return
        }
        val alreadyConnected = current.connected || current.connecting
        if (!alreadyConnected) connectAddress(address, name ?: "Battery Monitor")
        val next = _state.value
        if (!next.connected && !next.connecting) {
            _state.value = next.copy(chargeError = "Die Verbindung konnte nicht gestartet werden.")
            return
        }
        chargeSessionOwnsGatt = !alreadyConnected
        _state.value = next.copy(
            chargeSessionActive = true,
            chargeSessionConnectedAtMillis = if (next.connected) System.currentTimeMillis() else null,
            chargeError = null,
            chargeStatusText = "Ladetest wird vorbereitet …",
        )
    }

    fun startChargeTest() {
        if (!_state.value.chargeSessionActive || !canStartOperation(allowChargeSession = true)) {
            _state.value = _state.value.copy(chargeError = "Die Messung kann gerade nicht gestartet werden.")
            return
        }
        val operation = ++chargeGeneration
        _state.value = _state.value.copy(
            chargePhase = 1,
            chargeStage2StartedAtMillis = null,
            chargeError = null,
            chargeStatusText = "Leerlaufwert wird gespeichert …",
            statusText = "Ladetest: Leerlauf",
        )
        if (!send(Bm2Protocol.cmdChargeStage1)) {
            _state.value = _state.value.copy(
                chargePhase = 0,
                chargeError = "Leerlaufmessung konnte nicht gestartet werden.",
                chargeStatusText = "Leerlaufmessung konnte nicht gestartet werden",
                statusText = "Ladetest konnte nicht gestartet werden",
            )
            endChargeSession()
            return
        }
        handler.postDelayed({
            if (operation == chargeGeneration && _state.value.chargePhase == 1) {
                _state.value = _state.value.copy(
                    chargePhase = 0,
                    chargeError = "Keine Bestätigung der Leerlaufmessung erhalten.",
                    chargeStatusText = "Keine Bestätigung der Leerlaufmessung",
                    statusText = "Ladetest: keine E1-Antwort",
                )
                endChargeSession()
            }
        }, CHARGE_STAGE1_TIMEOUT_MS)
    }

    fun continueChargeTest() {
        if (!_state.value.connected || !_state.value.chargeSessionActive || _state.value.chargePhase != 2) return
        val operation = chargeGeneration
        val startedAt = System.currentTimeMillis()
        _state.value = _state.value.copy(
            chargePhase = 3,
            chargeStage2StartedAtMillis = startedAt,
            chargeError = null,
            chargeStatusText = "Messung nach 8 Sekunden · etwa 2500 U/min halten",
            statusText = "Ladetest: hohe Drehzahl",
        )
        if (!send(Bm2Protocol.cmdChargeStage2)) {
            _state.value = _state.value.copy(
                chargePhase = 2,
                chargeStage2StartedAtMillis = null,
                chargeError = "Messung bei erhöhter Drehzahl konnte nicht gestartet werden.",
                chargeStatusText = "Messung bei hoher Drehzahl konnte nicht gestartet werden",
            )
            return
        }
        handler.postDelayed({
            if (operation == chargeGeneration && _state.value.chargePhase == 3) {
                _state.value = _state.value.copy(
                    chargePhase = 2,
                    chargeStage2StartedAtMillis = null,
                    chargeError = "Keine Antwort zur zweiten Messung. Sie können Schritt 2 erneut starten oder den Test abbrechen.",
                    chargeStatusText = "Keine E2-Antwort · Schritt 2 kann erneut gestartet werden",
                    statusText = "Ladetest: keine E2-Antwort",
                )
            }
        }, CHARGE_STAGE2_TIMEOUT_MS)
    }

    fun cancelChargeTest() {
        chargeGeneration += 1
        _state.value = _state.value.copy(
            chargePhase = 0,
            chargeStage2StartedAtMillis = null,
            chargeError = null,
            chargeStatusText = "Bereit",
        )
        endChargeSession()
    }

    fun resetChargeTest() = cancelChargeTest()

    private fun endChargeSession() {
        val owned = chargeSessionOwnsGatt
        chargeSessionOwnsGatt = false
        _state.value = _state.value.copy(
            chargeSessionActive = false,
            chargeSessionConnectedAtMillis = null,
        )
        if (owned) disconnect()
    }

    fun disconnect() {
        val interrupted = _state.value.chargeSessionActive
        closeGatt()
        chargeSessionOwnsGatt = false
        _state.value = _state.value.withoutConnection("Getrennt").copy(
            chargeSessionActive = false,
            chargeSessionConnectedAtMillis = null,
            chargeError = if (interrupted) "Die Verbindung wurde während des Ladetests getrennt." else _state.value.chargeError,
        )
    }

    fun close() { stopScan(); closeGatt() }

    fun clearSelectedDevice() {
        val address = _state.value.deviceAddress
        stopScan()
        closeGatt()
        if (address != null) {
            val prefix = liveCachePrefix(address)
            val detailsPrefix = deviceCachePrefix(address)
            val editor = prefs.edit()
            prefs.all.keys.filter { it.startsWith(prefix) || it.startsWith(detailsPrefix) }.forEach(editor::remove)
            editor.apply()
        }
        _state.value = BatteryMonitorState(
            bluetoothAvailable = _state.value.bluetoothAvailable,
            blePermissionGranted = _state.value.blePermissionGranted,
            connectionGeneration = _state.value.connectionGeneration + 1,
        )
    }

    fun refreshBluetoothAvailability() {
        val allowed = hasBlePermissions()
        val available = allowed && runCatching { adapter?.isEnabled == true }.getOrDefault(false)
        if (!available && (_state.value.connected || _state.value.connecting)) {
            closeGatt()
            _state.value = _state.value.withoutConnection(if (allowed) "Bluetooth ist ausgeschaltet" else "Bluetooth-Berechtigung fehlt")
        }
        if (!available && _state.value.scanning) stopScan()
        _state.value = _state.value.copy(bluetoothAvailable = available, blePermissionGranted = allowed)
    }

    private fun canStartOperation(allowChargeSession: Boolean = false) = _state.value.connected && !historyMode && pendingHistoryRequest == null &&
        pendingHistoryAfterBatteryConfig == null && !crankMode &&
        _state.value.chargePhase == 0 && !_state.value.batteryConfigLoading && !_state.value.firmwareLoading &&
        (allowChargeSession || !_state.value.chargeSessionActive)

    @SuppressLint("MissingPermission")
    private fun openGatt(device: BluetoothDevice) {
        sessionId = UUID.randomUUID().toString().take(8)
        connectedSince = null
        logGatt("Verbindungsversuch gestartet")
        val generation = _state.value.connectionGeneration
        gatt = runCatching { device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE) }.getOrNull()
        if (gatt == null) {
            logGatt("Verbindungsversuch fehlgeschlagen")
            _state.value = _state.value.withoutConnection("Verbindung konnte nicht gestartet werden")
            return
        }
        handler.postDelayed({
            if (_state.value.connectionGeneration == generation && _state.value.connecting) {
                val interrupted = _state.value.chargeSessionActive
                closeGatt("Zeitüberschreitung beim Aufbau")
                _state.value = _state.value.withoutConnection("Gerät antwortet nicht auf den Verbindungsversuch").copy(
                    chargeError = if (interrupted) "Das Gerät hat nicht auf den Verbindungsversuch geantwortet." else _state.value.chargeError,
                )
            }
        }, CONNECTION_TIMEOUT_MS)
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            val observedAt = System.currentTimeMillis()
            val observedElapsed = SystemClock.elapsedRealtime()
            dispatchGatt(g) {
                // closeGatt clears the active transport before deliberate disconnects.
                if (newState == BluetoothProfile.STATE_DISCONNECTED && _state.value.connected &&
                    hasBlePermissions() && runCatching { adapter?.isEnabled == true }.getOrDefault(false)
                ) {
                    val address = g.device.address
                    val selected = context.getSharedPreferences(USER_PREFS_NAME, Context.MODE_PRIVATE)
                        .getString(KEY_PREFERRED_DEVICE_ADDRESS, null)
                    if (address.equals(selected, true)) ParkingLocation.onDisconnect(context, address, observedAt)
                }
                when {
                    status != BluetoothGatt.GATT_SUCCESS -> failConnection("Verbindungsfehler ($status)")
                    newState == BluetoothProfile.STATE_CONNECTED -> {
                        connectedSince = observedElapsed
                        logGatt("GATT verbunden")
                        _state.value = _state.value.copy(connecting = true, lastSeenAtMillis = System.currentTimeMillis(), statusText = "Verbunden, lese Dienste …")
                        if (!runCatching { g.discoverServices() }.getOrDefault(false)) failConnection("Service Discovery konnte nicht gestartet werden")
                    }
                    newState == BluetoothProfile.STATE_DISCONNECTED -> failConnection("Verbindung getrennt ($status)")
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            dispatchGatt(g) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    failConnection("Service Discovery fehlgeschlagen: $status")
                    return@dispatchGatt
                }
                val userPrefs = context.getSharedPreferences(USER_PREFS_NAME, Context.MODE_PRIVATE)
                val preferredAddress = userPrefs.getString(KEY_PREFERRED_DEVICE_ADDRESS, null)
                val cachedPtype = userPrefs.getString(KEY_PREFERRED_DEVICE_PTYPE, null)
                    ?.takeIf { preferredAddress?.equals(_state.value.deviceAddress, ignoreCase = true) == true }
                val detectedPtype = when {
                    _state.value.deviceName.equals("Li Battery Monitor", ignoreCase = true) -> "bm2li"
                    g.getService(ALT_OTA_SERVICE_UUID) != null -> "bm2ch852"
                    else -> "batterymonitor2"
                }
                val ptype = cachedPtype ?: detectedPtype
                _state.value = _state.value.copy(ptype = ptype)

                if (identifyPtypeOnly) {
                    identifyPtypeOnly = false
                    _state.value = _state.value.copy(
                        statusText = "Gerät erkannt · ptype $ptype",
                    )
                // closeGatt emits the disconnected state only after identity,
                // transport and pending operations have all been cleared.
                    closeGatt()
                    return@dispatchGatt
                }

                val service: BluetoothGattService = g.getService(SERVICE_UUID) ?: run {
                    failConnection("Erforderlicher FFF0-Service nicht gefunden")
                    return@dispatchGatt
                }
                writeCharacteristic = service.getCharacteristic(WRITE_UUID)
                notifyCharacteristic = service.getCharacteristic(NOTIFY_UUID)
                if (writeCharacteristic == null || notifyCharacteristic == null) {
                    failConnection("FFF3/FFF4 fehlen")
                    return@dispatchGatt
                }
                // BM2 frames fit the default MTU. Starting an MTU request alongside
                // the CCCD write can make Android reject the descriptor operation.
                enableNotifications(g)
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            dispatchGatt(g) {
                if (descriptor.uuid != CCCD_UUID) return@dispatchGatt
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    _state.value = _state.value.copy(
                        connected = true,
                        connecting = false,
                        lastSeenAtMillis = System.currentTimeMillis(),
                        statusText = if (_state.value.history.isEmpty()) "Gerät verbunden" else "Gerät verbunden · lokale History verfügbar",
                        chargeSessionConnectedAtMillis = if (_state.value.chargeSessionActive) System.currentTimeMillis() else null,
                    )
                    _state.value.deviceAddress?.let { address -> readySessions.update { it + (sessionId to address) } }
                    logGatt("GATT bereit für Messwerte")
                    // Read operations are requested by the screen that needs them.
                } else failConnection("Notifications konnten nicht aktiviert werden: $status")
            }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            val bytes = value.copyOf()
            val receivedAt = System.currentTimeMillis()
            val observedElapsedNanos = SystemClock.elapsedRealtimeNanos()
            dispatchGatt(g) { if (c.uuid == NOTIFY_UUID) handleNotification(bytes, receivedAt, observedElapsedNanos) }
        }
        @Deprecated("Deprecated in Android API")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION") val bytes = c.value?.copyOf() ?: return
            val receivedAt = System.currentTimeMillis()
            val observedElapsedNanos = SystemClock.elapsedRealtimeNanos()
            dispatchGatt(g) { if (c.uuid == NOTIFY_UUID) handleNotification(bytes, receivedAt, observedElapsedNanos) }
        }
    }

    private fun dispatchGatt(source: BluetoothGatt, action: () -> Unit) {
        handler.post { if (gatt === source) action() }
    }

    private fun failConnection(message: String) {
        val interrupted = _state.value.chargeSessionActive
        closeGatt(message)
        chargeSessionOwnsGatt = false
        _state.value = _state.value.withoutConnection(message).copy(
            chargeSessionActive = false,
            chargeSessionConnectedAtMillis = null,
            chargeError = if (interrupted) message else _state.value.chargeError,
        )
    }

    private fun handleNotification(encrypted: ByteArray, receivedAtMillis: Long, observedElapsedNanos: Long) {
        val plain = runCatching { Bm2Protocol.decrypt(encrypted) }.getOrNull() ?: return
        if (!historyMode) _state.value = _state.value.copy(lastSeenAtMillis = maxOf(_state.value.lastSeenAtMillis ?: 0L, receivedAtMillis))
        val transfer = crankTransfer
        val live = if (transfer != null) {
            when (val update = transfer.receive(plain, observedElapsedNanos, _state.value.connectionGeneration)) {
                CrankTransfer.Update.Ignored -> return
                is CrankTransfer.Update.Live -> update.sample
                CrankTransfer.Update.Progress -> {
                    _state.value = _state.value.copy(crankLoading = true, crankReceivedBytes = transfer.receivedBytes, crankStageText = "Antwort empfangen · ${transfer.receivedBytes} Byte")
                    if (crankTransfer === transfer) scheduleCrankTimeout(transfer)
                    return
                }
                is CrankTransfer.Update.Complete -> {
                    finishCrank(transfer, update)
                    return
                }
                CrankTransfer.Update.Empty -> {
                    finishCrankWithoutNewData(0)
                    return
                }
                is CrankTransfer.Update.Failed -> {
                    abortCrank(update.message)
                    return
                }
            }
        } else Bm2Protocol.parseLive(plain)?.takeIf { it.soc in 0..100 && it.voltage.isFinite() }
        live?.let {
            if (receivedAtMillis > (_state.value.liveReceivedAtMillis ?: 0L)) {
                _state.value = _state.value.copy(live = it, liveReceivedAtMillis = receivedAtMillis, liveGeneration = _state.value.connectionGeneration, statusText = if (_state.value.chargePhase != 0 || historyMode || crankMode) _state.value.statusText else "Livedaten empfangen")
                _state.value.deviceAddress?.let { address ->
                    if (address.equals(context.getSharedPreferences(USER_PREFS_NAME, Context.MODE_PRIVATE)
                            .getString(KEY_PREFERRED_DEVICE_ADDRESS, null), true)) {
                        if (System.currentTimeMillis() - receivedAtMillis in 0L..30_000L) {
                            CrankAutoReadPreferences.observeStatus(context, address, it.status, receivedAtMillis)
                            HistorySyncPreferences.observeLiveStatus(context, address, it.status, receivedAtMillis)
                            BackgroundAlertEvaluator.evaluateLive(context, address, it, receivedAtMillis)
                        }
                        ParkingLocation.onSample(context, address, it.status, receivedAtMillis)
                    }
                }
                persistLive(it, receivedAtMillis)
            }
            return
        }

        // An unsolicited or cancelled E6 reply never completes a later request.
        if (!historyMode && plain.indexOfSequence(CRANK_START) >= 0) return

        if (_state.value.chargePhase == 1 && Bm2Protocol.isChargeStage1Ack(plain)) {
            _state.value = _state.value.copy(
                chargePhase = 2,
                chargeStatusText = "Leerlaufwert gespeichert. Jetzt Drehzahl auf etwa 2500 U/min erhöhen.",
                statusText = "Ladetest wartet auf hohe Drehzahl",
            )
            return
        }
        if (_state.value.chargePhase == 3) {
            Bm2Protocol.parseChargeTest(plain)?.let {
                persistChargeTest(it, receivedAtMillis)
                _state.value = _state.value.copy(
                    chargeTest = it,
                    chargeTestRecordedAtMillis = receivedAtMillis,
                    chargePhase = 0,
                    chargeStage2StartedAtMillis = null,
                    chargeError = null,
                    chargeStatusText = "Ladetest abgeschlossen",
                    statusText = "Ladetest abgeschlossen",
                )
                endChargeSession()
                return
            }
        }

        Bm2Protocol.parseFirmwareVersion(plain)?.let {
            val requestedAt = firmwareRequestStartedElapsedNanos
            if (deviceInfoReadPending && _state.value.firmwareLoading && requestedAt != null && observedElapsedNanos >= requestedAt) {
                _state.value = _state.value.copy(firmware = it, firmwareReceivedAtMillis = receivedAtMillis)
                persistFirmware(it, receivedAtMillis)
                awaitingInfoHistoryCount = true
                historyCountRequestedElapsedNanos = SystemClock.elapsedRealtimeNanos()
                historyCountRequestGeneration += 1
                if (!send(Bm2Protocol.cmdHistoryCount)) failFirmware("History-Anzahl konnte nicht angefordert werden")
            }
            return
        }
        Bm2Protocol.parseBatteryType(plain)?.let { typeInfo ->
            if (!awaitingBatteryReadback || !_state.value.batteryConfigLoading) return
            val requestedAt = batteryConfigStartedElapsedNanos ?: return
            if (observedElapsedNanos < requestedAt) return
            awaitingBatteryReadback = false
            if (typeInfo.typeNormalized !in 1..3 || (typeInfo.typeNormalized == 3 && typeInfo.customTypeNormalized !in 1..2)) {
                failBatteryConfig("BM2 lieferte einen unbekannten Batterietyp")
                return
            }
            _state.value = _state.value.copy(
                batteryType = typeInfo,
                batteryTypeReceivedAtMillis = receivedAtMillis,
                batteryConfigStatus = "E8 gelesen · lese E9 Kennlinie …",
            )
            persistBatteryType(typeInfo, receivedAtMillis)
            val expected = expectedBatteryType
            if (expected != null && !typeInfo.matchesSelection(expected.first, expected.second)) {
                if (!retriedBatteryTypeRead) {
                    retriedBatteryTypeRead = true
                    val operation = batteryConfigGeneration
                    val connection = _state.value.connectionGeneration
                    handler.postDelayed({
                        if (operation == batteryConfigGeneration && connection == _state.value.connectionGeneration &&
                            _state.value.connected && _state.value.batteryConfigLoading) {
                            awaitingBatteryReadback = true
                            if (!send(Bm2Protocol.cmdBatteryType)) failBatteryConfig("Batterietyp konnte nicht zurückgelesen werden")
                        }
                    }, 1_000L)
                    return
                }
                failBatteryConfig("Der zurückgelesene Batterietyp entspricht nicht der Änderung")
                return
            }
            socCurvePart1 = null
            socCurvePart2 = null
            awaitingCurveReadback = true
            if (!send(Bm2Protocol.cmdSocCurve)) failBatteryConfig("Kennlinie konnte nicht angefordert werden")
            return
        }
        val e9Part = Bm2Protocol.socCurvePartNumber(plain)
        if (e9Part != null) {
            if (!awaitingCurveReadback || !_state.value.batteryConfigLoading) return
            val requestedAt = batteryConfigStartedElapsedNanos ?: return
            if (observedElapsedNanos < requestedAt) return
            if (e9Part == 1) socCurvePart1 = plain.copyOf() else socCurvePart2 = plain.copyOf()
            val part1 = socCurvePart1
            val part2 = socCurvePart2
            if (part1 != null && part2 != null) {
                val curve = Bm2Protocol.parseSocCurve(part1, part2)
                if (curve.voltages.size != 11) {
                    failBatteryConfig("E9 empfangen · Kennlinie nicht sicher dekodiert")
                    return
                }
                val expected = expectedSocCurve
                persistSocCurve(curve, receivedAtMillis)
                if (expected != null && expected.map { (it * 100f).roundToInt() } != curve.voltages.map { (it * 100f).roundToInt() }) {
                    _state.value = _state.value.copy(socCurve = curve, socCurveReceivedAtMillis = receivedAtMillis)
                    failBatteryConfig("Die zurückgelesene Kennlinie entspricht nicht der Änderung")
                    return
                }
                awaitingCurveReadback = false
                expectedBatteryType = null
                expectedSocCurve = null
                _state.value = _state.value.copy(
                    socCurve = curve,
                    socCurveReceivedAtMillis = receivedAtMillis,
                    batteryConfigLoading = false,
                    batteryConfigFresh = true,
                    batteryConfigError = null,
                    batteryConfigStatus = "E8/E9 vollständig gelesen",
                )
                resumePendingHistoryAfterBatteryConfig()
            } else {
                _state.value = _state.value.copy(batteryConfigStatus = "E9 Teil $e9Part empfangen …")
            }
            return
        }
        Bm2Protocol.parseHistoryCount(plain)?.let { count ->
            val requestedAt = historyCountRequestedElapsedNanos ?: return
            if (observedElapsedNanos < requestedAt ||
                (pendingHistoryRequest == null && !(deviceInfoReadPending && awaitingInfoHistoryCount))) return
            historyCountRequestedElapsedNanos = null
            historyCountRequestGeneration += 1
            _state.value = _state.value.copy(historyCount = count)
            if (deviceInfoReadPending && awaitingInfoHistoryCount && _state.value.firmwareLoading) {
                deviceInfoReadPending = false
                awaitingInfoHistoryCount = false
                firmwareRequestStartedElapsedNanos = null
                _state.value = _state.value.copy(firmwareLoading = false, firmwareFresh = true, firmwareError = null)
            }
            val pending = pendingHistoryRequest
            pendingHistoryRequest = null
            if (pending != null) {
                if (count > 0) {
                    val requested = if (pending == ALL_HISTORY) {
                        val meta = _state.value.deviceAddress?.let { address ->
                            runCatching { historyStore.latestGenerationMeta(address) }.getOrNull()
                        }
                        historyDownloadCount(count, meta, receivedAtMillis)
                    } else pending.coerceIn(1, count)
                    requestHistory(requested, receivedAtMillis, pending == ALL_HISTORY && requested < count)
                } else {
                    recordEmptyHistorySync(count)
                }
            }
            return
        }

        if (historyMode || plain.indexOfSequence(HISTORY_START) >= 0) {
            val startedAt = historyRequestStartedElapsedNanos
            if (!historyMode || startedAt == null || observedElapsedNanos < startedAt ||
                historyRequestConnectionGeneration != _state.value.connectionGeneration) return
            if (historyBuffer.size() + plain.size > MAX_HISTORY_TRANSFER_BYTES) {
                abortHistory("History abgebrochen: Transfer zu groß")
                return
            }
            val frame = historyBuffer.append(plain)
            if (frame != null) {
                finishHistory(frame)
                return
            }
            val received = historyBuffer.size()
            val current = _state.value
            val percent = historyPercent(received, current.historyRequestedCount)
            if (percent != historyPercent(current.historyReceivedBytes, current.historyRequestedCount)) {
                _state.value = current.copy(historyReceivedBytes = received, statusText = "History: $percent %",
                    lastSeenAtMillis = maxOf(current.lastSeenAtMillis ?: 0L, receivedAtMillis))
            }
        }
    }

    private fun finishCrank(transfer: CrankTransfer, outcome: CrankTransfer.Update.Complete) {
        if (crankTransfer !== transfer || transfer.connectionGeneration != _state.value.connectionGeneration) return
        val parsed = outcome.result
        val enrichment = crankForHistoryEnrichment
        val previousHistoryStatus = historyStatusBeforeCrankEnrichment
        val receivedBytes = transfer.receivedBytes
        val address = _state.value.deviceAddress ?: run {
            abortCrank("Startkurve konnte keinem Gerät zugeordnet werden")
            return
        }
        // E6 can be consumed only once. Persist before publishing the result or
        // acknowledging the queue, even if GATT closes before collectors resume.
        if (runCatching { CrankStore.save(context, address, parsed) }.isFailure) {
            abortCrank("Startkurve konnte lokal nicht gespeichert werden")
            return
        }
        // Preserve the compatible markerless result, but explicitly record
        // that its completeness was inferred from inactivity, not verified.
        logGatt("E6 gespeichert", if (outcome.endMarkerConfirmed)
            "Endmarker empfangen · ${parsed.curve.size} Punkte"
            else "Kein Endmarker · Abschluss aus Empfangspause abgeleitet · ${parsed.curve.size} Punkte")
        CrankAutoReadPreferences.completeRead(context, address, crankPendingRevision)
        clearCrankTransfer()
        crankForHistoryEnrichment = false
        historyStatusBeforeCrankEnrichment = null

        val age = Bm2Protocol.estimatedCrankAgeSeconds(parsed.block, _state.value.live)
        val crankRaw = (parsed.crankVoltage * 100f).roundToInt()
        // A cached or older start with the same voltage is not evidence that
        // this E6 belongs to the newest stored event.
        val currentHistoryConfirmsStart = crankRaw > 0 &&
            _state.value.historyResultConnectionGeneration == transfer.connectionGeneration &&
            _state.value.history.firstOrNull { it.eventType == 2 }?.secondaryRaw == crankRaw
        val enrichedHistory = address.takeIf {
            enrichment && currentHistoryConfirmsStart && historyStore.latestStartNeedsRating(it)
        }?.let {
            runCatching {
                historyStore.attachLatestStartRating(
                    deviceAddress = it,
                    crankVoltage = parsed.crankVoltage,
                    rating = parsed.status,
                )
            }.getOrNull()
        }

        _state.value = _state.value.copy(
            crankTest = parsed,
            crankResultRevision = _state.value.crankResultRevision + 1,
            crankResultConnectionGeneration = transfer.connectionGeneration,
            storedHistory = enrichedHistory ?: _state.value.storedHistory,
            crankLoading = false,
            crankReceivedBytes = receivedBytes,
            crankStageText = if (outcome.endMarkerConfirmed) "Starttest gelesen"
                else "Starttest gelesen (Endmarker fehlt)",
            crankFailureDetail = null,
            crankEstimatedAgeSeconds = age,
            statusText = if (enrichment) {
                previousHistoryStatus ?: _state.value.statusText
            } else {
                "Starttest gelesen"
            },
        )
    }

    /** No new E6 packets is an empty result, not a failed sync or lost cache. */
    private fun finishCrankWithoutNewData(receivedBytes: Int) {
        // Silence on a still-connected accepted request is a normal empty result.
        // A disconnect or partial reply instead leaves the pending observation intact.
        val confirmedEmpty = receivedBytes == 0 && _state.value.connected
        if (confirmedEmpty) {
            _state.value.deviceAddress?.let {
                CrankAutoReadPreferences.completeRead(context, it, crankPendingRevision)
            }
        }
        val previousHistoryStatus = historyStatusBeforeCrankEnrichment
        val enrichment = crankForHistoryEnrichment
        clearCrankTransfer()
        crankForHistoryEnrichment = false
        historyStatusBeforeCrankEnrichment = null
        _state.value = _state.value.copy(
            crankLoading = false,
            crankReceivedBytes = receivedBytes,
            crankStageText = "Keine neue Startkurve",
            crankFailureDetail = null,
            crankEmptyResultRevision = _state.value.crankEmptyResultRevision + if (confirmedEmpty) 1L else 0L,
            crankEmptyResultConnectionGeneration = if (confirmedEmpty) _state.value.connectionGeneration else _state.value.crankEmptyResultConnectionGeneration,
            statusText = if (enrichment) previousHistoryStatus ?: _state.value.statusText
                else "Keine neue Startkurve verfügbar",
        )
    }

    private fun abortCrank(message: String) {
        val enrichment = crankForHistoryEnrichment
        val previousHistoryStatus = historyStatusBeforeCrankEnrichment
        clearCrankTransfer()
        crankForHistoryEnrichment = false
        historyStatusBeforeCrankEnrichment = null
        _state.value = _state.value.copy(
            crankLoading = false,
            crankStageText = if (enrichment) "Keine passende E6-Startbewertung gelesen" else message,
            crankFailureDetail = message,
            statusText = if (enrichment) previousHistoryStatus ?: _state.value.statusText else message,
        )
    }

    private var incrementalHistory = false

    private fun requestHistory(count: Int, e7ReceivedAtMillis: Long, incremental: Boolean = false) {
        incrementalHistory = incremental
        Log.d("BatteryMonitor", "History E3 request=$count available=${_state.value.historyCount} incremental=$incremental")
        val safe = count.coerceIn(1, 0xFFFFFF); historyMode = true; historyBuffer.reset()
        historyEstimatedAnchorMillis = historyOemAnchorMillis(e7ReceivedAtMillis)
        historyRequestStartedElapsedNanos = SystemClock.elapsedRealtimeNanos()
        historyRequestConnectionGeneration = _state.value.connectionGeneration
        _state.value = _state.value.copy(historyLoading = true, historyRequestedCount = safe, historyReceivedBytes = 0, statusText = "Lese $safe History-Punkte …")
        if (!send(Bm2Protocol.historyRequest(safe))) abortHistory("History konnte nicht angefordert werden")
    }

    private fun finishHistory(raw: ByteArray) {
        if (!historyMode || historyRequestConnectionGeneration != _state.value.connectionGeneration) return
        val includeStartDetails = enrichHistoryStartDetails
        val requested = _state.value.historyRequestedCount ?: run {
            abortHistory("History-Abrufanzahl fehlt")
            return
        }
        fun retryFull(): Boolean {
            if (!incrementalHistory) return false
            val total = _state.value.historyCount ?: return false
            requestHistory(total, historyEstimatedAnchorMillis ?: System.currentTimeMillis())
            return true
        }
        val parsed = Bm2Protocol.parseHistoryTransfer(raw, expectedSlotCount = requested) ?: run {
            if (retryFull()) return
            Log.w("BatteryMonitor", "E3 framing rejected: requested=$requested, receivedBytes=${raw.size}")
            abortHistory("History-Antwort fehlerhaft: Start-/Endrahmen oder zusätzlicher Header")
            return
        }
        parsed.diagnostics.forEach { Log.w("BatteryMonitor", "E3: $it") }
        val now = System.currentTimeMillis()
        val address = _state.value.deviceAddress ?: run {
            abortHistory("History konnte keinem Gerät zugeordnet werden")
            return
        }
        val current = _state.value
        if (!current.batteryConfigFresh) {
            abortHistory("History abgebrochen: Batteriekonfiguration fehlt")
            return
        }
        val curve = historySocCurveForBatteryType(current.batteryType?.typeNormalized, current.socCurve?.voltages)
        // Do not block a valid voltage history solely because the type or
        // its custom SOC table is unknown. A missing estimate stays null
        // in storage/CSV; only the chart's explicitly estimated fallback
        // remains available for such rows.
        val curveReadAt = if (current.batteryType?.typeNormalized == 3) {
            current.socCurveReceivedAtMillis
        } else current.batteryTypeReceivedAtMillis
        // E7 is a snapshot. A partial or mismatching E3 must not make
        // a reliable count delta out of an unverified number of slots.
        val deviceCount = current.historyCount?.takeIf {
            (it == requested || incrementalHistory) && parsed.trailingBytes == 0 &&
                parsed.rawPayloadBytes / 4 == requested
        }
        val anchor = historyEstimatedAnchorMillis?.coerceAtMost(now) ?: historyOemAnchorMillis(now)
        Log.d("BatteryMonitor", "History E7 anchor=$anchor; E3 finished=$now; verifiedCount=$deviceCount")
        val merge = runCatching {
            historyStore.merge(
                deviceAddress = address,
                samplesNewestFirst = parsed.samples,
                deviceCount = deviceCount,
                syncAtMillis = now,
                socCurve = curve,
                socCurveReadAtMillis = curveReadAt,
                estimatedAnchorMillis = anchor,
                prefixSlots = requested.takeIf { incrementalHistory },
            )
        }.getOrElse {
            if (it is HistoryPrefixMismatch && retryFull()) return
            abortHistory("History konnte lokal nicht gespeichert werden")
            return
        }

        // Only a successful SQLite commit counts as known history for the
        // 80% buffer-safety estimate, including explicit manual synchronizations.
        HistorySyncPreferences.recordSuccessfulRead(context, address, now, historyCoverageAtMillis)

        // Retain the last raw transfer for protocol diagnostics/migration, but the
        // durable source of truth is the SQLite history store above.
        runCatching {
            context.openFileOutput(HISTORY_RAW_FILENAME, Context.MODE_PRIVATE).use { it.write(raw) }
            prefs.edit()
                .putLong(KEY_HISTORY_UPDATED, now)
                .putString(KEY_HISTORY_ADDRESS, address)
                .apply()
        }

        historyMode = false
        historyRequestStartedElapsedNanos = null
        historyRequestConnectionGeneration = null
        historyEstimatedAnchorMillis = null
        enrichHistoryStartDetails = true
        historyBuffer.reset()
        val status = when {
            merge.resetDetected -> "History gespeichert · neuer Gerätespeicher erkannt · +${merge.inserted}"
            merge.inserted > 0 -> "History gespeichert · +${merge.inserted} neue Punkte"
            else -> "History aktuell · keine neuen Punkte"
        }
        _state.value = _state.value.copy(
            history = parsed.samples,
            storedHistory = merge.points,
            historyLoading = false,
            historyReceivedBytes = raw.size,
            historyRawBytes = raw.size,
            historyLastUpdatedMillis = now,
            historyResultRevision = _state.value.historyResultRevision + 1,
            historyResultConnectionGeneration = _state.value.connectionGeneration,
            historyFromCache = false,
            statusText = status,
        )
        // A start slot arriving in History never triggers another E6. Reuse
        // only the E6 result already collected in this connection, if the
        // newest incoming start and latest stored start match its voltage.
        if (includeStartDetails && current.crankResultConnectionGeneration == current.connectionGeneration) {
            val crank = current.crankTest
            val latestStart = parsed.samples.firstOrNull { it.eventType == 2 }
            if (crank != null && latestStart?.secondaryRaw == (crank.crankVoltage * 100f).roundToInt() &&
                historyStore.latestStartNeedsRating(address)) {
                runCatching { historyStore.attachLatestStartRating(address, crank.crankVoltage, crank.status) }
                    .getOrNull()?.let { _state.value = _state.value.copy(storedHistory = it) }
            }
        }
    }

    private fun recordEmptyHistorySync(deviceCount: Int) {
        historyRequestStartedElapsedNanos = null
        historyRequestConnectionGeneration = null
        historyEstimatedAnchorMillis = null
        enrichHistoryStartDetails = true
        val current = _state.value
        val address = current.deviceAddress ?: return
        if (!current.batteryConfigFresh) {
            abortHistory("History abgebrochen: Batteriekonfiguration fehlt")
            return
        }
        val curve = historySocCurveForBatteryType(current.batteryType?.typeNormalized, current.socCurve?.voltages)
        // Do not block a valid voltage history solely because the type or
        // its custom SOC table is unknown. A missing estimate stays null
        // in storage/CSV; only the chart's explicitly estimated fallback
        // remains available for such rows.
        val now = System.currentTimeMillis()
        val merge = runCatching {
            historyStore.merge(
                deviceAddress = address,
                samplesNewestFirst = emptyList(),
                deviceCount = deviceCount,
                syncAtMillis = now,
                socCurve = curve,
                socCurveReadAtMillis = if (current.batteryType?.typeNormalized == 3) {
                    current.socCurveReceivedAtMillis
                } else current.batteryTypeReceivedAtMillis,
            )
        }.getOrElse {
            abortHistory("History konnte lokal nicht gespeichert werden")
            return
        }
        HistorySyncPreferences.recordSuccessfulRead(context, address, now, historyCoverageAtMillis)
        _state.value = _state.value.copy(
            history = emptyList(),
            storedHistory = merge.points,
            historyLoading = false,
            historyLastUpdatedMillis = now,
            historyResultRevision = _state.value.historyResultRevision + 1,
            historyResultConnectionGeneration = _state.value.connectionGeneration,
            statusText = "Keine History-Punkte im BM2 · lokale History bleibt erhalten",
        )
    }

    private fun abortHistory(message: String) {
        historyMode = false
        historyRequestStartedElapsedNanos = null
        historyRequestConnectionGeneration = null
        historyEstimatedAnchorMillis = null
        enrichHistoryStartDetails = true
        historyBuffer.reset()
        _state.value = _state.value.copy(historyLoading = false, statusText = message)
    }

    /** Reload history written by the foreground BLE sync service or another app component. */
    fun refreshStoredHistory() {
        if (_state.value.historyLoading || _state.value.batteryConfigLoading) return
        val address = _state.value.deviceAddress ?: return
        val points = runCatching { historyStore.loadPoints(address) }.getOrNull() ?: return
        val last = runCatching { historyStore.latestGenerationMeta(address)?.lastSyncAtMillis }.getOrNull()
        if (points != _state.value.storedHistory || (last != null && last > (_state.value.historyLastUpdatedMillis ?: 0L))) {
            _state.value = _state.value.copy(
                storedHistory = points,
                historyLastUpdatedMillis = last ?: _state.value.historyLastUpdatedMillis,
                historyFromCache = true,
            )
        }
    }

    private fun loadPersistentHistory(addressOverride: String? = null) {
        val address = addressOverride
            ?: context.getSharedPreferences(USER_PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_PREFERRED_DEVICE_ADDRESS, null)
            ?: return
        if (!_state.value.deviceAddress.equals(address, true)) return

        migrateLegacyHistoryIfNeeded(address)
        val points = runCatching { historyStore.loadPoints(address) }.getOrDefault(emptyList())
        if (points.isEmpty()) return
        val meta = runCatching { historyStore.latestGenerationMeta(address) }.getOrNull()
        _state.value = _state.value.copy(
            storedHistory = points,
            historyLastUpdatedMillis = meta?.lastSyncAtMillis ?: _state.value.historyLastUpdatedMillis,
            historyFromCache = true,
            statusText = "Lokale History geladen: ${points.size} Punkte",
        )
    }

    private fun migrateLegacyHistoryIfNeeded(address: String) {
        if (historyStore.hasPoints(address)) return
        val cachedAddress = prefs.getString(KEY_HISTORY_ADDRESS, null) ?: return
        if (!cachedAddress.equals(address, ignoreCase = true)) return
        val file = context.getFileStreamPath(HISTORY_RAW_FILENAME)
        if (!file.exists()) return
        val raw = runCatching { file.readBytes() }.getOrNull() ?: return
        val parsed = Bm2Protocol.parseHistoryTransfer(raw) ?: return
        if (parsed.samples.isEmpty()) return
        val syncedAt = prefs.getLong(KEY_HISTORY_UPDATED, file.lastModified()).takeIf { it > 0L }
            ?: file.lastModified().takeIf { it > 0L }
            ?: System.currentTimeMillis()
        runCatching {
            historyStore.merge(
                deviceAddress = address,
                samplesNewestFirst = parsed.samples,
                deviceCount = parsed.samples.size,
                syncAtMillis = syncedAt,
            )
        }
    }

    private fun liveCachePrefix(address: String) = "last_live_${address.uppercase(java.util.Locale.ROOT)}_"
    private fun deviceCachePrefix(address: String) = "device_${address.uppercase(java.util.Locale.ROOT)}_"

    private fun persistFirmware(value: FirmwareInfo, receivedAtMillis: Long) {
        val prefix = deviceCachePrefix(_state.value.deviceAddress ?: return)
        prefs.edit()
            .putLong(prefix + "firmware", value.version)
            .putString(prefix + "firmware_hex", value.versionHex)
            .putString(prefix + "firmware_raw", value.rawHex)
            .putLong(prefix + "firmware_at", receivedAtMillis)
            .apply()
    }

    private fun persistBatteryType(value: BatteryTypeInfo, receivedAtMillis: Long) {
        val prefix = deviceCachePrefix(_state.value.deviceAddress ?: return)
        prefs.edit()
            .putInt(prefix + "battery_type_raw", value.typeRaw)
            .putInt(prefix + "battery_custom_raw", value.customTypeRaw)
            .putString(prefix + "battery_type_hex", value.rawHex)
            .putLong(prefix + "battery_type_at", receivedAtMillis)
            .apply()
    }

    private fun persistSocCurve(value: SocCurveInfo, receivedAtMillis: Long) {
        val prefix = deviceCachePrefix(_state.value.deviceAddress ?: return)
        prefs.edit()
            .putString(prefix + "soc_curve", value.voltages.joinToString(","))
            .putString(prefix + "soc_raw1", value.rawPart1Hex)
            .putString(prefix + "soc_raw2", value.rawPart2Hex)
            .putString(prefix + "soc_note", value.parseNote)
            .putLong(prefix + "soc_at", receivedAtMillis)
            .apply()
    }

    private fun loadCachedDeviceData(address: String) {
        if (!_state.value.deviceAddress.equals(address, true)) return
        loadCachedLive(address)
        val prefix = deviceCachePrefix(address)
        var current = _state.value
        val chargeAt = prefs.getLong(prefix + "charge_at", 0L)
        if (chargeAt > (current.chargeTestRecordedAtMillis ?: 0L) &&
            prefs.contains(prefix + "charge_idle_v") && prefs.contains(prefix + "charge_high_v")
        ) {
            val idle = prefs.getFloat(prefix + "charge_idle_v", 0f)
            val high = prefs.getFloat(prefix + "charge_high_v", 0f)
            if (idle.isFinite() && high.isFinite() && idle in 0f..20f && high in 0f..20f) {
                current = current.copy(
                    chargeTest = ChargeTestInfo(
                        status = prefs.getInt(prefix + "charge_status", 0),
                        idleVoltage = idle,
                        highVoltage = high,
                        rawHex = prefs.getString(prefix + "charge_raw", "").orEmpty(),
                    ),
                    chargeTestRecordedAtMillis = chargeAt,
                )
            }
        }
        val firmwareAt = prefs.getLong(prefix + "firmware_at", 0L)
        if (firmwareAt > (current.firmwareReceivedAtMillis ?: 0L) && prefs.contains(prefix + "firmware")) {
            current = current.copy(
                firmware = FirmwareInfo(prefs.getLong(prefix + "firmware", 0L), prefs.getString(prefix + "firmware_hex", "").orEmpty(), prefs.getString(prefix + "firmware_raw", "").orEmpty()),
                firmwareReceivedAtMillis = firmwareAt,
                firmwareFresh = false,
            )
        }
        val batteryAt = prefs.getLong(prefix + "battery_type_at", 0L)
        if (batteryAt > (current.batteryTypeReceivedAtMillis ?: 0L) && prefs.contains(prefix + "battery_type_raw")) {
            val rawType = prefs.getInt(prefix + "battery_type_raw", 0)
            val rawCustom = prefs.getInt(prefix + "battery_custom_raw", 0)
            val type = if (rawType == 0) 1 else rawType
            val custom = if (rawCustom == 0) 1 else rawCustom
            if (type in 1..3 && custom in 1..2) {
                current = current.copy(
                    batteryType = BatteryTypeInfo(rawType, rawCustom, type, custom, prefs.getString(prefix + "battery_type_hex", "").orEmpty()),
                    batteryTypeReceivedAtMillis = batteryAt,
                    batteryConfigFresh = false,
                )
            }
        }
        val curveAt = prefs.getLong(prefix + "soc_at", 0L)
        if (curveAt > (current.socCurveReceivedAtMillis ?: 0L)) {
            val values = runCatching { prefs.getString(prefix + "soc_curve", null)?.split(",")?.map { it.toFloat() }.orEmpty() }.getOrDefault(emptyList())
            if (values.size == 11 && values.all { it.isFinite() && it in 8f..16f }) {
                current = current.copy(
                    socCurve = SocCurveInfo(values, prefs.getString(prefix + "soc_raw1", "").orEmpty(), prefs.getString(prefix + "soc_raw2", "").orEmpty(), prefs.getString(prefix + "soc_note", "").orEmpty()),
                    socCurveReceivedAtMillis = curveAt,
                    batteryConfigFresh = false,
                )
            }
        }
        _state.value = current
    }

    private fun persistChargeTest(value: ChargeTestInfo, receivedAtMillis: Long) {
        val prefix = deviceCachePrefix(_state.value.deviceAddress ?: return)
        prefs.edit()
            .putInt(prefix + "charge_status", value.status)
            .putFloat(prefix + "charge_idle_v", value.idleVoltage)
            .putFloat(prefix + "charge_high_v", value.highVoltage)
            .putString(prefix + "charge_raw", value.rawHex)
            .putLong(prefix + "charge_at", receivedAtMillis)
            .apply()
    }

    private fun persistLive(value: LiveData, receivedAtMillis: Long) {
        val address = _state.value.deviceAddress ?: return
        val prefix = liveCachePrefix(address)
        prefs.edit()
            .putFloat(prefix + "voltage", value.voltage)
            .putInt(prefix + "soc", value.soc)
            .putInt(prefix + "status", value.status)
            .putInt(prefix + "time_b", value.timeB)
            .putInt(prefix + "time_c", value.timeC)
            .putInt(prefix + "activity", value.activityFlag)
            .putLong(prefix + "received_at", receivedAtMillis)
            .apply()
    }

    private fun loadCachedLive(address: String) {
        if (!_state.value.deviceAddress.equals(address, true)) return
        val prefix = liveCachePrefix(address)
        val receivedAt = prefs.getLong(prefix + "received_at", 0L)
        if (receivedAt <= (_state.value.liveReceivedAtMillis ?: 0L) || !prefs.contains(prefix + "voltage")) return
        val value = LiveData(
            voltage = prefs.getFloat(prefix + "voltage", 0f),
            soc = prefs.getInt(prefix + "soc", 0),
            status = prefs.getInt(prefix + "status", 0),
            timeB = prefs.getInt(prefix + "time_b", 0),
            timeC = prefs.getInt(prefix + "time_c", 0),
            activityFlag = prefs.getInt(prefix + "activity", 0),
        )
        if (!value.voltage.isFinite() || value.soc !in 0..100) return
        _state.value = _state.value.copy(
            live = value,
            liveGeneration = null,
            liveReceivedAtMillis = receivedAt,
            lastSeenAtMillis = maxOf(_state.value.lastSeenAtMillis ?: 0L, receivedAt),
        )
    }

    @SuppressLint("MissingPermission")
    private fun enableNotifications(g: BluetoothGatt) {
        val c = notifyCharacteristic ?: return
        val d = c.getDescriptor(CCCD_UUID) ?: run { failConnection("BM2-Benachrichtigungsdeskriptor fehlt"); return }
        val started = runCatching {
            if (!g.setCharacteristicNotification(c, true)) return@runCatching false
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION") d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION") g.writeDescriptor(d)
            }
        }.getOrDefault(false)
        if (!started) failConnection("Benachrichtigungen konnten nicht aktiviert werden")
    }

    @SuppressLint("MissingPermission")
    private fun send(plain: ByteArray): Boolean {
        if (!hasBlePermissions()) return false
        val g = gatt ?: return false
        val c = writeCharacteristic ?: return false
        val encrypted = Bm2Protocol.encrypt(plain)
        return runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(c, encrypted, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION") c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                @Suppress("DEPRECATION") c.value = encrypted
                @Suppress("DEPRECATION") g.writeCharacteristic(c)
            }
        }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    private var sessionId = ""
    private var connectedSince: Long? = null

    private fun logGatt(event: String, detail: String = "") {
        _state.value.deviceAddress?.let { address ->
            ChargeAlarmLog.record(context, address, "GATT", event, "#$sessionId $detail")
        }
    }

    private fun closeGatt(reason: String = "Von der App beendet") {
        if (gatt != null) {
            val duration = connectedSince?.let { " · verbunden ${(SystemClock.elapsedRealtime() - it) / 1000} s" }.orEmpty()
            logGatt("Verbindung geschlossen", "$reason$duration")
            readySessions.update { it - sessionId }
            connectedSince = null
        }
        val previous = gatt
        gatt = null
        // Clear identity before Android can dispatch a late callback from this
        // transport. Such callbacks must never reset a replacement connection.
        runCatching { previous?.disconnect() }
        runCatching { previous?.close() }
        identifyPtypeOnly = false
        writeCharacteristic = null
        notifyCharacteristic = null
        resetModes()
        if (_state.value.chargeSessionActive) {
            chargeSessionOwnsGatt = false
            _state.value = _state.value.copy(
                chargeSessionActive = false,
                chargeSessionConnectedAtMillis = null,
                chargeError = "Der Ladetest wurde durch eine Verbindungsunterbrechung beendet.",
            )
        }
        if (previous != null || _state.value.connected || _state.value.connecting) _state.value = _state.value.withoutConnection(_state.value.statusText)
    }
    private fun resetModes() {
        historyCoverageAtMillis = 0L
        historyMode = false
        historyRequestStartedElapsedNanos = null
        historyRequestConnectionGeneration = null
        historyEstimatedAnchorMillis = null
        pendingHistoryRequest = null
        historyCountRequestedElapsedNanos = null
        historyCountRequestGeneration += 1
        pendingHistoryAfterBatteryConfig = null
        enrichHistoryStartDetails = true
        historyBuffer.reset()
        clearCrankTransfer()
        crankForHistoryEnrichment = false
        historyStatusBeforeCrankEnrichment = null
        batteryConfigGeneration += 1
        batteryConfigStartedElapsedNanos = null
        firmwareRequestGeneration += 1
        firmwareRequestStartedElapsedNanos = null
        chargeGeneration += 1
        deviceInfoReadPending = false
        awaitingInfoHistoryCount = false
        awaitingBatteryReadback = false
        awaitingCurveReadback = false
        expectedBatteryType = null
        expectedSocCurve = null
        socCurvePart1 = null
        socCurvePart2 = null
    }

    private fun hasBlePermissions(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    } else ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    companion object {
        private val readySessions = MutableStateFlow<Map<String, String>>(emptyMap())
        internal val activeGattSessions = readySessions.asStateFlow()

        private const val PREFS_NAME = "batterymonitor_ble"
        private const val USER_PREFS_NAME = "batterymonitor_user"
        private const val KEY_PREFERRED_DEVICE_ADDRESS = "preferred_device_address"
        private const val KEY_PREFERRED_DEVICE_PTYPE = "preferred_device_ptype"
        private const val KEY_HISTORY_UPDATED = "history_updated"
        private const val KEY_HISTORY_ADDRESS = "history_address"
        private const val HISTORY_RAW_FILENAME = "bm2-history-last.bin"
        private const val MAX_HISTORY_TRANSFER_BYTES = 8 * 1024 * 1024
        private const val MAX_SCAN_DEVICES = 40
        private const val SCAN_DIAGNOSTIC_DELAY_MS = 8000L
        private const val DISCOVERY_SCAN_TIMEOUT_MS = 15000L
        private const val CONNECTION_TIMEOUT_MS = 15000L
        private const val SETTINGS_TIMEOUT_MS = 8000L
        private const val ALL_HISTORY = Int.MAX_VALUE
        private const val BATTERY_WRITE_READBACK_DELAY_MS = 300L
        private const val SOC_WRITE_SPACING_MS = 120L
        private const val CHARGE_STAGE1_TIMEOUT_MS = 5_000L
        private const val CHARGE_STAGE2_TIMEOUT_MS = 15_000L
        private val ACCEPTED_NAMES = setOf("Battery Monitor", "ZX-1689", "Li Battery Monitor")
        private val CLASSIC_OTA_SERVICE_UUID = UUID.fromString("f000ffc0-0451-4000-b000-000000000000")
        private val ALT_OTA_SERVICE_UUID = UUID.fromString("0000fee0-0000-1000-8000-00805f9b34fb")
        private val SERVICE_UUID = UUID.fromString("0000FFF0-0000-1000-8000-00805F9B34FB")
        private val WRITE_UUID = UUID.fromString("0000FFF3-0000-1000-8000-00805F9B34FB")
        private val NOTIFY_UUID = UUID.fromString("0000FFF4-0000-1000-8000-00805F9B34FB")
        private val CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")
        private val HISTORY_START = byteArrayOf(0xff.toByte(), 0xff.toByte(), 0xfe.toByte())
        private val CRANK_START = byteArrayOf(0xf4.toByte(), 0xff.toByte())
        private val TRANSFER_END = byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0xfe.toByte())
    }
}

private fun ByteArray.indexOfSequence(needle: ByteArray, fromIndex: Int = 0): Int {
    if (needle.isEmpty() || needle.size > size) return -1
    for (i in fromIndex.coerceAtLeast(0)..size - needle.size) {
        var ok = true
        for (j in needle.indices) if (this[i + j] != needle[j]) { ok = false; break }
        if (ok) return i
    }
    return -1
}
