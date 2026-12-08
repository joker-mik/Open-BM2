package de.batterymonitor.app.background

import de.batterymonitor.app.ParkingLocation
import de.batterymonitor.app.toGattOpenReason
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import de.batterymonitor.app.protocol.ReAdvertisement
import de.batterymonitor.app.protocol.ReAdvertising
import java.util.Locale

data class BackgroundAdvertisementSnapshot(
    val address: String,
    val advertisement: ReAdvertisement,
    val receivedAtMillis: Long,
)

class BackgroundScanReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            BackgroundBleMonitor.startForKnownDevices(context, forceRestart = true)
            return
        }
        if (intent.action != BackgroundBleMonitor.ACTION_SCAN) return
        val error = intent.getIntExtra(BluetoothLeScanner.EXTRA_ERROR_CODE, 0)
        if (error != 0) {
            BackgroundBleMonitor.onScanError(context, error)
            return
        }
        BackgroundBleMonitor.onScanDelivery(context)
        val results = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableArrayListExtra(BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT, ScanResult::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra<ScanResult>(BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT)
        }.orEmpty()
        val knownAddresses = BackgroundBleMonitor.knownAddresses(context)
        val preferred = preferredAddress(context)
        val now = System.currentTimeMillis()
        val elapsedNanos = SystemClock.elapsedRealtimeNanos()

        var parkedAt: Long? = null
        for (result in results.sortedBy { it.timestampNanos }) {
            // Permission may have been revoked after the OS queued this intent.
            val address = runCatching { result.device.address.uppercase(Locale.ROOT) }.getOrNull() ?: continue
            if (address !in knownAddresses) continue
            val raw = result.scanRecord?.bytes ?: continue
            val adv = ReAdvertising.parse(raw, address) ?: continue
            val observedAt = BackgroundScanTimestamps.receivedAtMillis(result.timestampNanos, elapsedNanos, now) ?: continue
            if (!storeSnapshot(context, address, adv, observedAt, result.timestampNanos)) continue

            // Keep every known device's data, but notifications remain scoped to
            // the selected monitor. A delayed batch must not raise a fresh alarm.
            if (!address.equals(preferred, ignoreCase = true) || now - observedAt > MAX_ALERT_DELAY_MS) continue
            if (ParkingLocation.observe(context, address, adv.status, observedAt)) parkedAt = observedAt
            CrankAutoReadPreferences.observe(context, address, adv, observedAt)
            // The existing passive broadcast/alert path remains active in every
            // mode. Auto GATT is exclusively for the selected device and only
            // from fresh, ordered observations; foreground UI owns its own path.
            if (!BackgroundBleMonitor.isUiVisible()) {
                val reason = HistorySyncPreferences.onAdvertisement(
                    context, address, adv.status, observedAt, now,
                )
                val prefs = devicePreferences(context, address)
                val lastProbe = prefs.getLong("background_alarm_attempt", 0L)
                if (adv.status == 4 && lastProbe != 0L) prefs.edit().remove("background_alarm_attempt").apply()
                val probe = shouldProbeInBackground(NotificationSettings.load(context).insufficientChargingEnabled,
                    adv.status, lastProbe, now)
                val crankActive = CrankAutoReadPreferences.isActive(context, address)
                if (!crankActive && !HistoryAutoSyncService.alarmOnlyPending && reason != null && !ChargingProbeJob.pending(context) && HistorySyncPreferences.tryAcquire(context, address, now)) {
                    if (probe) prefs.edit().putLong("background_alarm_attempt", now).apply()
                    HistoryAutoSyncService.start(context, address, probe = probe, historyReason = reason.toGattOpenReason())
                } else if (!crankActive && probe && !HistoryAutoSyncService.alarmOnlyPending && !HistorySyncPreferences.isActive(context, address)) {
                    prefs.edit().putLong("background_alarm_attempt", now).apply()
                    if (Build.VERSION.SDK_INT >= 31) ChargingProbeJob.schedule(context, address)
                    else HistoryAutoSyncService.start(context, address, probe = true, history = false)
                }
                if (!crankActive && reason == null && !probe && !HistorySyncPreferences.isActive(context, address) &&
                    !HistoryAutoSyncService.alarmOnlyPending && !ChargingProbeJob.pending(context) &&
                    CrankAutoReadPreferences.isPending(context, address)) {
                    HistoryAutoSyncService.start(context, address, history = false, crankOnly = true)
                }
            }
            BackgroundAlertEvaluator.evaluate(context, adv.voltage, adv.soc, adv.status, adv.savedCrankVoltage, adv.crankStatus, observedAt)
        }
        if (preferred != null) parkedAt?.let { time ->
            val pending = goAsync()
            ParkingLocation.capture(context, preferred, time) { pending.finish() }
        }
    }

    companion object {
        const val PREFS = "batterymonitor_background"
        const val KEY_SNAPSHOT_REVISION = "snapshot_revision"
        const val KEY_HISTORY_SYNC_REVISION = "history_sync_revision"
        const val KEY_CRANK_HISTORY_REVISION = "crank_history_revision"
        // Notification freshness policy, not an assumed BM2 advertising interval.
        private const val MAX_ALERT_DELAY_MS = 30_000L

        internal fun preferredAddress(context: Context): String? =
            context.getSharedPreferences("batterymonitor_user", Context.MODE_PRIVATE)
                .getString("preferred_device_address", null)

        fun devicePreferences(context: Context, address: String): SharedPreferences =
            context.getSharedPreferences("${PREFS}_${address.uppercase(Locale.ROOT).replace(":", "")}", Context.MODE_PRIVATE)

        fun loadSnapshot(context: Context, address: String): BackgroundAdvertisementSnapshot? {
            val device = devicePreferences(context, address)
            readSnapshot(device, address)?.let { return it }
            // Preserve the last reading from versions with one global cache.
            return readSnapshot(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE), address)
        }

        @Synchronized
        fun storeSnapshot(
            context: Context,
            address: String,
            advertisement: ReAdvertisement,
            receivedAtMillis: Long,
            observedElapsedNanos: Long? = null,
        ): Boolean {
            if (receivedAtMillis <= 0L) return false
            val prefs = devicePreferences(context, address)
            val shared = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            // On the first result after upgrading, compare with the matching
            // legacy cache as well. An old queued batch must not replace it.
            val previous = if (prefs.getLong("time", 0L) > 0L ||
                !address.equals(shared.getString("address", null), ignoreCase = true)
            ) prefs else shared
            // UI observers can persist a restored reading again. Without the
            // original monotonic timestamp, the same millisecond is a duplicate,
            // not a newer sample estimated from a slightly different clock read.
            if (observedElapsedNanos == null && receivedAtMillis == previous.getLong("time", 0L)) return false
            val now = System.currentTimeMillis()
            val elapsedNanos = SystemClock.elapsedRealtimeNanos()
            val ageMillis = now - receivedAtMillis
            val observedNanos = observedElapsedNanos ?: if (ageMillis in 0..(elapsedNanos / 1_000_000L)) {
                elapsedNanos - ageMillis * 1_000_000L
            } else 0L
            val bootCount = runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1) }.getOrDefault(-1)
            if (!BackgroundScanTimestamps.isNewer(
                    observedNanos, receivedAtMillis, bootCount,
                    previous.getLong("observed_elapsed_nanos", 0L), previous.getLong("time", 0L), previous.getInt("boot_count", -1),
                )) return false
            writeSnapshot(prefs.edit(), address, advertisement, receivedAtMillis)
                .putLong("observed_elapsed_nanos", observedNanos)
                .putInt("boot_count", bootCount)
                .apply()

            val editor = shared.edit()
            if (address.equals(preferredAddress(context), ignoreCase = true)) {
                writeSnapshot(editor, address, advertisement, receivedAtMillis)
            }
            editor.putLong(KEY_SNAPSHOT_REVISION, shared.getLong(KEY_SNAPSHOT_REVISION, 0L) + 1L).apply()
            return true
        }

        private fun writeSnapshot(
            editor: SharedPreferences.Editor,
            address: String,
            adv: ReAdvertisement,
            receivedAtMillis: Long,
        ): SharedPreferences.Editor = editor
            .putString("address", address)
            .putFloat("voltage", adv.voltage)
            .putInt("soc", adv.soc)
            .putInt("status", adv.status)
            .putInt("battery_type", adv.batteryType)
            .putFloat("crank_voltage", adv.savedCrankVoltage)
            .putInt("crank_status", adv.crankStatus)
            .putInt("firmware", adv.firmware)
            .putInt("unknown15", adv.unknown15)
            .putString("plain_hex", adv.plainHex)
            .putLong("time", receivedAtMillis)

        private fun readSnapshot(prefs: SharedPreferences, address: String): BackgroundAdvertisementSnapshot? = runCatching {
            if (!address.equals(prefs.getString("address", null), ignoreCase = true)) return@runCatching null
            val time = prefs.getLong("time", 0L)
            if (time <= 0L) return@runCatching null
            BackgroundAdvertisementSnapshot(
                address,
                ReAdvertisement(
                    voltage = prefs.getFloat("voltage", 0f),
                    soc = prefs.getInt("soc", 0),
                    status = prefs.getInt("status", 0),
                    batteryType = prefs.getInt("battery_type", 0),
                    savedCrankVoltage = prefs.getFloat("crank_voltage", 0f),
                    crankStatus = prefs.getInt("crank_status", 0),
                    firmware = prefs.getInt("firmware", 0),
                    unknown15 = prefs.getInt("unknown15", 0),
                    plainHex = prefs.getString("plain_hex", "") ?: "",
                ),
                time,
            )
        }.getOrElse {
            Log.w("BatteryMonitor", "Unable to read cached background measurement", it)
            null
        }
    }
}
