package de.openbm2.app

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import de.openbm2.app.ble.Bm2BleClient
import de.openbm2.app.ble.ScanDevice
import de.openbm2.app.protocol.Bm2Protocol
import java.util.Locale

class Bm2ViewModel(application: Application) : AndroidViewModel(application) {
    private val client = Bm2BleClient(application)
    val state = client.state

    fun scan() = client.startScan()
    fun stopScan() = client.stopScan()
    fun connect(device: ScanDevice) = client.connect(device)
    fun disconnect() = client.disconnect()
    fun readHistory(maxPoints: Int? = null) = client.readHistory(maxPoints)
    fun readBatteryConfig() = client.readBatteryConfig()
    fun readCrankTest() = client.readCrankTest()
    fun startChargeTest() = client.startChargeTest()

    fun exportHistoryRaw(uri: Uri): Boolean = runCatching {
        val app = getApplication<Application>()
        app.openFileInput(HISTORY_RAW_FILENAME).use { input ->
            val output = requireNotNull(app.contentResolver.openOutputStream(uri, "w")) {
                "Could not open destination"
            }
            output.use { input.copyTo(it) }
        }
    }.isSuccess

    fun exportHistoryCsv(uri: Uri): Boolean = runCatching {
        val app = getApplication<Application>()
        val samples = state.value.history
        val output = requireNotNull(app.contentResolver.openOutputStream(uri, "w")) {
            "Could not open destination"
        }
        output.bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.appendLine("slot_newest_first,age_minutes,voltage_v,middle_nibble,secondary_raw,secondary_v,event_type,event_name,raw_hex")
            samples.forEach { sample ->
                writer.appendLine(
                    String.format(
                        Locale.US,
                        "%d,%d,%.2f,%d,%d,%.2f,%d,%s,%08X",
                        sample.slotIndex,
                        sample.slotIndex * 2,
                        sample.voltage,
                        sample.unknownNibble,
                        sample.secondaryRaw,
                        sample.secondaryVoltage,
                        sample.eventType,
                        Bm2Protocol.eventName(sample.eventType).replace(',', ';'),
                        sample.rawValue,
                    ),
                )
            }
        }
    }.isSuccess

    override fun onCleared() {
        client.close()
    }

    private companion object {
        const val HISTORY_RAW_FILENAME = "bm2-history-last.bin"
    }
}
