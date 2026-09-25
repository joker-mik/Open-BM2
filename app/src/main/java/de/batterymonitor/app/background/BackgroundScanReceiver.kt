package de.batterymonitor.app.background

import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import de.batterymonitor.app.protocol.ReAdvertising

class BackgroundScanReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            BackgroundBleMonitor.startForPreferredDevice(context)
            return
        }
        if (intent.action != BackgroundBleMonitor.ACTION_SCAN) return
        if (intent.getIntExtra(BluetoothLeScanner.EXTRA_ERROR_CODE, 0) != 0) return

        val results = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableArrayListExtra(BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT, ScanResult::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra<ScanResult>(BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT)
        }.orEmpty()

        val preferred = context.getSharedPreferences("batterymonitor_user", Context.MODE_PRIVATE)
            .getString("preferred_device_address", null) ?: return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        for (result in results) {
            if (!result.device.address.equals(preferred, ignoreCase = true)) continue
            val raw = result.scanRecord?.bytes ?: continue
            val adv = ReAdvertising.parse(raw, result.device.address) ?: continue
            val now = System.currentTimeMillis()
            prefs.edit()
                .putString("address", result.device.address)
                .putFloat("voltage", adv.voltage)
                .putInt("soc", adv.soc)
                .putInt("status", adv.status)
                .putInt("battery_type", adv.batteryType)
                .putFloat("crank_voltage", adv.savedCrankVoltage)
                .putInt("crank_status", adv.crankStatus)
                .putInt("firmware", adv.firmware)
                .putInt("unknown15", adv.unknown15)
                .putString("plain_hex", adv.plainHex)
                .putLong("time", now)
                .apply()

            val previousStatus = prefs.getInt("previous_status", -1)
            if (adv.status == 4 && previousStatus != 4 && now - prefs.getLong("last_sync_request", 0L) >= 30L * 60L * 1000L) {
                prefs.edit()
                    .putBoolean("sync_pending", true)
                    .putLong("last_sync_request", now)
                    .apply()
            }
            prefs.edit().putInt("previous_status", adv.status).apply()
            BackgroundAlertEvaluator.evaluate(context, adv.voltage, adv.soc, adv.status, adv.savedCrankVoltage, adv.crankStatus, now)
        }
    }

    companion object {
        const val PREFS = "batterymonitor_background"
    }
}
