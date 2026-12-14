package de.batterymonitor.app.background

import android.content.Context
import android.content.SharedPreferences
import de.batterymonitor.app.HistoryChargingEdges
import de.batterymonitor.app.HISTORY_AUTO_MIN_RETRY_MS
import de.batterymonitor.app.HISTORY_CONTACT_GAP_MS
import de.batterymonitor.app.HistoryStore
import de.batterymonitor.app.HistorySyncMode
import de.batterymonitor.app.HistorySyncReason
import de.batterymonitor.app.historySyncReason
import de.batterymonitor.app.automaticHistoryReasonAllowed
import java.util.Locale

internal data class HistorySyncConfiguration(
    val mode: HistorySyncMode = HistorySyncMode.CHARGING,
    val preventBufferLoss: Boolean = true,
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
    private const val KEY_EDGE_OBSERVED = "history_auto_edge_observed"
    private const val KEY_START_AT = "history_auto_start_at"
    private const val KEY_END_AT = "history_auto_end_at"
    private const val KEY_ATTEMPTED_EDGE_AT = "history_auto_attempted_edge_at"
    private const val KEY_LAST_OUTCOME = "history_auto_last_outcome"
    private const val KEY_REACHABLE_PENDING = "history_auto_reachable_pending"
    private const val KEY_META_CHECKED = "history_auto_meta_initialized"
    private const val LEASE_DURATION_MS = 5L * 60_000L
    private const val MAX_ADVERTISEMENT_AGE_MS = 30_000L

    fun configuration(context: Context): HistorySyncConfiguration {
        val p = context.getSharedPreferences(USER_PREFS, Context.MODE_PRIVATE)
        return HistorySyncConfiguration(
            mode = HistorySyncMode.fromStored(p.getString(KEY_MODE, null)),
            preventBufferLoss = p.getBoolean(KEY_SAFETY, HistorySyncConfiguration().preventBufferLoss),
        )
    }

    @Synchronized
    fun saveConfiguration(context: Context, value: HistorySyncConfiguration) {
        val previous = configuration(context)
        val user = context.getSharedPreferences(USER_PREFS, Context.MODE_PRIVATE)
        user.edit().putString(KEY_MODE, value.mode.storedValue)
            .putBoolean(KEY_SAFETY, value.preventBufferLoss).apply()
        if (previous.mode != value.mode) {
            user.getString("preferred_device_address", null)?.let { address ->
                // Keep persisted samples and their last successful sync. New
                // mode starts from a fresh observation, not an old queued edge.
                devicePrefs(context, address).edit().writeEdges(HistoryChargingEdges())
                    .remove(KEY_LAST_OBSERVATION).remove(KEY_ATTEMPT).remove(KEY_REACHABLE_PENDING).apply()
                CrankAutoReadPreferences.resetForModeChange(context, address)
            }
        }
    }

    private fun edges(p: SharedPreferences): HistoryChargingEdges {
        val legacySeen = p.getLong(KEY_LAST_OBSERVATION, 0L)
        val observed = p.getLong(KEY_EDGE_OBSERVED, legacySeen)
        return HistoryChargingEdges(
            charging = if (p.getBoolean(KEY_CHARGING_SEEN, false)) p.getBoolean(KEY_LAST_STATUS, false) else null,
            observedAt = observed,
            startAt = p.getLong(KEY_START_AT, if (p.getBoolean(KEY_PENDING_START, false)) observed else 0L),
            endAt = p.getLong(KEY_END_AT, if (p.getBoolean(KEY_PENDING_END, false)) observed else 0L),
            attemptedEdgeAt = p.getLong(KEY_ATTEMPTED_EDGE_AT, 0L),
        )
    }

    private fun SharedPreferences.Editor.writeEdges(value: HistoryChargingEdges) =
        putLong(KEY_EDGE_OBSERVED, value.observedAt)
            .putBoolean(KEY_CHARGING_SEEN, value.charging != null)
            .putBoolean(KEY_LAST_STATUS, value.charging == true)
            .putLong(KEY_START_AT, value.startAt).putLong(KEY_END_AT, value.endAt)
            .putBoolean(KEY_PENDING_START, value.startAt > 0L)
            .putBoolean(KEY_PENDING_END, value.endAt > 0L)
            .putLong(KEY_ATTEMPTED_EDGE_AT, value.attemptedEdgeAt)

    /** F5 observes charging edges while advertising may be suspended; it
     * only records state and never starts another GATT connection itself. */
    @Synchronized
    fun observeLiveStatus(context: Context, address: String, status: Int, at: Long) {
        if (System.currentTimeMillis() - at !in 0L..MAX_ADVERTISEMENT_AGE_MS) return
        val p = devicePrefs(context, address)
        val old = edges(p)
        val updated = old.observe(status, at, configuration(context).mode)
        if (updated != old) p.edit().writeEdges(updated).apply()
    }

    @Synchronized
    fun hasUnattemptedChargingStart(context: Context, address: String): Boolean =
        configuration(context).mode == HistorySyncMode.CHARGING &&
            edges(devicePrefs(context, address)).isNew(HistorySyncReason.CHARGING_STARTED)

    /** Fresh ordered advertising determines whether an actual operation is due. */
    @Synchronized
    fun onAdvertisement(
        context: Context,
        address: String,
        status: Int,
        observedAtMillis: Long,
        nowMillis: Long = System.currentTimeMillis(),
    ): HistorySyncReason? {
        if (status !in 1..4 || observedAtMillis <= 0L ||
            nowMillis - observedAtMillis !in 0L..MAX_ADVERTISEMENT_AGE_MS) return null
        val selected = context.getSharedPreferences(USER_PREFS, Context.MODE_PRIVATE)
            .getString("preferred_device_address", null)
        if (!address.equals(selected, true)) return null
        val p = devicePrefs(context, address)
        val seen = p.getLong(KEY_LAST_OBSERVATION, 0L)
        if (observedAtMillis <= seen) return null
        val old = edges(p)
        if (observedAtMillis < old.observedAt) return null
        val config = configuration(context)
        val updated = old.observe(status, observedAtMillis, config.mode)
        p.edit().putLong(KEY_LAST_OBSERVATION, observedAtMillis).writeEdges(updated).apply()
        if (config.mode == HistorySyncMode.NEVER) return null
        val lastSuccess = if (config.preventBufferLoss && config.mode == HistorySyncMode.CHARGING) {
            bestKnownSuccess(context, address, p.getLong(KEY_SUCCESS, 0L))
        } else {
            p.getLong(KEY_SUCCESS, 0L).takeIf { it > 0L }
        }
        val charging = updated.charging == true
        // Both F5 and a confirmed read show continued contact while the
        // monitor may suspend advertising during a long GATT download.
        val lastContact = maxOf(seen, old.observedAt, lastSuccess ?: 0L)
        val pendingReachability = config.mode == HistorySyncMode.ALWAYS &&
            (p.getBoolean(KEY_REACHABLE_PENDING, false) || lastContact <= 0L ||
                observedAtMillis - lastContact > HISTORY_CONTACT_GAP_MS)
        if (pendingReachability) p.edit().putBoolean(KEY_REACHABLE_PENDING, true).apply()
        val edge = if (charging) HistorySyncReason.CHARGING_STARTED else HistorySyncReason.CHARGING_ENDED
        return historySyncReason(
            mode = config.mode,
            nowMillis = nowMillis,
            lastSeenMillis = lastContact.takeIf { it > 0L },
            lastAttemptMillis = p.getLong(KEY_ATTEMPT, 0L).takeIf { it > 0L },
            lastSuccessMillis = lastSuccess,
            charging = charging,
            pendingChargeStart = updated.startAt > 0L,
            pendingChargeEnd = updated.endAt > 0L,
            safetyEnabled = config.preventBufferLoss,
            newChargeEdge = updated.isNew(edge),
            pendingReachability = pendingReachability,
        )
    }

    /** Bounded process-independent lease prevents overlapping UI / service sessions. */
    @Synchronized
    fun tryAcquire(
        context: Context,
        address: String,
        nowMillis: Long = System.currentTimeMillis(),
        manual: Boolean = false,
        reason: HistorySyncReason? = null,
        trackHistoryAttempt: Boolean = true,
    ): Boolean {
        // A user-triggered full download is allowed even in "Never" mode and
        // does not have to wait for the automatic retry cooldown.
        val config = configuration(context)
        if (!manual && !automaticHistoryReasonAllowed(config.mode, reason, config.preventBufferLoss)) return false
        val p = devicePrefs(context, address)
        if (p.getLong(KEY_LEASE, 0L) > nowMillis) return false
        val currentEdges = edges(p)
        val edgeReason = reason == HistorySyncReason.CHARGING_STARTED || reason == HistorySyncReason.CHARGING_ENDED
        if (!manual && edgeReason && currentEdges.edgeAt(reason) == 0L) return false
        val lastAttempt = p.getLong(KEY_ATTEMPT, 0L)
        if (!manual && lastAttempt > 0L && nowMillis - lastAttempt in 0L until HISTORY_AUTO_MIN_RETRY_MS &&
            !currentEdges.isNew(reason)) return false
        val editor = p.edit()
        // E6-only manual refresh takes the same lease without moving the history retry clock.
        if (manual && !trackHistoryAttempt) return editor.putLong(KEY_LEASE, nowMillis + LEASE_DURATION_MS).commit()
        if (!manual && config.mode == HistorySyncMode.ALWAYS && reason == HistorySyncReason.REACHABLE)
            editor.putBoolean(KEY_REACHABLE_PENDING, true)
        return editor
            .writeEdges(currentEdges.markAttempt(reason))
            .putLong(KEY_ATTEMPT, nowMillis)
            .putLong(KEY_LEASE, nowMillis + LEASE_DURATION_MS)
            .putString(KEY_LAST_OUTCOME, "running")
            .commit()
    }

    @Synchronized
    fun isActive(context: Context, address: String): Boolean =
        devicePrefs(context, address).getLong(KEY_LEASE, 0L) > System.currentTimeMillis()

    /**
     * Called after confirmed SQLite commit, including manual history reads.
     * Device history and its anchor are the source of truth, not an attempted BLE read.
     */
    @Synchronized
    fun recordSuccessfulRead(context: Context, address: String, atMillis: Long, coveredThroughMillis: Long) {
        val p = devicePrefs(context, address)
        p.edit()
            .writeEdges(edges(p).coveredThrough(coveredThroughMillis))
            .remove(KEY_REACHABLE_PENDING)
            .putLong(KEY_SUCCESS, atMillis)
            .putString(KEY_LAST_OUTCOME, "success")
            .apply()
        val shared = context.getSharedPreferences(BackgroundScanReceiver.PREFS, Context.MODE_PRIVATE)
        shared.edit().putLong(
            BackgroundScanReceiver.KEY_HISTORY_SYNC_REVISION,
            maxOf(atMillis, shared.getLong(BackgroundScanReceiver.KEY_HISTORY_SYNC_REVISION, 0L) + 1),
        ).apply()
    }

    @Synchronized
    fun completeAttempt(context: Context, address: String, successful: Boolean, recordOutcome: Boolean = true) {
        val editor = devicePrefs(context, address).edit().remove(KEY_LEASE)
        if (recordOutcome) editor.putString(KEY_LAST_OUTCOME, if (successful) "success" else "failed")
        editor.apply()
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
