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
import android.util.Log
import androidx.core.content.ContextCompat
import de.openbm2.app.protocol.BatteryTypeInfo
import de.openbm2.app.protocol.Bm2Protocol
import de.openbm2.app.protocol.FirmwareInfo
import de.openbm2.app.protocol.HistorySample
import de.openbm2.app.protocol.LiveData
import de.openbm2.app.protocol.SocCurveInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.util.UUID

data class ScanDevice(
    val name: String,
    val address: String,
    val device: BluetoothDevice,
)

data class Bm2State(
    val scanning: Boolean = false,
    val connecting: Boolean = false,
    val connected: Boolean = false,
    val deviceName: String? = null,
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
    val batteryType: BatteryTypeInfo? = null,
    val socCurve: SocCurveInfo? = null,
    val batteryConfigLoading: Boolean = false,
    val batteryConfigStatus: String = "Noch nicht gelesen",
    val e9Part1Hex: String = "",
    val e9Part2Hex: String = "",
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
    private var lastHistoryProgressBytes = 0
    private val historyBuffer = ByteArrayOutputStream()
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
            statusText = "Verbinde …",
        )
        gatt = device.device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    fun readHistory(maxPoints: Int? = null) {
        if (!_state.value.connected || historyMode) return

        val available = _state.value.historyCount
        if (available == null) {
            send(Bm2Protocol.cmdHistoryCount)
            _state.value = _state.value.copy(statusText = "Lese History-Anzahl …")
            return
        }

        val requested = when (maxPoints) {
            null -> available
            else -> maxPoints.coerceAtLeast(1).coerceAtMost(available)
        }
        requestHistory(requested)
    }

    fun readBatteryConfig() {
        if (!_state.value.connected || historyMode) return
        socCurvePart1 = null
        socCurvePart2 = null
        firmwareInfo = null
        _state.value = _state.value.copy(
            batteryType = null,
            socCurve = null,
            batteryConfigLoading = true,
            batteryConfigStatus = "Lese E5 Firmware + E8 Batterietyp …",
            e9Part1Hex = "",
            e9Part2Hex = "",
        )
        // E5 is independent from the E8/E9 diagnostic chain. Send both read requests so
        // an unexpected E5 response can never block the already working E8/E9 path.
        send(Bm2Protocol.cmdVersion)
        send(Bm2Protocol.cmdBatteryType)
    }

    fun disconnect() {
        closeGatt()
        _state.value = _state.value.copy(
            connected = false,
            connecting = false,
            historyLoading = false,
            batteryConfigLoading = false,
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
                    writeCharacteristic = null
                    notifyCharacteristic = null
                    historyMode = false
                    historyBuffer.reset()
                    lastHistoryProgressBytes = 0
                    socCurvePart1 = null
                    socCurvePart2 = null
                    firmwareInfo = null
                    _state.value = _state.value.copy(
                        connected = false,
                        connecting = false,
                        historyLoading = false,
                        batteryConfigLoading = false,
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
                    statusText = "BM2 verbunden – warte auf Livedaten",
                )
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
            updateUi = !historyMode,
        )

        Bm2Protocol.parseLive(plain)?.let { live ->
            val statusText = if (_state.value.historyLoading) _state.value.statusText else "Livedaten empfangen"
            _state.value = _state.value.copy(live = live, statusText = statusText)
            return
        }

        Bm2Protocol.parseFirmwareVersion(plain)?.let { info ->
            firmwareInfo = info
            val suffix = when {
                _state.value.socCurve != null -> "E8/E9 komplett"
                _state.value.batteryType != null -> "E8 gelesen; E9 läuft"
                else -> "E8/E9 läuft"
            }
            _state.value = _state.value.copy(
                batteryConfigStatus = "Firmware ${info.version} (0x${info.versionHex}) · $suffix",
            )
            return
        }

        Bm2Protocol.parseBatteryType(plain)?.let { typeInfo ->
            _state.value = _state.value.copy(
                batteryType = typeInfo,
                batteryConfigStatus = firmwarePrefix() + "E8 gelesen; lese E9 SOC-Kennlinie …",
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

        if (plain.size >= 2 && plain[0] == 0xE9.toByte() && plain[1] == 0x01.toByte()) {
            _state.value = _state.value.copy(
                batteryConfigStatus = firmwarePrefix() + "Unbekannte E9-Antwort: ${Bm2Protocol.toHex(plain)}",
                batteryConfigLoading = false,
            )
            return
        }

        Bm2Protocol.parseHistoryCount(plain)?.let { count ->
            _state.value = _state.value.copy(
                historyCount = count,
                statusText = if (_state.value.historyLoading) _state.value.statusText else "BM2 verbunden – $count History-Punkte verfügbar",
            )
            return
        }

        if (historyMode || plain.indexOfSequence(HISTORY_START) >= 0) {
            historyMode = true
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
            if (all.indexOfSequence(HISTORY_END) >= 0) finishHistory(all)
        }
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
        val quality = buildString {
            if (parsed.zeroBlocks > 0) append(" · ${parsed.zeroBlocks} Nullblöcke")
            if (parsed.trailingBytes > 0) append(" · ${parsed.trailingBytes} Restbytes")
        }
        _state.value = _state.value.copy(
            history = parsed.samples,
            historyLoading = false,
            historyReceivedBytes = rawTransfer.size,
            historyRawBytes = rawTransfer.size,
            historyZeroBlocks = parsed.zeroBlocks,
            historyTrailingBytes = parsed.trailingBytes,
            historyHeaderHex = parsed.headerHex,
            historyRawSaved = rawSaved,
            statusText = "History fertig: ${parsed.samples.size}${requested?.let { "/$it" } ?: ""} Punkte$quality",
        )
        debug("History complete raw=${rawTransfer.size} samples=${parsed.samples.size} zeroBlocks=${parsed.zeroBlocks} trailing=${parsed.trailingBytes} header=${parsed.headerHex}")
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
        historyMode = false
        historyBuffer.reset()
        lastHistoryProgressBytes = 0
        socCurvePart1 = null
        socCurvePart2 = null
        firmwareInfo = null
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
        private const val MAX_HISTORY_TRANSFER_BYTES = 8 * 1024 * 1024
        private const val HISTORY_PROGRESS_STEP_BYTES = 4 * 1024
        private const val HISTORY_RAW_FILENAME = "bm2-history-last.bin"
        private val acceptedNames = setOf("Battery Monitor", "ZX-1689", "Li Battery Monitor")
        private val SERVICE_UUID = UUID.fromString("0000FFF0-0000-1000-8000-00805F9B34FB")
        private val WRITE_UUID = UUID.fromString("0000FFF3-0000-1000-8000-00805F9B34FB")
        private val NOTIFY_UUID = UUID.fromString("0000FFF4-0000-1000-8000-00805F9B34FB")
        private val CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")
        private val HISTORY_START = byteArrayOf(0xff.toByte(), 0xff.toByte(), 0xfe.toByte())
        private val HISTORY_END = byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0xfe.toByte())
    }
}

private fun ByteArray.indexOfSequence(needle: ByteArray): Int {
    if (needle.isEmpty() || needle.size > size) return -1
    for (i in 0..size - needle.size) {
        if (needle.indices.all { this[i + it] == needle[it] }) return i
    }
    return -1
}
