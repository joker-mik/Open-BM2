package de.batterymonitor.app.ble

import android.Manifest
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
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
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
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.util.UUID

data class BatteryMonitorState(
    val scanning: Boolean = false,
    val discovering: Boolean = false,
    val connecting: Boolean = false,
    val connected: Boolean = false,
    val deviceName: String? = null,
    val deviceAddress: String? = null,
    val devices: List<ScanDevice> = emptyList(),
    val scanResultCount: Int = 0,
    val scanBm2Count: Int = 0,
    val advertisement: ReAdvertisement? = null,
    val advertisementAddress: String? = null,
    val advertisementReceivedAtMillis: Long? = null,
    val live: LiveData? = null,
    val liveReceivedAtMillis: Long? = null,
    val firmware: FirmwareInfo? = null,
    val ptype: String? = null,
    val batteryType: BatteryTypeInfo? = null,
    val socCurve: SocCurveInfo? = null,
    val batteryConfigLoading: Boolean = false,
    val batteryConfigStatus: String = "Noch nicht gelesen",
    val historyCount: Int? = null,
    val history: List<HistorySample> = emptyList(),
    val historyLoading: Boolean = false,
    val historyRequestedCount: Int? = null,
    val historyReceivedBytes: Int = 0,
    val historyRawBytes: Int = 0,
    val historyLastUpdatedMillis: Long? = null,
    val historyFromCache: Boolean = false,
    val crankTest: CrankTestInfo? = null,
    val crankLoading: Boolean = false,
    val crankReceivedBytes: Int = 0,
    val crankStageText: String = "Bereit",
    val crankEstimatedAgeSeconds: Float? = null,
    val chargeTest: ChargeTestInfo? = null,
    // 0=bereit, 1=E1 wartet auf ACK, 2=E1 fertig/wartet auf Benutzer, 3=E2 Messung
    val chargePhase: Int = 0,
    val chargeStatusText: String = "Bereit",
    val statusText: String = "Bereit",
)

class BatteryMonitorBleClient(private val context: Context) {
    private val manager = context.getSystemService(BluetoothManager::class.java)
    private val adapter: BluetoothAdapter? get() = manager?.adapter
    private val handler = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(BatteryMonitorState())
    val state: StateFlow<BatteryMonitorState> = _state.asStateFlow()

    private var gatt: BluetoothGatt? = null
    private var identifyPtypeOnly = false
    private var writeCharacteristic: BluetoothGattCharacteristic? = null
    private var notifyCharacteristic: BluetoothGattCharacteristic? = null
    private var scanTargetAddress: String? = null
    private var discoveryScanGeneration = 0
    private val discoverySeenAddresses = linkedSetOf<String>()
    private var historyMode = false
    private var pendingHistoryRequest: Int? = null
    private val historyBuffer = ByteArrayOutputStream()
    private var crankMode = false
    private var crankGeneration = 0
    private val crankBuffer = ByteArrayOutputStream()
    private var batteryReadPending = false
    private var curveReadPending = false
    private var readCurveAfterType = true
    private var socCurvePart1: ByteArray? = null
    private var socCurvePart2: ByteArray? = null

    init { loadCachedHistory() }

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            receiveScan(result)
        }

        @SuppressLint("MissingPermission")
        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            results.forEach(::receiveScan)
        }

        override fun onScanFailed(errorCode: Int) {
            _state.value = _state.value.copy(scanning = false, discovering = false, statusText = "Scanfehler: $errorCode")
        }
    }

    @SuppressLint("MissingPermission")
    private fun receiveScan(result: ScanResult) {
        val old = _state.value
        if (!old.scanning) return

        val device = result.device
        val raw = result.scanRecord?.bytes
        val adv = raw?.let { ReAdvertising.parse(it, device.address) }
        val advertisedName = result.scanRecord?.deviceName
        val systemName = runCatching { device.name }.getOrNull()
        val rawName = advertisedName ?: systemName
        val exactKnownName = rawName?.let { name ->
            ACCEPTED_NAMES.any { it.equals(name, ignoreCase = true) }
        } == true
        val matchesTarget = scanTargetAddress != null && device.address.equals(scanTargetAddress, ignoreCase = true)
        // Bei der expliziten Gerätesuche nur die drei aus der Original-App bekannten
        // BLE-Namen zulassen. Beim bereits ausgewählten Gerät reicht die gespeicherte MAC.
        val isBm2 = if (scanTargetAddress == null) exactKnownName else matchesTarget
        if (isBm2 && scanTargetAddress == null) {
            discoverySeenAddresses += device.address.uppercase()
        }
        val selectedAddress = context.getSharedPreferences(USER_PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PREFERRED_DEVICE_ADDRESS, null)
        val acceptedAdv = adv?.takeIf {
            isBm2 && (
                scanTargetAddress != null ||
                    selectedAddress?.equals(device.address, ignoreCase = true) == true
            )
        }
        val displayName = rawName?.takeIf { it.isNotBlank() }
            ?: if (isBm2) "BM2" else "Unbenanntes BLE-Gerät"
        val existing = old.devices.firstOrNull { it.address.equals(device.address, ignoreCase = true) }
        // Stabilize discovery cards: once a valid BM2 advertisement has been
        // decoded for this address, keep it if a later scan result contains only
        // the name (or an undecodable packet). This prevents the card from
        // flickering between "battery type known" and "unknown".
        val stableAdv = adv ?: existing?.advertisement
        val stableName = displayName.takeIf { it.isNotBlank() } ?: existing?.name ?: "BM2"
        val candidate = ScanDevice(stableName, device.address, device, stableAdv,
            if (adv != null) System.currentTimeMillis() else existing?.advertisementReceivedAtMillis)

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

        _state.value = old.copy(
            devices = merged,
            scanResultCount = resultCount,
            scanBm2Count = bm2Count,
            advertisement = acceptedAdv ?: old.advertisement,
            advertisementAddress = if (acceptedAdv != null) device.address else old.advertisementAddress,
            advertisementReceivedAtMillis = if (acceptedAdv != null) System.currentTimeMillis() else old.advertisementReceivedAtMillis,
            statusText = status,
        )
    }

    @SuppressLint("MissingPermission")
    fun startScan(preferredAddress: String? = null) {
        if (_state.value.scanning && preferredAddress != null && scanTargetAddress.equals(preferredAddress, true)) return
        if (_state.value.connected || _state.value.connecting) {
            _state.value = _state.value.copy(statusText = "GATT aktiv · BM2 sendet währenddessen keinen Broadcast")
            return
        }
        if (!hasBlePermissions()) {
            _state.value = _state.value.copy(statusText = "Bluetooth-Berechtigung fehlt")
            return
        }
        val bt = adapter
        if (bt == null || !bt.isEnabled) {
            _state.value = _state.value.copy(scanning = false, discovering = false, statusText = "Bluetooth ist ausgeschaltet")
            return
        }
        val scanner = bt.bluetoothLeScanner ?: run {
            _state.value = _state.value.copy(statusText = "Bluetooth-LE-Scanner ist nicht verfügbar")
            return
        }
        scanTargetAddress = preferredAddress
        val scanGeneration = ++discoveryScanGeneration
        if (preferredAddress == null) discoverySeenAddresses.clear()
        runCatching { scanner.stopScan(scanCallback) }
        val old = _state.value
        val keepAdvertisement = preferredAddress == null || old.advertisementAddress?.equals(preferredAddress, ignoreCase = true) == true
        _state.value = old.copy(
            scanning = true,
            discovering = preferredAddress == null,
            // A saved device is shown separately by the UI until actually found.
            // Do not present last session's discoveries as nearby devices.
            devices = if (preferredAddress == null) emptyList() else old.devices,
            scanResultCount = 0,
            scanBm2Count = 0,
            advertisement = if (keepAdvertisement) old.advertisement else null,
            advertisementAddress = if (keepAdvertisement) old.advertisementAddress else null,
            advertisementReceivedAtMillis = if (keepAdvertisement) old.advertisementReceivedAtMillis else null,
            statusText = if (preferredAddress == null) "Suche nach BM2 …" else "Warte auf Broadcast des gespeicherten BM2 …",
        )
        val filters = if (preferredAddress != null) {
            listOf(android.bluetooth.le.ScanFilter.Builder().setDeviceAddress(preferredAddress).build())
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
        runCatching {
            scanner.startScan(filters, settings, scanCallback)
        }.onFailure { error ->
            _state.value = _state.value.copy(scanning = false, discovering = false, statusText = "Scan konnte nicht gestartet werden: ${error.message ?: error.javaClass.simpleName}")
            return
        }

        handler.postDelayed({
            val current = _state.value
            if (current.scanning && current.scanResultCount == 0) {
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
        if (hasBlePermissions()) runCatching { adapter?.bluetoothLeScanner?.stopScan(scanCallback) }
        _state.value = _state.value.copy(scanning = false, discovering = false)
    }

    @SuppressLint("MissingPermission")
    fun identifyPtype(device: ScanDevice) {
        if (!hasBlePermissions()) return
        stopScan()
        closeGatt()
        identifyPtypeOnly = true
        _state.value = _state.value.copy(
            scanning = false,
            connecting = true,
            connected = false,
            deviceName = device.name,
            deviceAddress = device.address,
            statusText = "Ermittle Gerätetyp …",
        )
        gatt = device.device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    @SuppressLint("MissingPermission")
    fun connect(device: ScanDevice) {
        if (!hasBlePermissions()) return
        stopScan(); closeGatt()
        identifyPtypeOnly = false
        val historyBelongsToDevice = prefs.getString(KEY_HISTORY_ADDRESS, null)?.equals(device.address, ignoreCase = true) == true
        val old = _state.value
        _state.value = old.copy(
            connecting = true,
            connected = false,
            deviceName = device.name,
            deviceAddress = device.address,
            firmware = null,
            ptype = null,
            batteryType = null,
            socCurve = null,
            historyCount = if (historyBelongsToDevice) old.historyCount else null,
            history = if (historyBelongsToDevice) old.history else emptyList(),
            historyRequestedCount = null,
            historyReceivedBytes = if (historyBelongsToDevice) old.historyReceivedBytes else 0,
            historyRawBytes = if (historyBelongsToDevice) old.historyRawBytes else 0,
            historyLastUpdatedMillis = if (historyBelongsToDevice) old.historyLastUpdatedMillis else null,
            historyFromCache = historyBelongsToDevice && old.historyFromCache,
            crankTest = null,
            batteryConfigStatus = "Noch nicht gelesen",
            advertisement = old.advertisement.takeIf { old.advertisementAddress.equals(device.address, true) },
            advertisementAddress = old.advertisementAddress.takeIf { it.equals(device.address, true) },
            advertisementReceivedAtMillis = old.advertisementReceivedAtMillis.takeIf { old.advertisementAddress.equals(device.address, true) },
            live = old.live.takeIf { old.deviceAddress.equals(device.address, true) },
            liveReceivedAtMillis = old.liveReceivedAtMillis.takeIf { old.deviceAddress.equals(device.address, true) },
            statusText = "Verbinde …",
        )
        gatt = device.device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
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
        val old = _state.value
        _state.value = old.copy(
            scanning = false,
            connecting = false,
            connected = false,
            deviceName = name,
            deviceAddress = address,
            firmware = null,
            ptype = null,
            batteryType = null,
            socCurve = null,
            batteryConfigLoading = false,
            batteryConfigStatus = "Noch nicht gelesen",
            historyCount = if (historyBelongsToDevice) old.historyCount else null,
            history = if (historyBelongsToDevice) old.history else emptyList(),
            historyRequestedCount = null,
            historyReceivedBytes = if (historyBelongsToDevice) old.historyReceivedBytes else 0,
            historyRawBytes = if (historyBelongsToDevice) old.historyRawBytes else 0,
            historyLastUpdatedMillis = if (historyBelongsToDevice) old.historyLastUpdatedMillis else null,
            historyFromCache = historyBelongsToDevice && old.historyFromCache,
            advertisement = adv,
            advertisementAddress = if (adv != null) address else null,
            advertisementReceivedAtMillis = if (adv != null) receivedAtMillis else null,
            live = null,
            liveReceivedAtMillis = null,
            crankTest = null,
            chargeTest = null,
            chargePhase = 0,
            statusText = if (adv != null) "Broadcast empfangen" else "Gerät ausgewählt · warte auf Broadcast",
        )
    }

    fun applyBackgroundAdvertisement(address: String, adv: ReAdvertisement, receivedAtMillis: Long) {
        val current = _state.value
        if (current.connected || current.connecting) return
        if (current.advertisementAddress.equals(address, true) &&
            receivedAtMillis <= (current.advertisementReceivedAtMillis ?: 0L)) return
        _state.value = current.copy(
            advertisement = adv,
            advertisementAddress = address,
            advertisementReceivedAtMillis = receivedAtMillis,
            statusText = "Broadcast empfangen",
        )
    }

    fun readFirmware() {
        if (canStartOperation()) send(Bm2Protocol.cmdVersion)
    }

    fun readBatteryConfig() {
        if (!canStartOperation()) return
        batteryReadPending = true
        readCurveAfterType = true
        curveReadPending = false
        socCurvePart1 = null
        socCurvePart2 = null
        _state.value = _state.value.copy(
            batteryConfigLoading = true,
            batteryConfigStatus = "Lese E8 Batterietyp …",
            socCurve = null,
        )
        send(Bm2Protocol.cmdBatteryType)
    }

    fun setBatteryType(type: Int, customType: Int = 1) {
        if (!canStartOperation()) return
        val normalizedCustom = customType.coerceIn(1, 2)
        val session = gatt
        batteryReadPending = false
        curveReadPending = false
        readCurveAfterType = false
        _state.value = _state.value.copy(
            batteryConfigLoading = true,
            batteryConfigStatus = "Schreibe E8 Batterietyp …",
        )
        send(Bm2Protocol.batteryTypeWrite(type.coerceIn(1, 3), normalizedCustom))
        handler.postDelayed({
            if (_state.value.connected && gatt === session) {
                batteryReadPending = true
                send(Bm2Protocol.cmdBatteryType)
            }
        }, BATTERY_WRITE_READBACK_DELAY_MS)
    }

    fun saveSocCurve(values: List<Float>) {
        if (!canStartOperation() || values.size != 11) return
        val session = gatt
        curveReadPending = false
        _state.value = _state.value.copy(
            batteryConfigLoading = true,
            batteryConfigStatus = "Schreibe 11 E9 Kennlinienpunkte …",
        )
        values.forEachIndexed { displayIndex, voltage ->
            val socPercent = 100 - displayIndex * 10
            handler.postDelayed({
                if (_state.value.connected && gatt === session) send(Bm2Protocol.socCurveWritePoint(socPercent, voltage.coerceIn(8f, 16f)))
            }, displayIndex * SOC_WRITE_SPACING_MS)
        }
        handler.postDelayed({
            if (_state.value.connected && gatt === session) {
                curveReadPending = true
                socCurvePart1 = null
                socCurvePart2 = null
                _state.value = _state.value.copy(batteryConfigStatus = "Kennlinie geschrieben · lese E9 zurück …")
                send(Bm2Protocol.cmdSocCurve)
            }
        }, values.size * SOC_WRITE_SPACING_MS + BATTERY_WRITE_READBACK_DELAY_MS)
    }

    fun readHistory(maxPoints: Int? = null) {
        if (!canStartOperation()) return
        val available = _state.value.historyCount
        if (available == null) {
            pendingHistoryRequest = maxPoints ?: ALL_HISTORY
            _state.value = _state.value.copy(statusText = "Lese History-Anzahl …")
            send(Bm2Protocol.cmdHistoryCount)
            return
        }
        if (available <= 0) {
            _state.value = _state.value.copy(statusText = "Keine History-Punkte vorhanden")
            return
        }
        val requested = if (maxPoints == null) available else maxPoints.coerceIn(1, available)
        requestHistory(requested)
    }

    fun readCrankTest() {
        if (!canStartOperation()) return
        crankMode = true; crankGeneration += 1
        val generation = crankGeneration
        crankBuffer.reset()
        _state.value = _state.value.copy(crankLoading = true, crankTest = null, crankReceivedBytes = 0, crankStageText = "Anfrage gesendet", crankEstimatedAgeSeconds = null, statusText = "Lese letzten Startvorgang …")
        send(Bm2Protocol.cmdCrankTest)
        handler.postDelayed({
            if (!crankMode || generation != crankGeneration) return@postDelayed
            val parsed = parseCrankFlexible(crankBuffer.toByteArray())
            if (parsed != null) finishCrank(parsed) else abortCrank("Keine gültige Starttest-Antwort innerhalb von 3 s")
        }, CRANK_TIMEOUT_MS)
    }

    fun startChargeTest() {
        if (!canStartOperation()) return
        _state.value = _state.value.copy(chargeTest = null, chargePhase = 1, chargeStatusText = "Leerlaufwert wird im BM2 gespeichert …", statusText = "Ladetest: Leerlauf")
        send(Bm2Protocol.cmdChargeStage1)
    }

    fun continueChargeTest() {
        if (!_state.value.connected || _state.value.chargePhase != 2) return
        _state.value = _state.value.copy(chargePhase = 3, chargeStatusText = "Messfenster läuft … Drehzahl stabil halten", statusText = "Ladetest: hohe Drehzahl")
        send(Bm2Protocol.cmdChargeStage2)
    }

    fun disconnect() {
        closeGatt()
        _state.value = _state.value.copy(connected = false, connecting = false, historyLoading = false, batteryConfigLoading = false, crankLoading = false, chargePhase = 0, statusText = "Getrennt")
    }

    fun close() { stopScan(); closeGatt() }

    private fun canStartOperation() = _state.value.connected && !historyMode && !crankMode && _state.value.chargePhase == 0

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (g !== gatt) return
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> { _state.value = _state.value.copy(connecting = true, statusText = "Verbunden, lese Dienste …"); g.discoverServices() }
                BluetoothProfile.STATE_DISCONNECTED -> { resetModes(); writeCharacteristic = null; notifyCharacteristic = null; _state.value = _state.value.copy(connected = false, connecting = false, historyLoading = false, batteryConfigLoading = false, crankLoading = false, chargePhase = 0, statusText = "Verbindung getrennt ($status)") }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (g !== gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS) { _state.value = _state.value.copy(statusText = "Service Discovery fehlgeschlagen: $status"); return }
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
                    connecting = false,
                    connected = false,
                    statusText = "Gerät erkannt · ptype $ptype",
                )
                closeGatt()
                return
            }

            val service: BluetoothGattService = g.getService(SERVICE_UUID) ?: run { _state.value = _state.value.copy(statusText = "Kein BM2 FFF0-Service gefunden"); g.disconnect(); return }
            writeCharacteristic = service.getCharacteristic(WRITE_UUID)
            notifyCharacteristic = service.getCharacteristic(NOTIFY_UUID)
            if (writeCharacteristic == null || notifyCharacteristic == null) { _state.value = _state.value.copy(statusText = "FFF3/FFF4 fehlen"); g.disconnect(); return }
            g.requestMtu(247); enableNotifications(g)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (g !== gatt) return
            if (descriptor.uuid != CCCD_UUID) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                _state.value = _state.value.copy(
                    connected = true,
                    connecting = false,
                    statusText = if (_state.value.history.isEmpty()) "BM2 verbunden" else "BM2 verbunden · lokale History verfügbar",
                )
                // Do not read firmware or battery type here. Both are available
                // from advertising. E7/E8/E9/E6 are requested only by the screen
                // or operation that actually needs them.
            } else _state.value = _state.value.copy(statusText = "Notifications konnten nicht aktiviert werden: $status")
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) { if (g === gatt && c.uuid == NOTIFY_UUID) handleNotification(value) }
        @Deprecated("Deprecated in Android API") override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) { @Suppress("DEPRECATION") val value = c.value ?: return; if (g === gatt && c.uuid == NOTIFY_UUID) handleNotification(value) }
    }

    private fun handleNotification(encrypted: ByteArray) {
        val plain = runCatching { Bm2Protocol.decrypt(encrypted) }.getOrNull() ?: return
        Bm2Protocol.parseLive(plain)?.let {
            _state.value = _state.value.copy(live = it, liveReceivedAtMillis = System.currentTimeMillis(), statusText = if (_state.value.chargePhase != 0 || historyMode || crankMode) _state.value.statusText else "Livedaten empfangen")
            return
        }

        if (crankMode || plain.indexOfSequence(CRANK_START) >= 0) {
            if (!crankMode) { crankMode = true; crankGeneration += 1; crankBuffer.reset() }
            crankBuffer.write(plain)
            val received = crankBuffer.size()
            _state.value = _state.value.copy(crankLoading = true, crankReceivedBytes = received, crankStageText = "Antwort empfangen · $received Byte")
            Bm2Protocol.parseCrankTest(crankBuffer.toByteArray())?.let { finishCrank(it); return }
            val gen = crankGeneration; val size = received
            handler.postDelayed({ if (crankMode && gen == crankGeneration && crankBuffer.size() == size) parseCrankFlexible(crankBuffer.toByteArray())?.let(::finishCrank) }, CRANK_QUIET_WINDOW_MS)
            return
        }

        if (_state.value.chargePhase == 1 && Bm2Protocol.isChargeStage1Ack(plain)) {
            _state.value = _state.value.copy(chargePhase = 2, chargeStatusText = "Leerlaufwert gespeichert. Jetzt Drehzahl erhöhen und stabilisieren.", statusText = "Ladetest wartet auf hohe Drehzahl")
            return
        }
        if (_state.value.chargePhase == 3) {
            Bm2Protocol.parseChargeTest(plain)?.let {
                _state.value = _state.value.copy(chargeTest = it, chargePhase = 0, chargeStatusText = "BM2-Ladetest abgeschlossen", statusText = "Ladetest abgeschlossen")
                return
            }
        }

        Bm2Protocol.parseFirmwareVersion(plain)?.let { _state.value = _state.value.copy(firmware = it); return }
        Bm2Protocol.parseBatteryType(plain)?.let { typeInfo ->
            _state.value = _state.value.copy(
                batteryType = typeInfo,
                batteryConfigStatus = if (_state.value.batteryConfigLoading) "E8 gelesen · lese E9 Kennlinie …" else "E8 Batterietyp gelesen",
            )
            if (batteryReadPending) {
                batteryReadPending = false
                if (readCurveAfterType) {
                    curveReadPending = true
                    socCurvePart1 = null
                    socCurvePart2 = null
                    send(Bm2Protocol.cmdSocCurve)
                } else {
                    _state.value = _state.value.copy(batteryConfigLoading = false)
                }
            }
            return
        }
        val e9Part = Bm2Protocol.socCurvePartNumber(plain)
        if (e9Part != null && curveReadPending) {
            if (e9Part == 1) socCurvePart1 = plain.copyOf() else socCurvePart2 = plain.copyOf()
            val part1 = socCurvePart1
            val part2 = socCurvePart2
            if (part1 != null && part2 != null) {
                val curve = Bm2Protocol.parseSocCurve(part1, part2)
                curveReadPending = false
                _state.value = _state.value.copy(
                    socCurve = curve,
                    batteryConfigLoading = false,
                    batteryConfigStatus = if (curve.voltages.size == 11) "E8/E9 vollständig gelesen" else "E9 empfangen · Kennlinie nicht sicher dekodiert",
                )
            } else {
                _state.value = _state.value.copy(batteryConfigStatus = "E9 Teil $e9Part empfangen …")
            }
            return
        }
        Bm2Protocol.parseHistoryCount(plain)?.let { count ->
            _state.value = _state.value.copy(historyCount = count)
            val pending = pendingHistoryRequest; pendingHistoryRequest = null
            if (pending != null && count > 0) requestHistory(if (pending == ALL_HISTORY) count else pending.coerceIn(1, count))
            return
        }

        if (historyMode || plain.indexOfSequence(HISTORY_START) >= 0) {
            if (!historyMode) { historyMode = true; historyBuffer.reset() }
            historyBuffer.write(plain)
            val received = historyBuffer.size()
            _state.value = _state.value.copy(historyLoading = true, historyReceivedBytes = received, statusText = "History: $received Byte empfangen")
            if (received > MAX_HISTORY_TRANSFER_BYTES) { abortHistory("History abgebrochen: Transfer zu groß"); return }
            val all = historyBuffer.toByteArray(); if (all.indexOfSequence(TRANSFER_END) >= 0) finishHistory(all)
        }
    }

    private fun finishCrank(parsed: CrankTestInfo) {
        crankMode = false; crankGeneration += 1; crankBuffer.reset()
        val age = Bm2Protocol.estimatedCrankAgeSeconds(parsed.block, _state.value.live)
        _state.value = _state.value.copy(crankTest = parsed, crankLoading = false, crankStageText = "Starttest gelesen", crankEstimatedAgeSeconds = age, statusText = "Starttest gelesen")
    }

    private fun abortCrank(message: String) { crankMode = false; crankGeneration += 1; crankBuffer.reset(); _state.value = _state.value.copy(crankLoading = false, crankStageText = message, statusText = message) }

    private fun parseCrankFlexible(raw: ByteArray): CrankTestInfo? {
        Bm2Protocol.parseCrankTest(raw)?.let { return it }
        val start = raw.indexOfSequence(CRANK_START); if (start < 0) return null
        var end = raw.size; val trailer = raw.indexOfSequence(TRANSFER_END, start + CRANK_START.size); if (trailer > start) end = trailer
        while (end > start && raw[end - 1] == 0.toByte()) end--
        if (end - start < 6) return null
        val body = raw.copyOfRange(start, end); val hex = Bm2Protocol.toHex(body); if (hex.length < 12) return null
        return runCatching {
            val block = hex.substring(4, 8).toInt(16); val crankRaw = hex.substring(8, 11).toInt(16); val status = hex.substring(11, 12).toInt(16)
            val curve = ArrayList<Float>(); var pos = 12
            while (pos + 3 <= hex.length) { val v = hex.substring(pos, pos + 3).toInt(16) / 100f; if (v in 4f..18f) curve += v; pos += 3 }
            if (crankRaw !in 400..1800) return@runCatching null
            CrankTestInfo(block, crankRaw / 100f, status, curve, curve.minOrNull(), Bm2Protocol.toHex(body))
        }.getOrNull()
    }

    private fun requestHistory(count: Int) {
        val safe = count.coerceIn(1, 0xFFFFFF); historyMode = true; historyBuffer.reset()
        _state.value = _state.value.copy(historyLoading = true, historyRequestedCount = safe, historyReceivedBytes = 0, statusText = "Lese $safe History-Punkte …")
        send(Bm2Protocol.historyRequest(safe))
    }

    private fun finishHistory(raw: ByteArray) {
        val parsed = Bm2Protocol.parseHistoryTransfer(raw) ?: run { abortHistory("History-Antwort unvollständig"); return }
        val now = System.currentTimeMillis()
        val address = _state.value.deviceAddress
        runCatching {
            context.openFileOutput(HISTORY_RAW_FILENAME, Context.MODE_PRIVATE).use { it.write(raw) }
            val editor = prefs.edit().putLong(KEY_HISTORY_UPDATED, now)
            if (address != null) editor.putString(KEY_HISTORY_ADDRESS, address)
            editor.apply()
        }
        historyMode = false; historyBuffer.reset()
        _state.value = _state.value.copy(history = parsed.samples, historyLoading = false, historyReceivedBytes = raw.size, historyRawBytes = raw.size, historyLastUpdatedMillis = now, historyFromCache = false, statusText = "History aktualisiert: ${parsed.samples.size} Punkte")
    }

    private fun abortHistory(message: String) { historyMode = false; historyBuffer.reset(); _state.value = _state.value.copy(historyLoading = false, statusText = message) }

    private fun loadCachedHistory() {
        val preferredAddress = context.getSharedPreferences(USER_PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PREFERRED_DEVICE_ADDRESS, null) ?: return
        val cachedAddress = prefs.getString(KEY_HISTORY_ADDRESS, null) ?: return
        if (!cachedAddress.equals(preferredAddress, ignoreCase = true)) return
        val file = context.getFileStreamPath(HISTORY_RAW_FILENAME); if (!file.exists()) return
        val raw = runCatching { file.readBytes() }.getOrNull() ?: return
        val parsed = Bm2Protocol.parseHistoryTransfer(raw) ?: return
        _state.value = _state.value.copy(history = parsed.samples, historyRawBytes = raw.size, historyLastUpdatedMillis = prefs.getLong(KEY_HISTORY_UPDATED, file.lastModified()).takeIf { it > 0L }, historyFromCache = true, statusText = "Lokale History geladen")
    }

    @SuppressLint("MissingPermission")
    private fun enableNotifications(g: BluetoothGatt) {
        val c = notifyCharacteristic ?: return; g.setCharacteristicNotification(c, true)
        val d = c.getDescriptor(CCCD_UUID) ?: return
        if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) else { @Suppress("DEPRECATION") d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; @Suppress("DEPRECATION") g.writeDescriptor(d) }
    }

    @SuppressLint("MissingPermission")
    private fun send(plain: ByteArray) {
        if (!hasBlePermissions()) return
        val g = gatt ?: return; val c = writeCharacteristic ?: return; val encrypted = Bm2Protocol.encrypt(plain)
        if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(c, encrypted, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) else { @Suppress("DEPRECATION") c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE; @Suppress("DEPRECATION") c.value = encrypted; @Suppress("DEPRECATION") g.writeCharacteristic(c) }
    }

    @SuppressLint("MissingPermission")
    private fun closeGatt() {
        val closing = gatt
        gatt = null
        runCatching { closing?.disconnect() }
        runCatching { closing?.close() }
        batteryReadPending = false
        curveReadPending = false
        identifyPtypeOnly = false
        writeCharacteristic = null
        notifyCharacteristic = null
        resetModes()
    }
    private fun resetModes() { historyMode = false; pendingHistoryRequest = null; historyBuffer.reset(); crankMode = false; crankGeneration += 1; crankBuffer.reset() }

    private fun hasBlePermissions(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED && ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    } else ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    companion object {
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
        private const val ALL_HISTORY = Int.MAX_VALUE
        private const val CRANK_TIMEOUT_MS = 3000L
        private const val CRANK_QUIET_WINDOW_MS = 250L
        private const val BATTERY_WRITE_READBACK_DELAY_MS = 300L
        private const val SOC_WRITE_SPACING_MS = 120L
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

