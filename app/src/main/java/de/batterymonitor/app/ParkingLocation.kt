package de.batterymonitor.app

import android.annotation.SuppressLint
import android.content.SharedPreferences
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import java.io.File
import java.util.Locale

private const val FRESH_MS = 30_000L

internal fun parkingTransition(previous: Int, status: Int, previousAt: Long, at: Long): Boolean =
    previous == 4 && status in 1..3 && at - previousAt in 1L..FRESH_MS

internal object ParkingLocation {
    // Keep consent outside the parking_* namespace cleared on opt-out.
    private const val SETTINGS_PREFS = "batterymonitor_parking_settings"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_ENABLED_AT = "enabled_at"
    private val openedPreferences = mutableSetOf<String>()
    private val captures = ParkingCaptureSessions()
    private var disabledDataCleared = false

    private fun settings(context: Context) = context.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)

    private fun prefs(context: Context, address: String): SharedPreferences {
        val name = "parking_" + address.uppercase(Locale.ROOT)
        openedPreferences += name
        return context.getSharedPreferences(name, Context.MODE_PRIVATE)
    }

    @Synchronized
    fun isEnabled(context: Context): Boolean {
        val enabled = settings(context).getBoolean(KEY_ENABLED, true)
        if (!enabled && !disabledDataCleared) {
            // Resume cleanup if the previous process ended after persisting the
            // opt-out but before it had cleared every device's preferences.
            disabledDataCleared = true
            clearParkingData(context)
        }
        return enabled
    }

    fun enabled(context: Context): Flow<Boolean> = callbackFlow {
        val preferences = settings(context)
        fun publish() { trySend(isEnabled(context)) }
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == KEY_ENABLED || key == null) publish()
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        publish()
        awaitClose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    @Synchronized
    fun setEnabled(context: Context, enabled: Boolean) {
        val preferences = settings(context)
        if (enabled && isEnabled(context)) return
        if (!enabled) {
            // Persist first, so a process restart during cleanup stays opted out.
            disabledDataCleared = true
            preferences.edit().putBoolean(KEY_ENABLED, false).commit()
        }
        clearParkingData(context)
        if (enabled) {
            // A delayed BLE batch from before opt-in must not recreate a stop.
            preferences.edit().putLong(KEY_ENABLED_AT, System.currentTimeMillis())
                .putBoolean(KEY_ENABLED, true).commit()
            disabledDataCleared = false
        }
    }

    private fun clearParkingData(context: Context) {
        captures.cancelAll()
        observations.clear()
        clearSavedParking(context)
    }

    private fun clearSavedParking(context: Context) {
        val fileNames = File(context.applicationInfo.dataDir, "shared_prefs").list()?.toList().orEmpty()
        parkingPreferenceNames(fileNames, openedPreferences).forEach { name ->
            // Clear through SharedPreferences so cached instances and pending
            // writes cannot bring a deleted file's old coordinates back.
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }
    }

    private fun acceptsEvent(context: Context, at: Long): Boolean {
        val preferences = settings(context)
        return parkingEventAllowed(isEnabled(context), preferences.getLong(KEY_ENABLED_AT, 0L), at)
    }

    // Mutations and callback completion share this object's lock with opt-out.
    private val observations = mutableMapOf<String, Pair<Int, Long>>()

    @Synchronized
    fun observe(context: Context, address: String, status: Int, at: Long): Boolean {
        if (!acceptsEvent(context, at)) return false
        if (status !in 1..4 || System.currentTimeMillis() - at !in 0L..FRESH_MS) return false
        val key = address.uppercase(Locale.ROOT)
        val device = prefs(context, key)
        val previous = observations[key] ?: (device.getInt("status", 0) to device.getLong("at", 0))
        if (at <= previous.second) return false
        observations[key] = status to at
        val parked = parkingTransition(previous.first, status, previous.second, at)
        if (status != previous.first || at - device.getLong("at", 0) >= 5_000L) {
            val edit = device.edit().putInt("status", status).putLong("at", at)
            if (parked) edit.putLong("stop", at)
            edit.apply()
        }
        return parked
    }

    @Synchronized
    fun onSample(context: Context, address: String, status: Int, at: Long) {
        if (observe(context, address, status, at)) capture(context, address, at) {}
    }

    @Synchronized
    fun onDisconnect(context: Context, address: String, at: Long) {
        if (!acceptsEvent(context, at)) return
        val device = prefs(context, address)
        if (at <= device.getLong("stop", 0L)) return
        device.edit().putLong("stop", at).apply()
        capture(context, address, at) {}
    }

    fun savedAt(context: Context, address: String) = callbackFlow<Long?> {
        val device = synchronized(ParkingLocation) { prefs(context, address) }
        val preferences = settings(context)
        fun publish() {
            synchronized(ParkingLocation) {
                trySend(device.getLong("fix", 0L).takeIf { it > 0L && acceptsEvent(context, it) })
            }
        }
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "fix" || key == null) publish()
        }
        val consentListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == KEY_ENABLED || key == KEY_ENABLED_AT || key == null) publish()
        }
        device.registerOnSharedPreferenceChangeListener(listener)
        preferences.registerOnSharedPreferenceChangeListener(consentListener)
        publish()
        awaitClose {
            device.unregisterOnSharedPreferenceChangeListener(listener)
            preferences.unregisterOnSharedPreferenceChangeListener(consentListener)
        }
    }.distinctUntilChanged()

    @Synchronized
    fun coordinates(context: Context, address: String?): String? {
        if (!isEnabled(context)) return null
        val device = address?.let { prefs(context, it) } ?: return null
        val at = device.getLong("fix", 0L)
        if (at <= 0L || !acceptsEvent(context, at)) return null
        // Keep the last successful fix available while a new one is pending or unavailable.
        return device.getString("coordinates", null)
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    fun capture(context: Context, address: String, at: Long, done: () -> Unit) {
        if (!acceptsEvent(context, at)) { done(); return }
        val manager = context.getSystemService(LocationManager::class.java) ?: run { done(); return }
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        val handler = Handler(Looper.getMainLooper())
        lateinit var request: ParkingCaptureSessions.Request
        lateinit var listener: LocationListener
        lateinit var timeout: Runnable
        fun finish(location: Location?) {
            synchronized(ParkingLocation) {
                captures.finish(request) {
                    if (location != null && acceptsEvent(context, at)) {
                        val device = prefs(context, address)
                        if (device.getLong("stop", 0) == at) {
                            device.edit().putLong("fix", at)
                                .putString("coordinates", "${location.latitude},${location.longitude}").apply()
                        }
                    }
                }
            }
        }
        fun fresh(location: Location): Boolean {
            val age = (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000L
            return age in 0L..FRESH_MS && kotlin.math.abs(System.currentTimeMillis() - age - at) <= FRESH_MS
        }
        listener = object : LocationListener {
            override fun onLocationChanged(location: Location) { if (fresh(location)) finish(location) }
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
            @Deprecated("Legacy Android callback")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        timeout = Runnable { finish(null) }
        request = captures.register(
            cleanup = {
                handler.removeCallbacks(timeout)
                runCatching { manager.removeUpdates(listener) }
            },
            done = done,
        )
        val cached = providers.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .filter(::fresh).minByOrNull { if (it.hasAccuracy()) it.accuracy else Float.MAX_VALUE }
        if (cached != null) { finish(cached); return }
        val requested = providers.map { provider ->
            runCatching {
                if (!manager.isProviderEnabled(provider)) false else {
                    manager.requestLocationUpdates(provider, 0L, 0f, listener, Looper.getMainLooper())
                    true
                }
            }.getOrDefault(false)
        }
        if (true in requested) handler.postDelayed(timeout, 8_000L) else finish(null)
    }
}
