package de.batterymonitor.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/**
 * Compatibility permission bootstrap for BM2 BLE discovery.
 *
 * The original BM2 app asks for location before scanning. Although modern
 * Android exposes Bluetooth scan/connect as "Nearby devices", some devices
 * still behave more reliably when the app also holds location permission and
 * does not declare BLUETOOTH_SCAN as neverForLocation. Battery Monitor does not use or
 * store GPS/location data; the permission is requested solely for BLE discovery
 * compatibility.
 */
class PermissionBootstrapActivity : ComponentActivity() {
    private var mainStarted = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        openMain()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val missing = requiredPermissions().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missing.isEmpty()) {
            openMain()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun requiredPermissions(): List<String> = buildList {
        // Request coarse + fine together; Android 12+ expects the pair when
        // precise location is requested.
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun openMain() {
        if (mainStarted) return
        mainStarted = true
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
