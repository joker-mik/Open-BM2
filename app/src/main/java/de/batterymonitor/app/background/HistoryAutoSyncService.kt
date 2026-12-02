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
import de.batterymonitor.app.CrankStore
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
            if (alarmOnlyPending) return START_NOT_STICKY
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
        val history = intent?.action == ACTION_SYNC
        val crankOnly = intent?.action == ACTION_CRANK
        val probe = intent?.getBooleanExtra(EXTRA_PROBE, false) == true && NotificationSettings.load(this).insufficientChargingEnabled
        val selected = getSharedPreferences("batterymonitor_user", MODE_PRIVATE)
            .getString("preferred_device_address", null)
        if (!address.equals(selected, true) ||
            (history && (HistorySyncPreferences.configuration(this).mode == de.batterymonitor.app.HistorySyncMode.NEVER ||
                !HistorySyncPreferences.isActive(this, address))) ||
            (!history && !crankOnly && (!probe || BackgroundBleMonitor.isUiVisible())) ||
            (crankOnly && BackgroundBleMonitor.isUiVisible())
        ) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (history) activeAddress = address
        createNotificationChannel()
        // Must be foreground promptly after startForegroundService. The service
        // declares connectedDevice in the manifest and requires Bluetooth permission.
        try {
            startForeground(NOTIFICATION_ID, notification(history, crankOnly))
        } catch (error: RuntimeException) {
            Log.w(TAG, "Cannot start history foreground service", error)
            if (history) HistorySyncPreferences.completeAttempt(this, address, false)
            if (probe) ChargeAlarmLog.record(this, address, "Hintergrund", "Dienststart abgelehnt", error.javaClass.simpleName)
            if (probe && Build.VERSION.SDK_INT >= 31) ChargingProbeJob.schedule(this, address)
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
                if (probe) ChargeAlarmLog.record(this@HistoryAutoSyncService, address, "Hintergrund", if (connected) "GATT verbunden" else "GATT nicht aufgebaut")
                val alarmJob = if (probe && connected) launch {
                    val result = awaitChargingProbe(ble.state, address, ble.state.value.connectionGeneration)
                    ChargeAlarmLog.record(this@HistoryAutoSyncService, address, "Hintergrund-Prüfende", result)
                } else null
                if (connected && history) {
                    val started = System.currentTimeMillis()
                    ble.readHistory(null, enrichStartDetails = false)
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
                }
                if (connected && ((history && success) || crankOnly) && ble.state.value.connected) {
                    val revision = ble.state.value.crankResultRevision
                    if (ble.readCrankTest(enrichHistory = history)) {
                        if (history) CrankAutoReadPreferences.markAttemptStarted(this@HistoryAutoSyncService, address)
                        val finished = withTimeoutOrNull(20_000L) {
                            ble.state.first { !it.crankLoading || !it.connected }
                        } ?: ble.state.value
                        if (finished.crankResultRevision > revision && finished.deviceAddress.equals(address, true)) {
                            finished.crankTest?.let { CrankStore.save(this@HistoryAutoSyncService, address, it) }
                        }
                    }
                }
                alarmJob?.join()
            } catch (error: Exception) {
                if (error !is kotlinx.coroutines.CancellationException) {
                    Log.w(TAG, "History auto sync failed", error)
                }
            } finally {
                client?.close()
                client = null
                if (history) HistorySyncPreferences.completeAttempt(applicationContext, address, success)
                activeAddress = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        alarmOnlyPending = false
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

    private fun notification(history: Boolean, crankOnly: Boolean): Notification {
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
                    when {
                        history -> "History wird über Bluetooth aktualisiert"
                        crankOnly -> "Startkurve wird vom BM2 gelesen"
                        else -> "Ladespannung wird über Bluetooth geprüft"
                    }
                } else when {
                    history -> "Updating history via Bluetooth"
                    crankOnly -> "Reading the BM2 cranking curve"
                    else -> "Checking charging voltage via Bluetooth"
                },
            )
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    companion object {
        internal var alarmOnlyPending = false
        private const val EXTRA_PROBE = "check_charging"
        private const val ACTION_PROBE = "de.batterymonitor.app.CHECK_CHARGING"
        const val ACTION_SYNC = "de.batterymonitor.app.AUTO_HISTORY_SYNC"
        const val ACTION_CRANK = "de.batterymonitor.app.AUTO_CRANK_READ"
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
        fun start(context: Context, address: String, probe: Boolean = false, history: Boolean = true,
                  crankOnly: Boolean = false): Boolean = try {
            if (!history && !crankOnly) alarmOnlyPending = true
            if (probe) ChargeAlarmLog.record(context, address, "Hintergrund", "GATT-Prüfung angefordert")
            val command = Intent(context, HistoryAutoSyncService::class.java)
                .setAction(if (crankOnly) ACTION_CRANK else if (history) ACTION_SYNC else ACTION_PROBE)
                .putExtra(EXTRA_PROBE, probe)
                .putExtra(EXTRA_ADDRESS, address)
            androidx.core.content.ContextCompat.startForegroundService(context, command)
            true
        } catch (error: RuntimeException) {
            Log.w(TAG, "Android rejected background history sync", error)
            if (history && !crankOnly) HistorySyncPreferences.completeAttempt(context, address, false)
            if (!history && !crankOnly) alarmOnlyPending = false
            if (probe) ChargeAlarmLog.record(context, address, "Hintergrund", "Android lehnt Dienststart ab", error.javaClass.simpleName)
            if (probe && Build.VERSION.SDK_INT >= 31) ChargingProbeJob.schedule(context, address) else false
        }
    }
}
