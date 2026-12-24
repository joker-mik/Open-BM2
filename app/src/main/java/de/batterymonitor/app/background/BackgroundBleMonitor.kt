package de.batterymonitor.app.background

import android.Manifest
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import de.batterymonitor.app.KnownDeviceStore
import java.util.Locale

object BackgroundBleMonitor {
    const val ACTION_SCAN = "de.batterymonitor.app.BACKGROUND_BLE_SCAN"
    private const val REQUEST_CODE = 4202
    private const val TAG = "BatteryMonitor"
    private var registeredAddresses: Set<String>? = null
    private var monitoringRequested = false
    private var bluetoothReceiverRegistered = false
    @Volatile private var uiVisible = false

    fun isUiVisible(): Boolean = uiVisible

    /** Compatibility entry point: all saved devices are now monitored. */
    fun startForPreferredDevice(context: Context): Boolean = startForKnownDevices(context)

    fun startForKnownDevices(context: Context, forceRestart: Boolean = false): Boolean =
        start(context, knownAddresses(context), forceRestart)

    fun start(context: Context, address: String): Boolean {
        val normalizedAddress = address.trim().uppercase(Locale.ROOT)
        return if (BluetoothAdapter.checkBluetoothAddress(normalizedAddress)) {
            start(context, knownAddresses(context) + normalizedAddress, false)
        } else false
    }

    /** Without background location, the balanced scan can still serve the open UI. */
    @Synchronized
    fun setUiVisible(context: Context, visible: Boolean) {
        uiVisible = visible
        if (visible) ChargingProbeJob.cancel(context)
        if (visible && HistoryAutoSyncService.alarmOnlyPending) {
            runCatching { context.startService(Intent(context, HistoryAutoSyncService::class.java)
                .setAction(HistoryAutoSyncService.ACTION_CANCEL)) }
            HistoryAutoSyncService.alarmOnlyPending = false
        }
        if (!visible && !hasBackgroundPermission(context)) stop(context)
    }

    internal fun canMonitor(context: Context): Boolean =
        hasBackgroundPermission(context) && hasPermissions(context) &&
            BackgroundScanReceiver.preferredAddress(context)?.uppercase(Locale.ROOT) in knownAddresses(context)

    internal fun refreshService(context: Context, refresh: Boolean = false) {
        if (!canMonitor(context)) HistoryAutoSyncService.stopMonitoring()
        else if (uiVisible) HistoryAutoSyncService.monitor(context, refresh)
    }

    internal fun knownAddresses(context: Context): Set<String> {
        val prefs = context.getSharedPreferences("batterymonitor_user", Context.MODE_PRIVATE)
        val addresses = KnownDeviceStore(prefs).load().map { it.address } +
            listOfNotNull(prefs.getString("preferred_device_address", null))
        return addresses.map { it.trim().uppercase(Locale.ROOT) }
            .filter(BluetoothAdapter::checkBluetoothAddress)
            .toSet()
    }

    @Synchronized
    private fun start(context: Context, addresses: Set<String>, forceRestart: Boolean): Boolean {
        val app = context.applicationContext
        monitoringRequested = addresses.isNotEmpty()
        refreshService(app)
        observeBluetoothState(app)
        if (addresses.isEmpty()) {
            stop(app)
            return false
        }
        if (!hasPermissions(app)) {
            registeredAddresses = null
            Log.w(TAG, "Background BLE scan requires Bluetooth/location permissions")
            return false
        }
        return runCatching {
            val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter
            if (adapter == null || !adapter.isEnabled) {
                registeredAddresses = null
                return@runCatching false
            }
            val scanner = adapter.bluetoothLeScanner ?: return@runCatching false
            // Only trust registration state from this process. After process
            // recreation, Bluetooth restart or a scan error, register anew.
            if (!forceRestart && registeredAddresses == addresses) return@runCatching true
            val pendingIntent = scanPendingIntent(app)
            val filters = addresses.sorted().map { ScanFilter.Builder().setDeviceAddress(it).build() }
            val settings = ScanSettings.Builder()
                // Android may use LOW_POWER when the process is in background.
                // The OS owns this filtered scan; it does not need a live Activity.
                .setScanMode(ScanSettings.SCAN_MODE_BALANCED)
                .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
                .setReportDelay(0L)
                .build()
            scanner.stopScan(pendingIntent)
            registeredAddresses = null
            val error = scanner.startScan(filters, settings, pendingIntent)
            if (error != 0) {
                onScanError(app, error)
                false
            } else {
                registeredAddresses = addresses
                app.getSharedPreferences(BackgroundScanReceiver.PREFS, Context.MODE_PRIVATE)
                    .edit().remove("scan_error").apply()
                true
            }
        }.getOrElse {
            registeredAddresses = null
            Log.w(TAG, "Unable to register background BLE scan", it)
            false
        }
    }

    @Synchronized
    fun stop(context: Context) {
        monitoringRequested = false
        HistoryAutoSyncService.stopMonitoring()
        registeredAddresses = null
        val pendingIntent = scanPendingIntent(context)
        try {
            // Stopping does not require location access. In particular, clean up
            // when a user leaves the UI after declining background location.
            if (hasBluetoothPermissions(context)) {
                context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner
                    ?.stopScan(pendingIntent)
            }
        } catch (error: RuntimeException) {
            Log.w(TAG, "Unable to stop background BLE scan", error)
        } finally {
            pendingIntent.cancel()
        }
    }

    @Synchronized
    internal fun onScanError(context: Context, error: Int) {
        registeredAddresses = null
        context.getSharedPreferences(BackgroundScanReceiver.PREFS, Context.MODE_PRIVATE).edit()
            .putInt("scan_error", error)
            .putLong("scan_error_time", System.currentTimeMillis())
            .apply()
        // Do not spin in a restart loop on exhausted scan resources or throttling.
        // The next foreground entry or Bluetooth restart retries registration.
        Log.w(TAG, "Background BLE scan failed: $error")
    }

    @Synchronized
    internal fun onScanDelivery(context: Context) {
        monitoringRequested = knownAddresses(context).isNotEmpty()
        observeBluetoothState(context.applicationContext)
    }

    private fun observeBluetoothState(context: Context) {
        if (bluetoothReceiverRegistered) return
        // Application lifetime, not Activity lifetime. ACTION_STATE_CHANGED is
        // not a guaranteed manifest broadcast on modern Android.
        ContextCompat.registerReceiver(
            context,
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (intent.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
                    when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                        BluetoothAdapter.STATE_ON -> if (monitoringRequested) {
                            // OFF invalidates registration below. The UI's own
                            // receiver may already have restarted it on this ON.
                            startForKnownDevices(context)
                        }
                        BluetoothAdapter.STATE_OFF, BluetoothAdapter.STATE_TURNING_OFF -> {
                            registeredAddresses = null
                        }
                    }
                }
            },
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            // This protected system action can originate from a privileged
            // Bluetooth process; NOT_EXPORTED can miss those broadcasts.
            ContextCompat.RECEIVER_EXPORTED,
        )
        bluetoothReceiverRegistered = true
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
        // The manifest intentionally does not assert neverForLocation for BM2
        // compatibility, so fine location is needed in addition to Nearby devices.
        return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
            (uiVisible || hasBackgroundPermission(context)) && hasBluetoothPermissions(context)
    }

    private fun hasBluetoothPermissions(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED)

    fun hasBackgroundPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
}
