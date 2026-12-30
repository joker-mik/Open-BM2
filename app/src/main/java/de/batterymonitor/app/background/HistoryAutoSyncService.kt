package de.batterymonitor.app.background

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import de.batterymonitor.app.ParkingLocation
import android.os.Build
import android.os.IBinder
import android.util.Log
import de.batterymonitor.app.HistorySyncReason
import de.batterymonitor.app.AutomaticCrankRead
import de.batterymonitor.app.automaticCrankRead
import de.batterymonitor.app.automaticHistoryReasonAllowed
import de.batterymonitor.app.ble.BatteryMonitorBleClient
import de.batterymonitor.app.HistorySyncRead
import de.batterymonitor.app.HistorySyncReader
import de.batterymonitor.app.runAutomaticHistorySync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import de.batterymonitor.app.ble.historyPercent
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keep the filtered scan in a foreground service. Each GATT read remains bounded.
 * No permanently open BLE connection and no promise of unrestricted background execution.
 */
class HistoryAutoSyncService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var progressJob: Job? = null
    private var client: BatteryMonitorBleClient? = null
    private var activeAddress: String? = null
    private var activeCrankAddress: String? = null
    private var activeCrankReservation: Long? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStart = startId
        if (intent?.action == ACTION_MONITOR) {
            if (BackgroundBleMonitor.canMonitor(this)) {
                monitoring = true
                if (promote(monitorNotification())) {
                    running = this
                    return START_NOT_STICKY
                }
                monitoring = false
                running = null
            }
            if (job?.isActive != true) finishRequest()
            return START_NOT_STICKY
        }
        return handleRequest(intent)
    }

    private var latestStart = 0
    private var monitoring = false

    private fun promote(value: Notification): Boolean {
        createNotificationChannel()
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val device = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                val location = monitoring && ParkingLocation.isEnabled(this) &&
                    BackgroundBleMonitor.hasBackgroundPermission(this)
                if (location) {
                    try {
                        startForeground(NOTIFICATION_ID, value, device or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
                    } catch (error: SecurityException) {
                        Log.w(TAG, "Location unavailable, keeping device monitoring", error)
                        startForeground(NOTIFICATION_ID, value, device)
                    }
                } else startForeground(NOTIFICATION_ID, value, device)
            } else startForeground(NOTIFICATION_ID, value)
            true
        } catch (error: RuntimeException) {
            Log.w(TAG, "Cannot promote BLE service", error)
            false
        }
    }

    private fun monitorNotification(): Notification {
        val german = java.util.Locale.getDefault().language == "de"
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("Battery Monitor")
            .setContentText(if (german) "Bluetooth-Überwachung aktiv" else "Bluetooth monitoring active")
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 0,
                Intent(this, de.batterymonitor.app.MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()
    }

    private fun finishRequest() {
        alarmOnlyPending = false
        if (monitoring && BackgroundBleMonitor.canMonitor(this) && promote(monitorNotification())) return
        monitoring = false
        running = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(latestStart)
    }

    private fun handleRequest(intent: Intent?): Int {
        if (intent?.action == ACTION_CANCEL) {
            if (alarmOnlyPending && activeAddress == null && activeCrankReservation == null && !BackgroundBleMonitor.isUiVisible()) return START_NOT_STICKY
            if (job?.isActive == true) job?.cancel() else finishRequest()
            return START_NOT_STICKY
        }
        val address = intent?.getStringExtra(EXTRA_ADDRESS)?.uppercase()
        val reservation = intent?.getLongExtra(EXTRA_CRANK_RESERVATION, 0L)?.takeIf { it > 0L }
        if (job?.isActive == true) {
            if (intent?.action == ACTION_SYNC && address != null && !address.equals(activeAddress, true)) {
                HistorySyncPreferences.completeAttempt(this, address, false)
            }
            if (address != null && reservation != null && reservation != activeCrankReservation) {
                CrankAutoReadPreferences.release(this, address, reservation)
            }
            return START_NOT_STICKY
        }
        if (address == null || !BluetoothAdapter.checkBluetoothAddress(address)) {
            finishRequest()
            return START_NOT_STICKY
        }
        val history = intent?.action == ACTION_SYNC
        val crankOnly = intent?.action == ACTION_CRANK
        val reason = HistorySyncReason.entries.firstOrNull { it.name == intent?.getStringExtra(EXTRA_HISTORY_REASON) }
        val config = HistorySyncPreferences.configuration(this)
        val expectedMode = intent?.getStringExtra(EXTRA_MODE)
        val probe = intent?.getBooleanExtra(EXTRA_PROBE, false) == true &&
            ChargingLossPreferences.canOpenGatt(this, address)
        val selected = getSharedPreferences("batterymonitor_user", MODE_PRIVATE)
            .getString("preferred_device_address", null)
        if (!address.equals(selected, true) ||
            (history && (expectedMode != config.mode.storedValue ||
                !automaticHistoryReasonAllowed(config.mode, reason, config.preventBufferLoss) ||
                !HistorySyncPreferences.isActive(this, address))) ||
            (!history && !crankOnly && (!probe || BackgroundBleMonitor.isUiVisible() ||
                HistorySyncPreferences.isActive(this, address) || CrankAutoReadPreferences.isActive(this, address))) ||
            (crankOnly && (BackgroundBleMonitor.isUiVisible() ||
                HistorySyncPreferences.isActive(this, address) ||
                reservation == null || !CrankAutoReadPreferences.ownsReservation(this, address, reservation)))
        ) {
            if (history && HistorySyncPreferences.isActive(this, address))
                HistorySyncPreferences.completeAttempt(this, address, false)
            if (reservation != null) CrankAutoReadPreferences.release(this, address, reservation)
            finishRequest()
            return START_NOT_STICKY
        }
        if (history) activeAddress = address
        if (crankOnly) {
            activeCrankAddress = address
            activeCrankReservation = reservation
        }
        if (!promote(notification(history, crankOnly))) {
            activeAddress = null
            if (history) HistorySyncPreferences.completeAttempt(this, address, false)
            if (reservation != null) CrankAutoReadPreferences.release(this, address, reservation)
            activeCrankAddress = null
            activeCrankReservation = null
            if (probe) ChargeAlarmLog.record(this, address, "Hintergrund", "Dienststart abgelehnt")
            if (probe && Build.VERSION.SDK_INT >= 31) ChargingProbeJob.schedule(this, address)
            finishRequest()
            return START_NOT_STICKY
        }

        val probeStartedAt = if (probe) ChargingLossPreferences.claim(this, address) else null
        if (!history && !crankOnly && probeStartedAt == null) {
            finishRequest()
            return START_NOT_STICKY
        }
        job = scope.launch {
            var success = false
            try {
                val ble = BatteryMonitorBleClient(applicationContext)
                client = ble
                progressJob = if (history) scope.launch {
                    ble.state.collect { snapshot ->
                        val percent = if (snapshot.historyLoading)
                            historyPercent(snapshot.historyReceivedBytes, snapshot.historyRequestedCount)
                        else null
                        _progress.value = percent?.let { address to it }
                    }
                } else null
                val preferredName = getSharedPreferences("batterymonitor_user", MODE_PRIVATE)
                    .getString("preferred_device_bt_name", "Battery Monitor") ?: "Battery Monitor"
                ble.connectAddress(address, preferredName)
                val connected = withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
                    ble.state.first { s ->
                        s.connected || (!s.connecting && !s.connected)
                    }
                }?.connected == true
                if (probe) ChargeAlarmLog.record(this@HistoryAutoSyncService, address, "Hintergrund", if (connected) "GATT verbunden" else "GATT nicht aufgebaut")
                val alarmJob = if (probeStartedAt != null && connected) launch {
                    val result = awaitChargingProbe(ble.state, address, ble.state.value.connectionGeneration, probeStartedAt)
                    ChargeAlarmLog.record(this@HistoryAutoSyncService, address, "Hintergrund-Prüfende", result)
                } else null
                if (connected && history) {
                    val currentConfig = HistorySyncPreferences.configuration(this@HistoryAutoSyncService)
                    val crankRead = automaticCrankRead(currentConfig.mode, reason,
                        CrankAutoReadPreferences.isPending(this@HistoryAutoSyncService, address))
                    val generation = ble.state.value.connectionGeneration
                    val reader = object : HistorySyncReader {
                        override val state = ble.state
                        override fun startRead(read: HistorySyncRead): Boolean {
                            val latest = HistorySyncPreferences.configuration(this@HistoryAutoSyncService)
                            if (latest.mode != config.mode ||
                                !automaticHistoryReasonAllowed(latest.mode, reason, latest.preventBufferLoss)) return false
                            return when (read) {
                                HistorySyncRead.DEVICE_INFO -> false
                                HistorySyncRead.HISTORY -> ble.readHistory(null)
                                HistorySyncRead.LATEST_START -> ble.readCrankTest(
                                    enrichHistory = crankRead == AutomaticCrankRead.AFTER_HISTORY,
                                    automatic = true, allowWithoutPending = crankRead == AutomaticCrankRead.AFTER_HISTORY)
                            }
                        }
                    }
                    success = runAutomaticHistorySync(address, generation, reader,
                        crankRead = crankRead,
                        timeoutMillis = HISTORY_TIMEOUT_MS)
                }
                if (connected && crankOnly && ble.state.value.connected &&
                    CrankAutoReadPreferences.isPending(this@HistoryAutoSyncService, address) &&
                    ble.readCrankTest(automatic = true)) {
                    withTimeoutOrNull(20_000L) { ble.state.first { !it.crankLoading || !it.connected } }
                }
                alarmJob?.join()
            } catch (error: Exception) {
                if (error !is kotlinx.coroutines.CancellationException) {
                    Log.w(TAG, "History auto sync failed", error)
                }
            } finally {
                progressJob?.cancel()
                progressJob = null
                _progress.value = null
                client?.close()
                client = null
                if (history) HistorySyncPreferences.completeAttempt(applicationContext, address, success)
                if (reservation != null) CrankAutoReadPreferences.release(applicationContext, address, reservation)
                activeCrankAddress = null
                activeCrankReservation = null
                activeAddress = null
                finishRequest()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        monitoring = false
        if (running === this) running = null
        alarmOnlyPending = false
        job?.cancel()
        client?.close()
        activeCrankAddress?.let { address -> activeCrankReservation?.let {
            CrankAutoReadPreferences.release(applicationContext, address, it)
        } }
        activeCrankAddress = null
        activeCrankReservation = null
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
        // Both receiver and service run on the main looper. Dispatch to an
        // existing instance without asking Android to start a new FGS at lock.
        private var running: HistoryAutoSyncService? = null
        private const val ACTION_MONITOR = "de.batterymonitor.app.MONITOR"

        internal fun monitor(context: Context, refresh: Boolean = false) {
            if (running != null && !refresh) return
            runCatching {
                androidx.core.content.ContextCompat.startForegroundService(context,
                    Intent(context, HistoryAutoSyncService::class.java).setAction(ACTION_MONITOR))
            }.onFailure { Log.w(TAG, "Cannot start Bluetooth monitoring", it) }
        }

        internal fun cancelProbe(context: Context) {
            val service = running
            if (service == null) context.stopService(Intent(context, HistoryAutoSyncService::class.java))
            else if (service.activeAddress == null && service.activeCrankReservation == null) service.job?.cancel()
        }

        internal fun stopMonitoring() {
            val service = running ?: return
            running = null
            service.monitoring = false
            if (service.job?.isActive != true) service.finishRequest()
        }

        private val _progress = MutableStateFlow<Pair<String, Int>?>(null)
        internal val progress = _progress.asStateFlow()
        internal var alarmOnlyPending = false
        private const val EXTRA_PROBE = "check_charging"
        private const val EXTRA_HISTORY_REASON = "history_sync_reason"
        private const val EXTRA_MODE = "history_sync_mode"
        private const val EXTRA_CRANK_RESERVATION = "crank_reservation"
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
        internal fun start(context: Context, address: String, probe: Boolean = false, history: Boolean = true,
                  crankOnly: Boolean = false, historyReason: HistorySyncReason? = null): Boolean {
            val reservation = if (crankOnly) {
                CrankAutoReadPreferences.reserve(context, address) ?: return false
            } else null
            return try {
            if (!history && !crankOnly) alarmOnlyPending = true
            if (probe) ChargeAlarmLog.record(context, address, "Hintergrund", "GATT-Prüfung angefordert")
            val command = Intent(context, HistoryAutoSyncService::class.java)
                .setAction(if (crankOnly) ACTION_CRANK else if (history) ACTION_SYNC else ACTION_PROBE)
                .putExtra(EXTRA_PROBE, probe)
                .putExtra(EXTRA_ADDRESS, address)
                .putExtra(EXTRA_HISTORY_REASON, historyReason?.name)
                .putExtra(EXTRA_MODE, HistorySyncPreferences.configuration(context).mode.storedValue)
            if (reservation != null) command.putExtra(EXTRA_CRANK_RESERVATION, reservation)
            val service = running
            if (service != null) service.handleRequest(command)
            else androidx.core.content.ContextCompat.startForegroundService(context, command)
            true
        } catch (error: RuntimeException) {
            Log.w(TAG, "Android rejected background history sync", error)
            if (reservation != null) CrankAutoReadPreferences.release(context, address, reservation)
            if (history && !crankOnly) HistorySyncPreferences.completeAttempt(context, address, false)
            if (!history && !crankOnly) alarmOnlyPending = false
            if (probe) ChargeAlarmLog.record(context, address, "Hintergrund", "Android lehnt Dienststart ab", error.javaClass.simpleName)
            if (probe && Build.VERSION.SDK_INT >= 31) ChargingProbeJob.schedule(context, address) else false
            }
        }
    }
}
