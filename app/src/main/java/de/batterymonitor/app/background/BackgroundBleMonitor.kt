package de.batterymonitor.app.background

import android.Manifest
import android.app.PendingIntent
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

object BackgroundBleMonitor {
    const val ACTION_SCAN = "de.batterymonitor.app.BACKGROUND_BLE_SCAN"
    private const val REQUEST_CODE = 4202

    fun startForPreferredDevice(context: Context): Boolean {
        val prefs = context.getSharedPreferences("batterymonitor_user", Context.MODE_PRIVATE)
        val address = prefs.getString("preferred_device_address", null) ?: return false
        return start(context, address)
    }

    fun start(context: Context, address: String): Boolean {
        if (!hasPermissions(context)) return false
        val manager = context.getSystemService(BluetoothManager::class.java) ?: return false
        val adapter = manager.adapter ?: return false
        if (!adapter.isEnabled) return false
        val scanner = adapter.bluetoothLeScanner ?: return false
        val pendingIntent = scanPendingIntent(context)
        val filter = runCatching { ScanFilter.Builder().setDeviceAddress(address).build() }.getOrNull() ?: return false
        val settings = ScanSettings.Builder()
            // Background remains energy-conscious, but avoid LOW_POWER/STICKY:
            // those settings can batch/throttle matching advertisements for many
            // seconds on some Android devices.
            .setScanMode(ScanSettings.SCAN_MODE_BALANCED)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .setReportDelay(0L)
            .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
            .build()
        return runCatching {
            scanner.stopScan(pendingIntent)
            scanner.startScan(listOf(filter), settings, pendingIntent) == 0
        }.getOrDefault(false)
    }

    fun stop(context: Context) {
        if (!hasPermissions(context)) return
        val scanner = context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner ?: return
        runCatching { scanner.stopScan(scanPendingIntent(context)) }
    }

    private fun scanPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, BackgroundScanReceiver::class.java).setAction(ACTION_SCAN)
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
    }

    private fun hasPermissions(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }
    }
}
