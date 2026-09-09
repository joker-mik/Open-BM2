package de.openbm2.app.ble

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
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import de.openbm2.app.protocol.Bm2Protocol
import de.openbm2.app.protocol.ChargeTestInfo
import de.openbm2.app.protocol.CrankTestInfo
import de.openbm2.app.protocol.FirmwareInfo
import de.openbm2.app.protocol.HistorySample
import de.openbm2.app.protocol.LiveData
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.util.UUID

/**
 * BLE client used by the current Open BM2 UI.
 *
 * Differences to the first prototype:
 * - history is loaded from the local cache on app start and is not downloaded on every connection
 * - crank requests have real byte progress and a bounded timeout instead of waiting forever
 * - a crank response can be decoded after the last received BLE block even when the device omits the transfer trailer
 */
data class OpenBm2State(
    val scanning: Boolean = false,
    val connecting: Boolean = false,
    val connected: Boolean = false,
    val deviceName: String? = null,
    val deviceAddress: String? = null,
    val devices: List<ScanDevice> = emptyList(),
    val live: LiveData? = null,
    val firmware: FirmwareInfo? = null,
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
    val chargePhase: Int = 0,
    val chargeStatusText: String = "Bereit",
    val statusText: String = "Bereit",
    val debugLine: String = "",
)

class OpenBm2BleClient(private val context: Context) {
    private val manager = context.getSystemService(BluetoothManager::class.java)
    private val adapter: BluetoothAdapter? get() = manager?.adapter
    private val handler = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(OpenBm2State())
    val state: StateFlow<OpenBm2State> = _state.asStateFlow()

    private var gatt: BluetoothGatt? = null
    private var writeCharacteristic: BluetoothGattCharacteristic? = null
    private var notifyCharacteristic: BluetoothGattCharacteristic? = null

    private var historyMode = false
    private var pendingHistoryRequest: Int? = null
    private val historyBuffer = ByteArrayOutputStream()

    private var crankMode = false
    private var crankGeneration = 0
    private val crankBuffer = ByteArrayOutputStream()

    init {
        loadCachedHistory()
    }

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device
            val name = result.scanRecord?.deviceName ?: runCatching { device.name }.getOrNull() ?: return
            if (name !in ACCEPTED_NAMES) return

            val candidate = ScanDevice(name, device.address, device)
            val merged = (_state.value.devices + candidate).distinctBy { it.address }
            _state.value = _state.value.copy(
                devices = merged,
                statusText = "BM2 gefunden",
            )
        }

        override fun onScanFailed(errorCode: Int) {
            _state.value = _state.value.copy(
                scanning = false,
                statusText = "Scanfehler: $errorCode",
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun startScan() {
        if (!hasBlePermissions()) {
            _state.value = _state.value.copy(statusText = "Bluetooth-Berechtigung fehlt")
            return
        }
        val scanner = adapter?.bluetoothLeScanner ?: run {
            _state.value = _state.value.copy(statusText = "Bluetooth ist nicht verfügbar")
            return
        }
        runCatching { scanner.stopScan(scanCallback) }
        _state.value = _state.value.copy(
            scanning = true,
            devices = emptyList(),
            statusText = "Suche nach BM2 …",
        )
        scanner.startScan(scanCallback)
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        if (hasBlePermissions()) {
            runCatching { adapter?.bluetoothLeScanner?.stopScan(scanCallback) }
        }
        _state.value = _state.value.copy(scanning = false)
    }

    @SuppressLint("MissingPermission")
    fun connect(device: ScanDevice) {
        if (!hasBlePermissions()) {
            _state.value = _state.value.copy(statusText = "Bluetooth-Berechtigung fehlt")
            return
        }
        stopScan()
        closeGatt()
        _state.value = _state.value.copy(
            connecting = true,
            connected = false,
            deviceName = device.name,
            deviceAddress = device.address,
            statusText = "Verbinde …",
        )
        gatt = device.device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    @SuppressLint("MissingPermission")
    fun connectAddress(address: String, name: String) {
        if (!hasBlePermissions()) {
            _state.value = _state.value.copy(statusText = "Bluetooth-Berechtigung fehlt")
            return
        }
        val device = runCatching { adapter?.getRemoteDevice(address) }.getOrNull() ?: run {
            _state.value = _state.value.copy(statusText = "Gespeichertes Gerät ist nicht verfügbar")
            return
        }
        connect(ScanDevice(name = name, address = address, device = device))
    }

    fun readFirmware() {
        if (!_state.value.connected || historyMode || crankMode || _state.value.chargePhase != 0) return
        _state.value = _state.value.copy(statusText = "Lese Firmware-Version …")
        send(Bm2Protocol.cmdVersion)
    }

    fun readHistory(maxPoints: Int? = null) {
        if (!_state.value.connected || historyMode || crankMode || _state.value.chargePhase != 0) return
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
        if (!_state.value.connected || historyMode || crankMode || _state.value.chargePhase != 0) return
        crankMode = true
        crankGeneration += 1
        val generation = crankGeneration
        crankBuffer.reset()
        _state.value = _state.value.copy(
            crankLoading = true,
            crankTest = null,
            crankReceivedBytes = 0,
            crankStageText = "Anfrage gesendet",
            crankEstimatedAgeSeconds = null,
            statusText = "Lese letzten Startvorgang …",
        )
        send(Bm2Protocol.cmdCrankTest)

        handler.postDelayed({
            if (!crankMode || generation != crankGeneration) return@postDelayed
            val raw = crankBuffer.toByteArray()
            val partial = parseCrankFlexible(raw)
            if (partial != null) {
                finishCrank(partial)
            } else {
                abortCrank("Keine gültige Starttest-Antwort innerhalb von 3 s")
            }
        }, CRANK_TIMEOUT_MS)
    }

    fun startChargeTest() {
        if (!_state.value.connected || historyMode || crankMode || _state.value.chargePhase != 0) return
        _state.value = _state.value.copy(
            chargeTest = null,
            chargePhase = 1,
            chargeStatusText = "Leerlaufmessung wird vorbereitet …",
            statusText = "Ladetest läuft",
        )
        send(Bm2Protocol.cmdChargeStage1)
    }

    fun disconnect() {
        closeGatt()
        _state.value = _state.value.copy(
            connected = false,
            connecting = false,
            historyLoading = false,
            crankLoading = false,
            chargePhase = 0,
            statusText = "Getrennt",
        )
    }

    fun close() {
        stopScan()
        closeGatt()
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    _state.value = _state.value.copy(
                        connecting = false,
                        statusText = "Verbunden, lese Dienste …",
                    )
                    gatt.discoverServices()
                }

                BluetoothProfile.STATE_DISCONNECTED -> {
                    resetModes()
                    writeCharacteristic = null
                    notifyCharacteristic = null
                    _state.value = _state.value.copy(
                        connected = false,
                        connecting = false,
                        historyLoading = false,
                        crankLoading = false,
                        chargePhase = 0,
                        statusText = "Verbindung getrennt ($status)",
                    )
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _state.value = _state.value.copy(statusText = "Service Discovery fehlgeschlagen: $status")
                return
            }
            val service: BluetoothGattService = gatt.getService(SERVICE_UUID) ?: run {
                _state.value = _state.value.copy(statusText = "Kein BM2 FFF0-Service gefunden")
                gatt.disconnect()
                return
            }
            writeCharacteristic = service.getCharacteristic(WRITE_UUID)
            notifyCharacteristic = service.getCharacteristic(NOTIFY_UUID)
            if (writeCharacteristic == null || notifyCharacteristic == null) {
                _state.value = _state.value.copy(statusText = "FFF3/FFF4 fehlen")
                gatt.disconnect()
                return
            }
            gatt.requestMtu(247)
            enableNotifications(gatt)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (descriptor.uuid != CCCD_UUID) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                _state.value = _state.value.copy(
                    connected = true,
                    connecting = false,
                    statusText = if (_state.value.history.isEmpty()) {
                        "BM2 verbunden"
                    } else {
                        "BM2 verbunden · lokale History verfügbar"
                    },
                )
                // Deliberately do not download history here. The local cache remains the source
                // until the user explicitly refreshes it.
                send(Bm2Protocol.cmdVersion)
                handler.postDelayed({
                    if (_state.value.connected && !historyMode && !crankMode) {
                        send(Bm2Protocol.cmdHistoryCount)
                    }
                }, 180L)
            } else {
                _state.value = _state.value.copy(statusText = "Notifications konnten nicht aktiviert werden: $status")
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            handleNotification(value)
        }

        @Deprecated("Deprecated in Android API")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            handleNotification(characteristic.value ?: return)
        }
    }

    private fun handleNotification(encrypted: ByteArray) {
        val plain = runCatching { Bm2Protocol.decrypt(encrypted) }.getOrElse {
            debug("RX invalid AES length=${encrypted.size}")
            return
        }

        debug(
            "RX enc=${Bm2Protocol.toHex(encrypted)} plain=${Bm2Protocol.toHex(plain)}",
            updateUi = !historyMode && !crankMode,
        )

        Bm2Protocol.parseLive(plain)?.let { live ->
            _state.value = _state.value.copy(
                live = live,
                statusText = if (_state.value.historyLoading || _state.value.crankLoading || _state.value.chargePhase != 0) {
                    _state.value.statusText
                } else {
                    "Livedaten empfangen"
                },
            )
            return
        }

        if (crankMode || plain.indexOfSequence(CRANK_START) >= 0) {
            if (!crankMode) {
                crankMode = true
                crankGeneration += 1
                crankBuffer.reset()
            }
            crankBuffer.write(plain)
            val received = crankBuffer.size()
            _state.value = _state.value.copy(
                crankLoading = true,
                crankReceivedBytes = received,
                crankStageText = "Antwort empfangen · $received Byte",
            )

            val all = crankBuffer.toByteArray()
            Bm2Protocol.parseCrankTest(all)?.let {
                finishCrank(it)
                return
            }

            val generation = crankGeneration
            val sizeSnapshot = received
            handler.postDelayed({
                if (!crankMode || generation != crankGeneration || crankBuffer.size() != sizeSnapshot) return@postDelayed
                val partial = parseCrankFlexible(crankBuffer.toByteArray())
                if (partial != null) finishCrank(partial)
            }, CRANK_QUIET_WINDOW_MS)
            return
        }

        if (_state.value.chargePhase == 1 && Bm2Protocol.isChargeStage1Ack(plain)) {
            _state.value = _state.value.copy(
                chargePhase = 2,
                chargeStatusText = "Jetzt auf ca. 2500 U/min erhöhen und etwa 5 s halten …",
            )
            send(Bm2Protocol.cmdChargeStage2)
            return
        }

        if (_state.value.chargePhase == 2) {
            Bm2Protocol.parseChargeTest(plain)?.let { result ->
                _state.value = _state.value.copy(
                    chargeTest = result,
                    chargePhase = 0,
                    chargeStatusText = if (result.status == 1) "Ladesystem in Ordnung" else "Ladesystem prüfen",
                    statusText = "Ladetest abgeschlossen",
                )
                return
            }
        }

        Bm2Protocol.parseFirmwareVersion(plain)?.let { info ->
            _state.value = _state.value.copy(
                firmware = info,
                statusText = "Firmware ${info.version} gelesen",
            )
            return
        }

        Bm2Protocol.parseHistoryCount(plain)?.let { count ->
            _state.value = _state.value.copy(historyCount = count)
            val pending = pendingHistoryRequest
            pendingHistoryRequest = null
            if (pending != null && count > 0) {
                val requested = if (pending == ALL_HISTORY) count else pending.coerceIn(1, count)
                requestHistory(requested)
            }
            return
        }

        if (historyMode || plain.indexOfSequence(HISTORY_START) >= 0) {
            if (!historyMode) {
                historyMode = true
                historyBuffer.reset()
            }
            historyBuffer.write(plain)
            val received = historyBuffer.size()
            _state.value = _state.value.copy(
                historyLoading = true,
                historyReceivedBytes = received,
                statusText = "History: $received Byte empfangen",
            )
            if (received > MAX_HISTORY_TRANSFER_BYTES) {
                abortHistory("History abgebrochen: Transfer zu groß")
                return
            }
            val all = historyBuffer.toByteArray()
            if (all.indexOfSequence(TRANSFER_END) >= 0) finishHistory(all)
        }
    }

    private fun finishCrank(parsed: CrankTestInfo) {
        crankMode = false
        crankGeneration += 1
        crankBuffer.reset()
        val age = Bm2Protocol.estimatedCrankAgeSeconds(parsed.block, _state.value.live)
        _state.value = _state.value.copy(
            crankTest = parsed,
            crankLoading = false,
            crankStageText = "Starttest gelesen",
            crankEstimatedAgeSeconds = age,
            statusText = "Starttest gelesen",
        )
        debug("Crank complete block=${parsed.block} voltage=${parsed.crankVoltage} status=${parsed.status} curve=${parsed.curve.size} age=$age")
    }

    private fun abortCrank(message: String) {
        crankMode = false
        crankGeneration += 1
        crankBuffer.reset()
        _state.value = _state.value.copy(
            crankLoading = false,
            crankStageText = message,
            statusText = message,
        )
        debug(message)
    }

    /**
     * Some BM2 variants deliver the crank payload in a single padded AES block and
     * omit FF FE FE. The old client waited forever in that case. This parser accepts
     * the verified F4 FF layout after a short quiet window and trims only trailing
     * AES zero padding.
     */
    private fun parseCrankFlexible(raw: ByteArray): CrankTestInfo? {
        Bm2Protocol.parseCrankTest(raw)?.let { return it }
        val start = raw.indexOfSequence(CRANK_START)
        if (start < 0) return null

        var end = raw.size
        val trailer = raw.indexOfSequence(TRANSFER_END, start + CRANK_START.size)
        if (trailer > start) end = trailer
        while (end > start && raw[end - 1] == 0.toByte()) end--
        if (end - start < 6) return null

        val body = raw.copyOfRange(start, end)
        val hex = Bm2Protocol.toHex(body)
        if (hex.length < 12) return null

        return runCatching {
            val block = hex.substring(4, 8).toInt(16)
            val crankRaw = hex.substring(8, 11).toInt(16)
            val status = hex.substring(11, 12).toInt(16)
            val curve = ArrayList<Float>()
            var pos = 12
            while (pos + 3 <= hex.length) {
                val value = hex.substring(pos, pos + 3).toInt(16) / 100f
                if (value in 4f..18f) curve += value
                pos += 3
            }
            if (crankRaw !in 400..1800) return@runCatching null
            CrankTestInfo(
                block = block,
                crankVoltage = crankRaw / 100f,
                status = status,
                curve = curve,
                curveMinimum = curve.minOrNull(),
                rawHex = Bm2Protocol.toHex(body),
            )
        }.getOrNull()
    }

    private fun finishHistory(rawTransfer: ByteArray) {
        val parsed = Bm2Protocol.parseHistoryTransfer(rawTransfer)
        if (parsed == null) {
            abortHistory("History-Antwort unvollständig oder unbekannt")
            return
        }

        val saved = runCatching {
            context.openFileOutput(HISTORY_RAW_FILENAME, Context.MODE_PRIVATE).use { it.write(rawTransfer) }
            true
        }.getOrDefault(false)
        val now = System.currentTimeMillis()
        if (saved) prefs.edit().putLong(KEY_HISTORY_UPDATED, now).apply()

        historyMode = false
        historyBuffer.reset()
        _state.value = _state.value.copy(
            history = parsed.samples,
            historyLoading = false,
            historyReceivedBytes = rawTransfer.size,
            historyRawBytes = rawTransfer.size,
            historyLastUpdatedMillis = now,
            historyFromCache = false,
            statusText = "History aktualisiert: ${parsed.samples.size} Punkte",
        )
        debug("History complete raw=${rawTransfer.size} samples=${parsed.samples.size}")
    }

    private fun abortHistory(message: String) {
        historyMode = false
        historyBuffer.reset()
        _state.value = _state.value.copy(
            historyLoading = false,
            statusText = message,
        )
        debug(message)
    }

    private fun requestHistory(count: Int) {
        if (count <= 0) return
        val safeCount = count.coerceIn(1, 0xFFFFFF)
        historyMode = true
        historyBuffer.reset()
        _state.value = _state.value.copy(
            historyLoading = true,
            historyRequestedCount = safeCount,
            historyReceivedBytes = 0,
            statusText = "Lese $safeCount History-Punkte …",
        )
        send(Bm2Protocol.historyRequest(safeCount))
    }

    private fun loadCachedHistory() {
        val file = context.getFileStreamPath(HISTORY_RAW_FILENAME)
        if (!file.exists()) return
        val raw = runCatching { file.readBytes() }.getOrNull() ?: return
        val parsed = Bm2Protocol.parseHistoryTransfer(raw) ?: return
        val updated = prefs.getLong(KEY_HISTORY_UPDATED, file.lastModified()).takeIf { it > 0L }
        _state.value = _state.value.copy(
            history = parsed.samples,
            historyRawBytes = raw.size,
            historyLastUpdatedMillis = updated,
            historyFromCache = true,
            statusText = "Lokale History geladen",
        )
    }

    @SuppressLint("MissingPermission")
    private fun enableNotifications(gatt: BluetoothGatt) {
        val characteristic = notifyCharacteristic ?: return
        gatt.setCharacteristicNotification(characteristic, true)
        val descriptor = characteristic.getDescriptor(CCCD_UUID) ?: run {
            _state.value = _state.value.copy(statusText = "CCCD fehlt")
            return
        }
        if (Build.VERSION.SDK_INT >= 33) {
            gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(descriptor)
        }
    }

    @SuppressLint("MissingPermission")
    private fun send(plain: ByteArray) {
        if (!hasBlePermissions()) return
        val currentGatt = gatt ?: return
        val characteristic = writeCharacteristic ?: return
        val encrypted = Bm2Protocol.encrypt(plain)
        debug("TX plain=${Bm2Protocol.toHex(plain)} enc=${Bm2Protocol.toHex(encrypted)}")
        if (Build.VERSION.SDK_INT >= 33) {
            currentGatt.writeCharacteristic(
                characteristic,
                encrypted,
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE,
            )
        } else {
            @Suppress("DEPRECATION")
            characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            @Suppress("DEPRECATION")
            characteristic.value = encrypted
            @Suppress("DEPRECATION")
            currentGatt.writeCharacteristic(characteristic)
        }
    }

    @SuppressLint("MissingPermission")
    private fun closeGatt() {
        runCatching { gatt?.disconnect() }
        runCatching { gatt?.close() }
        gatt = null
        writeCharacteristic = null
        notifyCharacteristic = null
        resetModes()
    }

    private fun resetModes() {
        historyMode = false
        pendingHistoryRequest = null
        historyBuffer.reset()
        crankMode = false
        crankGeneration += 1
        crankBuffer.reset()
    }

    private fun hasBlePermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun debug(line: String, updateUi: Boolean = true) {
        Log.d(TAG, line)
        if (updateUi) _state.value = _state.value.copy(debugLine = line)
    }

    companion object {
        private const val TAG = "OpenBM2"
        private const val PREFS_NAME = "openbm2_ble"
        private const val KEY_HISTORY_UPDATED = "history_updated"
        private const val HISTORY_RAW_FILENAME = "bm2-history-last.bin"
        private const val MAX_HISTORY_TRANSFER_BYTES = 8 * 1024 * 1024
        private const val ALL_HISTORY = Int.MAX_VALUE
        private const val CRANK_TIMEOUT_MS = 3000L
        private const val CRANK_QUIET_WINDOW_MS = 250L

        private val ACCEPTED_NAMES = setOf("Battery Monitor", "ZX-1689", "Li Battery Monitor")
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
    val first = fromIndex.coerceAtLeast(0)
    val last = size - needle.size
    if (first > last) return -1
    for (i in first..last) {
        var match = true
        for (j in needle.indices) {
            if (this[i + j] != needle[j]) {
                match = false
                break
            }
        }
        if (match) return i
    }
    return -1
}
