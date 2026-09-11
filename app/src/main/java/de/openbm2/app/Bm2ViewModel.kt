package de.openbm2.app

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import de.openbm2.app.background.BackgroundBleMonitor
import de.openbm2.app.ble.OpenBm2BleClient
import de.openbm2.app.ble.ScanDevice
import java.util.Locale

class Bm2ViewModel(application: Application) : AndroidViewModel(application) {
    private val client = OpenBm2BleClient(application)
    private val prefs = application.getSharedPreferences(PREFS_NAME, Application.MODE_PRIVATE)

    val state = client.state

    init {
        BackgroundBleMonitor.startForPreferredDevice(application)
    }

    val preferredAddress: String?
        get() = prefs.getString(KEY_DEVICE_ADDRESS, null)

    val preferredBluetoothName: String?
        get() = prefs.getString(KEY_DEVICE_BT_NAME, null)

    val preferredDisplayName: String
        get() = prefs.getString(KEY_DEVICE_DISPLAY_NAME, null)
            ?: preferredBluetoothName
            ?: "Mein BM2"

    fun scan() = client.startScan()
    fun scanPreferredBroadcast() = client.startScan(preferredAddress)
    fun stopScan() = client.stopScan()

    fun connect(device: ScanDevice, rememberDevice: Boolean = true) {
        if (rememberDevice) savePreferredDevice(device)
        client.connect(device)
    }

    fun connectPreferred() {
        val address = preferredAddress ?: return
        client.connectAddress(address, preferredBluetoothName ?: preferredDisplayName)
    }

    fun disconnect() {
        client.disconnect()
        if (preferredAddress != null) client.startScan(preferredAddress)
        BackgroundBleMonitor.startForPreferredDevice(getApplication())
    }

    fun readHistory(maxPoints: Int? = null) = client.readHistory(maxPoints)
    fun readFirmware() = client.readFirmware()
    fun readCrankTest() = client.readCrankTest()
    fun startChargeTest() = client.startChargeTest()
    fun continueChargeTest() = client.continueChargeTest()

    fun renamePreferredDevice(name: String) {
        val clean = name.trim().take(40)
        if (clean.isEmpty()) return
        prefs.edit().putString(KEY_DEVICE_DISPLAY_NAME, clean).apply()
    }

    fun forgetPreferredDevice() {
        BackgroundBleMonitor.stop(getApplication())
        prefs.edit()
            .remove(KEY_DEVICE_ADDRESS)
            .remove(KEY_DEVICE_BT_NAME)
            .remove(KEY_DEVICE_DISPLAY_NAME)
            .apply()
        client.disconnect()
    }

    fun exportHistoryCsv(uri: Uri): Boolean = runCatching {
        val app = getApplication<Application>()
        val samples = state.value.history
        val output = requireNotNull(app.contentResolver.openOutputStream(uri, "w"))
        output.bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.appendLine("slot_newest_first,age_minutes,voltage_v,secondary_v,event_type,event_name,raw_hex")
            samples.forEach { sample ->
                writer.appendLine(
                    String.format(
                        Locale.US,
                        "%d,%d,%.2f,%.2f,%d,%s,%08X",
                        sample.slotIndex,
                        sample.slotIndex * 2,
                        sample.voltage,
                        sample.secondaryVoltage,
                        sample.eventType,
                        de.openbm2.app.protocol.Bm2Protocol.eventName(sample.eventType).replace(',', ';'),
                        sample.rawValue,
                    ),
                )
            }
        }
    }.isSuccess

    private fun savePreferredDevice(device: ScanDevice) {
        prefs.edit()
            .putString(KEY_DEVICE_ADDRESS, device.address)
            .putString(KEY_DEVICE_BT_NAME, device.name)
            .apply()
        BackgroundBleMonitor.start(getApplication(), device.address)
    }

    override fun onCleared() {
        client.close()
    }

    private companion object {
        const val PREFS_NAME = "openbm2_user"
        const val KEY_DEVICE_ADDRESS = "preferred_device_address"
        const val KEY_DEVICE_BT_NAME = "preferred_device_bt_name"
        const val KEY_DEVICE_DISPLAY_NAME = "preferred_device_display_name"
    }
}
