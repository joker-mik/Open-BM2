package de.batterymonitor.app.background

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import de.batterymonitor.app.GattOpenCause
import de.batterymonitor.app.GattOpenReason
import de.batterymonitor.app.ble.BatteryMonitorBleClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class ChargingProbeJob : JobService() {
    private var task: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val address = params.extras.getString(ADDRESS) ?: return false
        if (BackgroundBleMonitor.isUiVisible() || HistorySyncPreferences.isActive(this, address) ||
            !address.equals(BackgroundScanReceiver.preferredAddress(this), true) ||
            CrankAutoReadPreferences.isActive(this, address) ||
            !ChargingLossPreferences.canOpenGatt(this, address)) {
            ChargeAlarmLog.record(this, address, "Hintergrund-Job", "Prüfung inzwischen überholt")
            return false
        }
        val startedAt = ChargingLossPreferences.claim(this, address) ?: return false
        task = CoroutineScope(Dispatchers.Main).launch {
            var client: BatteryMonitorBleClient? = null
            try {
                ChargeAlarmLog.record(applicationContext, address, "Hintergrund-Job", "Gestartet")
                val ble = BatteryMonitorBleClient(applicationContext)
                client = ble
                ble.connectAddress(address, "Battery Monitor", GattOpenCause(GattOpenReason.CHARGING_CHECK, background = true))
                val connected = withTimeoutOrNull(25_000L) {
                    ble.state.first { it.connected || !it.connecting }
                }
                val result = if (connected?.connected == true) {
                    ChargeAlarmLog.record(applicationContext, address, "Hintergrund-Job", "GATT verbunden")
                    awaitChargingProbe(ble.state, address, connected.connectionGeneration, startedAt)
                } else "GATT nicht aufgebaut"
                ChargeAlarmLog.record(applicationContext, address, "Hintergrund-Prüfende", result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: RuntimeException) {
                ChargeAlarmLog.record(applicationContext, address, "Hintergrund-Job", "Fehler", error.javaClass.simpleName)
            } finally {
                client?.close()
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        task?.cancel()
        params.extras.getString(ADDRESS)?.let {
            ChargeAlarmLog.record(this, it, "Hintergrund-Job", "Unterbrochen",
                if (Build.VERSION.SDK_INT >= 31) "Grund ${params.stopReason}" else "")
        }
        return false
    }

    override fun onDestroy() {
        task?.cancel()
        super.onDestroy()
    }

    companion object {
        private const val ID = 2108
        private const val ADDRESS = "address"

        internal fun pending(context: Context) =
            context.getSystemService(JobScheduler::class.java).getPendingJob(ID) != null

        internal fun cancel(context: Context) {
            context.getSystemService(JobScheduler::class.java).cancel(ID)
        }

        internal fun schedule(context: Context, address: String): Boolean {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (scheduler.getPendingJob(ID)?.extras?.getString(ADDRESS) == address) return true
            val builder = JobInfo.Builder(ID, ComponentName(context, ChargingProbeJob::class.java))
                .setExtras(PersistableBundle().apply { putString(ADDRESS, address) })
            val expedited = Build.VERSION.SDK_INT >= 31 &&
                scheduler.schedule(builder.setExpedited(true).build()) == JobScheduler.RESULT_SUCCESS
            val accepted = expedited || scheduler.schedule(JobInfo.Builder(ID, ComponentName(context, ChargingProbeJob::class.java))
                .setExtras(PersistableBundle().apply { putString(ADDRESS, address) })
                .setMinimumLatency(0L).build()) == JobScheduler.RESULT_SUCCESS
            val reason = when {
                expedited -> "Eilauftrag eingeplant"
                accepted -> "Regulär eingeplant"
                else -> "Einplanung abgelehnt"
            }
            ChargeAlarmLog.record(context, address, "Hintergrund-Job", reason)
            return accepted
        }
    }
}
