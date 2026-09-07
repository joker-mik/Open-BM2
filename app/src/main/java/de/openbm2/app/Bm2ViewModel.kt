package de.openbm2.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import de.openbm2.app.ble.Bm2BleClient
import de.openbm2.app.ble.ScanDevice

class Bm2ViewModel(application: Application) : AndroidViewModel(application) {
    private val client = Bm2BleClient(application)
    val state = client.state

    fun scan() = client.startScan()
    fun stopScan() = client.stopScan()
    fun connect(device: ScanDevice) = client.connect(device)
    fun disconnect() = client.disconnect()
    fun readHistory(maxPoints: Int? = null) = client.readHistory(maxPoints)
    fun readBatteryConfig() = client.readBatteryConfig()

    override fun onCleared() {
        client.close()
    }
}
