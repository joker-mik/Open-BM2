package de.batterymonitor.app

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import de.batterymonitor.app.background.BackgroundBleMonitor

/**
 * BLE permission bootstrap. The existing compatibility path intentionally does
 * not assert neverForLocation, which can filter some manufacturer advertisements.
 * Without that assertion, AOSP checks fine-location AppOps even for a PendingIntent
 * scan. Registration from background therefore needs the background location grant.
 *
 * See https://developer.android.com/develop/sensors-and-location/location/permissions/background
 * and AOSP Bluetooth ScanController.registerPiAndStartScan / Utils.checkCallerHasFineLocation.
 * GPS/network coordinates are read and stored only by the optional parking
 * feature. Disabling "Parkplatz speichern" stops capture and deletes its data.
 */
class PermissionBootstrapActivity : ComponentActivity() {
    private var mainStarted = false
    private var stage = ""

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        offerBackgroundPermission()
    }

    private val backgroundPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        openMain()
    }

    private val settingsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        openMain()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mainStarted = savedInstanceState?.getBoolean("main_started") ?: false
        stage = savedInstanceState?.getString("permission_stage") ?: ""
        if (mainStarted) {
            finish()
            return
        }
        when (stage) {
            "foreground", "background", "settings" -> return // Activity Result restores the pending request.
            "explanation" -> {
                showBackgroundExplanation()
                return
            }
        }

        val missing = requiredPermissions().filterNot(::granted)
        if (missing.isEmpty()) {
            offerBackgroundPermission()
        } else {
            stage = "foreground"
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("main_started", mainStarted)
        outState.putString("permission_stage", stage)
        super.onSaveInstanceState(outState)
    }

    private fun requiredPermissions(): List<String> = buildList {
        // Android 12+ expects coarse + fine together for precise location.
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

    private fun granted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun offerBackgroundPermission() {
        val hasBluetooth = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            (granted(Manifest.permission.BLUETOOTH_SCAN) && granted(Manifest.permission.BLUETOOTH_CONNECT))
        val prefs = getSharedPreferences("batterymonitor_user", MODE_PRIVATE)
        if (BackgroundBleMonitor.hasBackgroundPermission(this) ||
            !granted(Manifest.permission.ACCESS_FINE_LOCATION) || !hasBluetooth ||
            prefs.getBoolean("background_location_explained", false)
        ) {
            openMain()
            return
        }
        // This optional explanation is offered once. Device settings retain an
        // entry point, so declining does not cause a prompt on every app launch.
        prefs.edit().putBoolean("background_location_explained", true).apply()
        showBackgroundExplanation()
    }

    private fun showBackgroundExplanation() {
        stage = "explanation"
        val explanation = "Damit Battery Monitor bekannte Module auch bei geschlossener App erkennt, " +
            "benötigt die Bluetooth-Suche die Standortfreigabe auch im Hintergrund.\n\n" +
            "Die App nutzt GPS-Positionsdaten ausschließlich zum Speichern des Parkplatzes. " +
            "Du kannst diese Funktion im Menü unter „Parkplatz speichern“ ausschalten. " +
            "Dabei wird die gespeicherte Position gelöscht."
        val message = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            explanation + "\n\nWähle in den App-Einstellungen unter Berechtigungen → Standort die Option „" +
                packageManager.backgroundPermissionOptionLabel + "“."
        } else explanation
        AlertDialog.Builder(this)
            .setTitle("Module im Hintergrund erkennen")
            .setMessage(message)
            .setPositiveButton(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) "App-Einstellungen" else "Freigeben") { _, _ ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    stage = "settings"
                    settingsLauncher.launch(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
                    )
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    stage = "background"
                    backgroundPermissionLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                } else {
                    openMain()
                }
            }
            .setNegativeButton("Abbrechen") { _, _ -> openMain() }
            .setOnCancelListener { openMain() }
            .show()
    }

    private fun openMain() {
        if (mainStarted) return
        mainStarted = true
        stage = "done"
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
