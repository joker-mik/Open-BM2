package de.batterymonitor.app.background

import android.content.Context
import de.batterymonitor.app.HistoryStore
import de.batterymonitor.app.HistorySyncMode
import de.batterymonitor.app.HistorySyncReason
import de.batterymonitor.app.HISTORY_AUTO_FAILURE_RETRY_MS
import de.batterymonitor.app.HISTORY_AUTO_MIN_RETRY_MS
import de.batterymonitor.app.historySyncReason
import java.util.Locale

internal data class HistorySyncConfiguration(
    val mode: HistorySyncMode = HistorySyncMode.NEVER,
    val preventBufferLoss: Boolean = false,
)

/**
 * Shared by the foreground ViewModel and the background scan receiver/service.
 * Runtime state is per device. Only the explicitly selected device is auto-synced.
 */
internal object HistorySyncPreferences {
    private const val USER_PREFS = "batterymonitor_user"
    private const val KEY_MODE = "history_update_mode"
    private const val KEY_SAFETY = "history_update_buffer_safety"
    private const val KEY_SUCCESS = "history_auto_last_success"
    private const val KEY_ATTEMPT = "history_auto_last_attempt"
    private const val KEY_LEASE = "history_auto_lease_until"
    private const val KEY_LAST_OBSERVATION = "history_auto_last_observed"
    private const val KEY_LAST_STATUS = "history_auto_last_charging"
    private const val KEY_CHARGING_SEEN = "history_auto_charging_seen"
    private const val KEY_PENDING_START = "history_auto_pending_start"
    private const val KEY_PENDING_END = "history_auto_pending_end"
    private const val KEY_LAST_OUTCOME = "history_auto_last_outcome"
    private const val KEY_META_CHECKED = "history_auto_meta_initialized"
    private const val LEASE_DURATION_MS = 5L * 60_000L
    private const val MAX_ADVERTISEMENT_AGE_MS = 30_000L

    fun configuration(context: Context): HistorySyncConfiguration {
        val p = context.getSharedPreferences(USER_PREFS, Context.MODE_PRIVATE)
        return HistorySyncConfiguration(
            mode = HistorySyncMode.fromStored(p.getString(KEY_MODE, null)),
            preventBufferLoss = p.getBoolean(KEY_SAFETY, false),
        )
    }

    fun saveConfiguration(context: Context, value: HistorySyncConfiguration) {
        context.getSharedPreferences(USER_PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODE, value.mode.storedValue)
            .putBoolean(KEY_SAFETY, value.preventBufferLoss)
            .apply()
    }

    /**
     * Process only fresh, ordered observations. A queued BLE batch must never
     * resurrect an older charging state or generate a false transition.
     */
    @Synchronized
    fun onAdvertisement(
        context: Context,
        address: String,
        status: Int,
        observedAtMillis: Long,
        nowMillis: Long = System.currentTimeMillis(),
    ): HistorySyncReason? {
        if (observedAtMillis <= 0L || nowMillis - observedAtMillis !in 0L..MAX_ADVERTISEMENT_AGE_MS) return null
        val selected = context.getSharedPreferences(USER_PREFS, Context.MODE_PRIVATE)
            .getString("preferred_device_address", null)
        if (!address.equals(selected, true)) return null
        val p = devicePrefs(context, address)
        val seen = p.getLong(KEY_LAST_OBSERVATION, 0L)
        if (observedAtMillis <= seen) return null
        val charging = status == 4
        val initialized = p.getBoolean(KEY_CHARGING_SEEN, false)
        val previousCharging = p.getBoolean(KEY_LAST_STATUS, false)
        val wasPendingStart = p.getBoolean(KEY_PENDING_START, false)
        val wasPendingEnd = p.getBoolean(KEY_PENDING_END, false)
        val pendingStart = (wasPendingStart || charging && (!initialized || !previousCharging)) && charging
        val pendingEnd = wasPendingEnd || initialized && previousCharging && !charging

        p.edit()
            .putLong(KEY_LAST_OBSERVATION, observedAtMillis)
            .putBoolean(KEY_CHARGING_SEEN, true)
            .putBoolean(KEY_LAST_STATUS, charging)
            .putBoolean(KEY_PENDING_START, pendingStart)
            .putBoolean(KEY_PENDING_END, pendingEnd)
            .apply()

        val config = configuration(context)
        if (config.mode == HistorySyncMode.NEVER) return null
        val lastSuccess = if (config.preventBufferLoss && config.mode == HistorySyncMode.CHARGING) {
            bestKnownSuccess(context, address, p.getLong(KEY_SUCCESS, 0L))
        } else {
            p.getLong(KEY_SUCCESS, 0L).takeIf { it > 0L }
        }
        return historySyncReason(
            mode = config.mode,
            nowMillis = nowMillis,
            lastSeenMillis = seen.takeIf { it > 0L },
            lastAttemptMillis = p.getLong(KEY_ATTEMPT, 0L).takeIf { it > 0L },
            lastSuccessMillis = lastSuccess,
            charging = charging,
            pendingChargeStart = pendingStart,
            pendingChargeEnd = pendingEnd,
            safetyEnabled = config.preventBufferLoss,
        )
    }

    /** Bounded process-independent lease prevents overlapping UI / service sessions. */
    @Synchronized
    fun tryAcquire(
        context: Context,
        address: String,
        nowMillis: Long = System.currentTimeMillis(),
        manual: Boolean = false,
    ): Boolean {
        // A user-triggered full download is allowed even in "Never" mode and
        // does not have to wait for the automatic retry cooldown.
        if (!manual && configuration(context).mode == HistorySyncMode.NEVER) return false
        val p = devicePrefs(context, address)
        if (p.getLong(KEY_LEASE, 0L) > nowMillis) return false
        val lastAttempt = p.getLong(KEY_ATTEMPT, 0L)
        val lastSuccess = p.getLong(KEY_SUCCESS, 0L)
        val retryAfter = if (lastSuccess < lastAttempt) {
            HISTORY_AUTO_FAILURE_RETRY_MS
        } else HISTORY_AUTO_MIN_RETRY_MS
        if (!manual && lastAttempt > 0L && nowMillis - lastAttempt in 0L until retryAfter) return false
        p.edit()
            .putLong(KEY_ATTEMPT, nowMillis)
            .putLong(KEY_LEASE, nowMillis + LEASE_DURATION_MS)
            .putString(KEY_LAST_OUTCOME, "running")
            .commit()
        return true
    }

    @Synchronized
    fun isActive(context: Context, address: String): Boolean =
        devicePrefs(context, address).getLong(KEY_LEASE, 0L) > System.currentTimeMillis()

    /**
     * Called after confirmed SQLite commit, including manual history reads.
     * Device history and its anchor are the source of truth, not an attempted BLE read.
     */
    @Synchronized
    fun recordSuccessfulRead(context: Context, address: String, atMillis: Long) {
        val p = devicePrefs(context, address)
        p.edit()
            .putLong(KEY_SUCCESS, atMillis)
            .putBoolean(KEY_PENDING_START, false)
            .putBoolean(KEY_PENDING_END, false)
            .putString(KEY_LAST_OUTCOME, "success")
            .apply()
        val shared = context.getSharedPreferences(BackgroundScanReceiver.PREFS, Context.MODE_PRIVATE)
        shared.edit().putLong(
            BackgroundScanReceiver.KEY_HISTORY_SYNC_REVISION,
            maxOf(atMillis, shared.getLong(BackgroundScanReceiver.KEY_HISTORY_SYNC_REVISION, 0L) + 1),
        ).apply()
    }

    @Synchronized
    fun completeAttempt(context: Context, address: String, successful: Boolean) {
        val p = devicePrefs(context, address)
        p.edit()
            .remove(KEY_LEASE)
            .putString(KEY_LAST_OUTCOME, if (successful) "success" else "failed")
            .apply()
    }

    fun lastSuccessMillis(context: Context, address: String): Long? =
        bestKnownSuccess(context, address, devicePrefs(context, address).getLong(KEY_SUCCESS, 0L))

    fun lastOutcome(context: Context, address: String): String? =
        devicePrefs(context, address).getString(KEY_LAST_OUTCOME, null)

    @Synchronized
    private fun bestKnownSuccess(context: Context, address: String, current: Long): Long? {
        val p = devicePrefs(context, address)
        if (!p.getBoolean(KEY_META_CHECKED, false)) {
            val stored = runCatching { HistoryStore(context).latestGenerationMeta(address)?.lastSyncAtMillis }.getOrNull() ?: 0L
            p.edit()
                .putBoolean(KEY_META_CHECKED, true)
                .putLong(KEY_SUCCESS, maxOf(current, stored))
                .apply()
            return maxOf(current, stored).takeIf { it > 0L }
        }
        return current.takeIf { it > 0L }
    }

    private fun devicePrefs(context: Context, address: String) =
        BackgroundScanReceiver.devicePreferences(context, address.uppercase(Locale.ROOT))
}
