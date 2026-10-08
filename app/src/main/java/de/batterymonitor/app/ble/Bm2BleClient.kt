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
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import de.batterymonitor.app.protocol.BatteryTypeInfo
import de.batterymonitor.app.protocol.Bm2Protocol
import de.batterymonitor.app.protocol.ChargeTestInfo
import de.batterymonitor.app.protocol.CrankTestInfo
import de.batterymonitor.app.protocol.FirmwareInfo
import de.batterymonitor.app.protocol.HistorySample
import de.batterymonitor.app.protocol.LiveData
import de.batterymonitor.app.protocol.ReAdvertisement
import de.batterymonitor.app.protocol.SocCurveInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.util.UUID

data class ScanDevice(
    val name: String,
    val address: String,
    val device: BluetoothDevice,
    val advertisement: ReAdvertisement? = null,
    val advertisementReceivedAtMillis: Long? = null,
)

data class Bm2State(
    val scanning: Boolean = false,
    val connecting: Boolean = false,
    val connected: Boolean = false,
    val deviceName: String? = null,
    val deviceAddress: String? = null,
    val devices: List<ScanDevice> = emptyList(),
    val live: LiveData? = null,
    val historyCount: Int? = null,
    val history: List<HistorySample> = emptyList(),
    val historyLoading: Boolean = false,
    val historyRequestedCount: Int? = null,
    val historyReceivedBytes: Int = 0,
    val historyRawBytes: Int = 0,
    val historyZeroBlocks: Int = 0,
    val historyTrailingBytes: Int = 0,
    val historyHeaderHex: String = "",
    val historyRawSaved: Boolean = false,
    val firmware: FirmwareInfo? = null,
    val batteryType: BatteryTypeInfo? = null,
    val socCurve: SocCurveInfo? = null,
    val batteryConfigLoading: Boolean = false,
    val batteryConfigStatus: String = "Noch nicht gelesen",
    val e9Part1Hex: String = "",
    val e9Part2Hex: String = "",
    val crankTest: CrankTestInfo? = null,
    val crankLoading: Boolean = false,
    val crankEstimatedAgeSeconds: Float? = null,
    val chargeTest: ChargeTestInfo? = null,
    val chargePhase: Int = 0,
    val chargeStatusText: String = "Bereit",
    val chargeStage2StartedAtMillis: Long? = null,
    val statusText: String = "Bereit",
    val debugLine: String = "",
)

class Bm2BleClient(private val context: Context) {
    private val manager = context.getSystemService(BluetoothManager::class.java)
    private val adapter: BluetoothAdapter? get() = manager?.adapter

    private val _state = MutableStateFlow(Bm2State())
    val state: StateFlow<Bm2State> = _state.asStateFlow()

    private var gatt: BluetoothGatt? = null
    private var writeCharacteristic: BluetoothGattCharacteristic? = null
    private var notifyCharacteristic: BluetoothGattCharacteristic? = null

    private var historyMode = false
    private var pendingHistoryRequest: Int? = null
    private var lastHistoryProgressBytes = 0
    private val historyBuffer = ByteArrayOutputStream()

    private var crankMode = false
    private val crankBuffer = ByteArrayOutputStream()

    private var socCurvePart1: ByteArray? = null
    private var socCurvePart2: ByteArray? = null
    private var firmwareInfo: FirmwareInfo? = null

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device
            val name = result.scanRecord?.deviceName ?: runCatching { device.name }.getOrNull() ?: return
            if (name !in acceptedNames) return

            val candidate = ScanDevice(name, device.address, device)
            val merged = (_state.value.devices + candidate).distinctBy { it.address }
            _state.value = _state.value.copy(devices = merged, statusText = "BM2 gefunden")
        }

        override fun onScanFailed(errorCode: Int) {
            _state.value = _state.value.copy(scanning = false, statusText = "Scanfehler: $errorCode")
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
        _state.value = _state.value.copy(scanning = true, devices = emptyList(), statusText = "Suche nach BM2 …")
        scanner.startScan(scanCallback)
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        if (hasBlePermissions()) adapter?.bluetoothLeScanner?.stopScan(scanCallback)
        _state.value = _state.value.copy(scanning = false)
    }

    @SuppressLint("MissingPermission")
    fun connect(device: ScanDevice) {
        if (!hasBlePermissions()) return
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

    fun readHistory(maxPoints: Int? = null) {
        if (!_state.value.connected || historyMode || crankMode || _state.value.chargePhase != 0) return
        val available = _state.value.historyCount
        if (available == null) {
            pendingHistoryRequest = maxPoints ?: ALL_HISTORY
            send(Bm2Protocol.cmdHistoryCount)
            _state.value = _state.value.copy(statusText = "Lese History-Anzahl …")
            return
        }
        val requested = if (maxPoints == null) available else maxPoints.coerceIn(1, available)
        requestHistory(requested)
    }

    fun readBatteryConfig() {
        if (!_state.value.connected || historyMode || crankMode || _state.value.chargePhase != 0) return
        socCurvePart1 = null
        socCurvePart2 = null
        firmwareInfo = null
        _state.value = _state.value.copy(
            firmware = null,
            batteryType = null,
            socCurve = null,
            batteryConfigLoading = true,
            batteryConfigStatus = "Lese E5 Firmware …",
            e9Part1Hex = "",
            e9Part2Hex = "",
        )
        send(Bm2Protocol.cmdVersion)
    }

    fun readCrankTest() {
        if (!_state.value.connected || historyMode || crankMode || _state.value.chargePhase != 0) return
        crankMode = true
        crankBuffer.reset()
        _state.value = _state.value.copy(
            crankLoading = true,
            crankTest = null,
            crankEstimatedAgeSeconds = null,
            statusText = "Lese letzten Startvorgang …",
        )
        send(Bm2Protocol.cmdCrankTest)
    }

    fun startChargeTest() {
        if (!_state.value.connected || historyMode || crankMode || _state.value.chargePhase != 0) return
        _state.value = _state.value.copy(
            chargeTest = null,
            chargePhase = 1,
            chargeStatusText = "Leerlaufmessung wird vorbereitet …",
            chargeStage2StartedAtMillis = null,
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
            batteryConfigLoading = false,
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
                    _state.value = _state.value.copy(connecting = false, statusText = "Verbunden, lese Dienste …")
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
                        batteryConfigLoading = false,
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
                    statusText = "BM2 verbunden – lade 24-h-History",
                )
                pendingHistoryRequest = AUTO_HISTORY_POINTS
                send(Bm2Protocol.cmdHistoryCount)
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
            val keepStatus = _state.value.historyLoading || _state.value.crankLoading || _state.value.chargePhase != 0
            _state.value = _state.value.copy(
                live = live,
                statusText = if (keepStatus) _state.value.statusText else "Livedaten empfangen",
            )
            return
        }

        if (crankMode || plain.indexOfSequence(CRANK_START) >= 0) {
            if (!crankMode) {
                crankMode = true
                crankBuffer.reset()
            }
            crankBuffer.write(plain)
            val all = crankBuffer.toByteArray()
            if (all.indexOfSequence(TRANSFER_END) >= 0) finishCrank(all)
            return
        }

        if (_state.value.chargePhase == 1 && Bm2Protocol.isChargeStage1Ack(plain)) {
            _state.value = _state.value.copy(
                chargePhase = 2,
                chargeStatusText = "Jetzt auf ca. 2500 U/min erhöhen und etwa 5 s halten …",
                chargeStage2StartedAtMillis = System.currentTimeMillis(),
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
            firmwareInfo = info
            _state.value = _state.value.copy(
                firmware = info,
                batteryConfigStatus = "Firmware ${info.version} (0x${info.versionHex}) · lese E8 Batterietyp …",
            )
            if (_state.value.batteryConfigLoading && _state.value.batteryType == null) {
                send(Bm2Protocol.cmdBatteryType)
            }
            return
        }

        Bm2Protocol.parseBatteryType(plain)?.let { typeInfo ->
            _state.value = _state.value.copy(
                batteryType = typeInfo,
                batteryConfigStatus = firmwarePrefix() + "E8 gelesen; lese E9 Kennlinie …",
            )
            send(Bm2Protocol.cmdSocCurve)
            return
        }

        val e9Part = Bm2Protocol.socCurvePartNumber(plain)
        if (e9Part != null) {
            when (e9Part) {
                1 -> socCurvePart1 = plain.copyOf()
                2 -> socCurvePart2 = plain.copyOf()
            }
            _state.value = _state.value.copy(
                e9Part1Hex = socCurvePart1?.let(Bm2Protocol::toHex) ?: "",
                e9Part2Hex = socCurvePart2?.let(Bm2Protocol::toHex) ?: "",
                batteryConfigStatus = firmwarePrefix() + "E9 Teil $e9Part empfangen",
            )

            val part1 = socCurvePart1
            val part2 = socCurvePart2
            if (part1 != null && part2 != null) {
                val curve = Bm2Protocol.parseSocCurve(part1, part2)
                _state.value = _state.value.copy(
                    socCurve = curve,
                    batteryConfigLoading = false,
                    batteryConfigStatus = firmwarePrefix() + if (curve.voltages.size == 11) {
                        "E8/E9 komplett – 11 Kennlinienwerte erkannt"
                    } else {
                        "E8/E9 komplett – Kennlinie noch nicht sicher dekodiert"
                    },
                )
            }
            return
        }

        Bm2Protocol.parseHistoryCount(plain)?.let { count ->
            _state.value = _state.value.copy(
                historyCount = count,
                statusText = "BM2 verbunden – $count History-Slots verfügbar",
            )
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
            if (received > MAX_HISTORY_TRANSFER_BYTES) {
                abortHistory("History abgebrochen: Transfer zu groß")
                return
            }

            if (received - lastHistoryProgressBytes >= HISTORY_PROGRESS_STEP_BYTES) {
                lastHistoryProgressBytes = received
                _state.value = _state.value.copy(
                    historyReceivedBytes = received,
                    statusText = "History: ${_state.value.historyRequestedCount ?: "?"} Punkte · ${received / 1024} KiB empfangen",
                )
            }

            val all = historyBuffer.toByteArray()
            if (all.indexOfSequence(TRANSFER_END) >= 0) finishHistory(all)
        }
    }

    private fun finishCrank(raw: ByteArray) {
        val parsed = Bm2Protocol.parseCrankTest(raw)
        crankMode = false
        crankBuffer.reset()
        if (parsed == null) {
            _state.value = _state.value.copy(crankLoading = false, statusText = "Starttest konnte nicht dekodiert werden")
            return
        }
        val age = Bm2Protocol.estimatedCrankAgeSeconds(parsed.block, _state.value.live)
        _state.value = _state.value.copy(
            crankTest = parsed,
            crankLoading = false,
            crankEstimatedAgeSeconds = age,
            statusText = "Starttest gelesen",
        )
        debug("Crank complete block=${parsed.block} voltage=${parsed.crankVoltage} status=${parsed.status} curve=${parsed.curve.size} age=$age")
    }

    private fun firmwarePrefix(): String = firmwareInfo?.let {
        "Firmware ${it.version} (0x${it.versionHex}) · "
    } ?: ""

    private fun finishHistory(rawTransfer: ByteArray) {
        val parsed = Bm2Protocol.parseHistoryTransfer(rawTransfer)
        if (parsed == null) {
            abortHistory("History-Antwort unvollständig oder unbekannt")
            return
        }

        val rawSaved = runCatching {
            context.openFileOutput(HISTORY_RAW_FILENAME, Context.MODE_PRIVATE).use { output -> output.write(rawTransfer) }
        }.isSuccess

        historyMode = false
        historyBuffer.reset()
        lastHistoryProgressBytes = 0

        val requested = _state.value.historyRequestedCount
        _state.value = _state.value.copy(
            history = parsed.samples,
            historyLoading = false,
            historyReceivedBytes = rawTransfer.size,
            historyRawBytes = rawTransfer.size,
            historyZeroBlocks = parsed.zeroBlocks,
            historyTrailingBytes = parsed.trailingBytes,
            historyHeaderHex = parsed.headerHex,
            historyRawSaved = rawSaved,
            statusText = "History fertig: ${parsed.samples.size}${requested?.let { "/$it" } ?: ""} Punkte",
        )
        debug("History complete raw=${rawTransfer.size} samples=${parsed.samples.size} zeroBlocks=${parsed.zeroBlocks} trailing=${parsed.trailingBytes} header=${parsed.headerHex}")

        if (_state.value.batteryType == null && !_state.value.batteryConfigLoading) {
            readBatteryConfig()
        }
    }

    private fun abortHistory(message: String) {
        historyMode = false
        historyBuffer.reset()
        lastHistoryProgressBytes = 0
        _state.value = _state.value.copy(historyLoading = false, statusText = message)
        debug(message)
    }

    private fun requestHistory(count: Int) {
        if (count <= 0) {
            _state.value = _state.value.copy(history = emptyList(), statusText = "Keine History-Punkte vorhanden")
            return
        }

        val safeCount = count.coerceIn(1, 0xFFFFFF)
        historyMode = true
        historyBuffer.reset()
        lastHistoryProgressBytes = 0
        _state.value = _state.value.copy(
            history = emptyList(),
            historyLoading = true,
            historyRequestedCount = safeCount,
            historyReceivedBytes = 0,
            historyRawBytes = 0,
            historyZeroBlocks = 0,
            historyTrailingBytes = 0,
            historyHeaderHex = "",
            historyRawSaved = false,
            statusText = "Lese $safeCount History-Punkte …",
        )
        send(Bm2Protocol.historyRequest(safeCount))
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
            currentGatt.writeCharacteristic(characteristic, encrypted, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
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
        gatt?.disconnect()
        gatt?.close()
        gatt = null
        writeCharacteristic = null
        notifyCharacteristic = null
        resetModes()
        socCurvePart1 = null
        socCurvePart2 = null
        firmwareInfo = null
    }

    private fun resetModes() {
        historyMode = false
        pendingHistoryRequest = null
        historyBuffer.reset()
        lastHistoryProgressBytes = 0
        crankMode = false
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
        private const val TAG = "BatteryMonitor"
        private const val MAX_HISTORY_TRANSFER_BYTES = 8 * 1024 * 1024
        private const val HISTORY_PROGRESS_STEP_BYTES = 4 * 1024
        private const val HISTORY_RAW_FILENAME = "bm2-history-last.bin"
        private const val AUTO_HISTORY_POINTS = 720
        private const val ALL_HISTORY = Int.MAX_VALUE
        private val acceptedNames = setOf("Battery Monitor", "ZX-1689", "Li Battery Monitor")
        private val SERVICE_UUID = UUID.fromString("0000FFF0-0000-1000-8000-00805F9B34FB")
        private val WRITE_UUID = UUID.fromString("0000FFF3-0000-1000-8000-00805F9B34FB")
        private val NOTIFY_UUID = UUID.fromString("0000FFF4-0000-1000-8000-00805F9B34FB")
        private val CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")
        private val HISTORY_START = byteArrayOf(0xff.toByte(), 0xff.toByte(), 0xfe.toByte())
        private val CRANK_START = byteArrayOf(0xf4.toByte(), 0xff.toByte())
        private val TRANSFER_END = byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0xfe.toByte())
    }
}

private fun ByteArray.indexOfSequence(needle: ByteArray): Int {
    if (needle.isEmpty() || needle.size > size) return -1
    for (i in 0..size - needle.size) {
        if (needle.indices.all { this[i + it] == needle[it] }) return i
    }
    return -1
}

