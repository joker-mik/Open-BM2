package de.batterymonitor.app.background

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import de.batterymonitor.app.ble.BatteryMonitorBleClient
import de.batterymonitor.app.ble.BatteryMonitorState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A short foreground connected-device service: GATT -> E8/E9 -> E7/E3 -> optional E6 -> close.
 * No permanently open BLE connection and no promise of unrestricted background execution.
 */
class HistoryAutoSyncService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var client: BatteryMonitorBleClient? = null
    private var activeAddress: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            job?.cancel()
            stopSelf()
            return START_NOT_STICKY
        }
        if (job?.isActive == true) return START_NOT_STICKY
        val address = intent?.getStringExtra(EXTRA_ADDRESS)?.uppercase()
        if (address == null || !BluetoothAdapter.checkBluetoothAddress(address)) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val selected = getSharedPreferences("batterymonitor_user", MODE_PRIVATE)
            .getString("preferred_device_address", null)
        if (!address.equals(selected, true) ||
            HistorySyncPreferences.configuration(this).mode == de.batterymonitor.app.HistorySyncMode.NEVER ||
            !HistorySyncPreferences.isActive(this, address)
        ) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        activeAddress = address
        createNotificationChannel()
        // Must be foreground promptly after startForegroundService. The service
        // declares connectedDevice in the manifest and requires Bluetooth permission.
        try {
            startForeground(NOTIFICATION_ID, notification())
        } catch (error: RuntimeException) {
            Log.w(TAG, "Cannot start history foreground service", error)
            HistorySyncPreferences.completeAttempt(this, address, false)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        job = scope.launch {
            var success = false
            try {
                val ble = BatteryMonitorBleClient(applicationContext)
                client = ble
                val preferredName = getSharedPreferences("batterymonitor_user", MODE_PRIVATE)
                    .getString("preferred_device_bt_name", "Battery Monitor") ?: "Battery Monitor"
                ble.connectAddress(address, preferredName)
                val connected = withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
                    ble.state.first { s ->
                        s.connected || (!s.connecting && !s.connected)
                    }
                }?.connected == true
                if (connected) {
                    val started = System.currentTimeMillis()
                    ble.readHistory()
                    val finished: BatteryMonitorState? = withTimeoutOrNull(HISTORY_TIMEOUT_MS) {
                        ble.state.first { s ->
                            (s.historyLastUpdatedMillis ?: 0L) >= started && !s.historyLoading ||
                                !s.connected ||
                                (!s.historyLoading && !s.batteryConfigLoading &&
                                    (s.batteryConfigError != null || s.statusText.contains("History abgebrochen") ||
                                        s.statusText.contains("Keine Antwort")))
                        }
                    }
                    success = finished?.connected == true &&
                        (finished.historyLastUpdatedMillis ?: 0L) >= started
                    if (success) {
                        // Allow E6 enrichment started immediately after the SQLite merge.
                        delay(300L)
                        if (ble.state.value.crankLoading) {
                            withTimeoutOrNull(6_000L) { ble.state.first { !it.crankLoading } }
                        }
                    }
                }
            } catch (error: Exception) {
                if (error !is kotlinx.coroutines.CancellationException) {
                    Log.w(TAG, "History auto sync failed", error)
                }
            } finally {
                client?.close()
                client = null
                HistorySyncPreferences.completeAttempt(applicationContext, address, success)
                activeAddress = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        job?.cancel()
        client?.close()
        activeAddress?.let { HistorySyncPreferences.completeAttempt(applicationContext, it, false) }
        scope.cancel()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "History-Synchronisierung", NotificationManager.IMPORTANCE_LOW),
            )
        }
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, de.batterymonitor.app.MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Battery Monitor")
            .setContentText(
                if (java.util.Locale.getDefault().language.equals("de", true)) {
                    "History wird über Bluetooth aktualisiert"
                } else "Updating history via Bluetooth",
            )
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    companion object {
        const val ACTION_SYNC = "de.batterymonitor.app.AUTO_HISTORY_SYNC"
        const val ACTION_CANCEL = "de.batterymonitor.app.CANCEL_AUTO_HISTORY_SYNC"
        const val EXTRA_ADDRESS = "device_address"
        private const val CHANNEL_ID = "history_auto_sync"
        private const val NOTIFICATION_ID = 2107
        private const val CONNECT_TIMEOUT_MS = 25_000L
        private const val HISTORY_TIMEOUT_MS = 240_000L
        private const val TAG = "HistoryAutoSync"

        /**
         * A PendingIntent BLE scan may be allowed to launch a connected-device
         * foreground service in background; Android can still deny the request.
         * The receiver handles that denial without claiming a successful sync.
         */
        fun start(context: Context, address: String): Boolean = try {
            val command = Intent(context, HistoryAutoSyncService::class.java)
                .setAction(ACTION_SYNC)
                .putExtra(EXTRA_ADDRESS, address)
            androidx.core.content.ContextCompat.startForegroundService(context, command)
            true
        } catch (error: RuntimeException) {
            Log.w(TAG, "Android rejected background history sync", error)
            HistorySyncPreferences.completeAttempt(context, address, false)
            false
        }
    }
}
