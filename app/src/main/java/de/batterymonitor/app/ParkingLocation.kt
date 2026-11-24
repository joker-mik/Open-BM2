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
import kotlinx.coroutines.flow.callbackFlow
import java.util.Locale

private const val FRESH_MS = 30_000L

internal fun parkingTransition(previous: Int, status: Int, previousAt: Long, at: Long): Boolean =
    previous == 4 && status in 1..3 && at - previousAt in 1L..FRESH_MS

internal object ParkingLocation {
    private fun prefs(context: Context, address: String) =
        context.getSharedPreferences("parking_" + address.uppercase(Locale.ROOT), Context.MODE_PRIVATE)

    // Both scan paths and the GATT callback run on the main looper.
    private val observations = mutableMapOf<String, Pair<Int, Long>>()

    fun observe(context: Context, address: String, status: Int, at: Long): Boolean {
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

    fun onSample(context: Context, address: String, status: Int, at: Long) {
        if (observe(context, address, status, at)) capture(context, address, at) {}
    }

    fun onDisconnect(context: Context, address: String, at: Long) {
        val device = prefs(context, address)
        if (at <= device.getLong("stop", 0L)) return
        device.edit().putLong("stop", at).apply()
        capture(context, address, at) {}
    }

    fun savedAt(context: Context, address: String) = callbackFlow<Long?> {
        val device = prefs(context, address)
        fun publish() { trySend(device.getLong("fix", 0L).takeIf { it > 0L }) }
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "fix" || key == null) publish()
        }
        device.registerOnSharedPreferenceChangeListener(listener)
        publish()
        awaitClose { device.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    fun coordinates(context: Context, address: String?): String? {
        val device = address?.let { prefs(context, it) } ?: return null
        // Keep the last successful fix available while a new one is pending or unavailable.
        return device.getString("coordinates", null)
    }

    @SuppressLint("MissingPermission")
    fun capture(context: Context, address: String, at: Long, done: () -> Unit) {
        val manager = context.getSystemService(LocationManager::class.java) ?: run { done(); return }
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        val handler = Handler(Looper.getMainLooper())
        var finished = false
        lateinit var listener: LocationListener
        lateinit var timeout: Runnable
        fun finish(location: Location?) {
            if (finished) return
            finished = true
            handler.removeCallbacks(timeout)
            runCatching { manager.removeUpdates(listener) }
            val device = prefs(context, address)
            if (location != null && device.getLong("stop", 0) == at) {
                device.edit().putLong("fix", at)
                    .putString("coordinates", "${location.latitude},${location.longitude}").apply()
            }
            done()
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
