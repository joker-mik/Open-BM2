package de.batterymonitor.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import de.batterymonitor.app.background.BackgroundBleMonitor
import de.batterymonitor.app.ble.BatteryMonitorState
import de.batterymonitor.app.ble.DisplayMeasurement
import de.batterymonitor.app.ble.MeasurementSource
import de.batterymonitor.app.ble.ScanDevice
import de.batterymonitor.app.ble.latestBatteryType
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private val MenuBackground = Color(0xFF07090C)
private val MenuPanel = Color(0xFF15191F)
private val MenuAccent = Color(0xFF4AA8FF)
private val MenuGood = Color(0xFF6BCB77)
private val MenuWarn = Color(0xFFFFB14A)
private val MenuBad = Color(0xFFFF625A)

/** Existing navigation contract retained; searching and details now stay on this page. */
@Suppress("UNUSED_PARAMETER")
@Composable
internal fun SettingsHubScreen(
    state: BatteryMonitorState,
    vm: Bm2ViewModel,
    pad: PaddingValues,
    german: Boolean,
    openDevices: () -> Unit,
    openBattery: () -> Unit,
    openDeviceInfo: () -> Unit,
) {
    DeviceMenuScreen(state, vm, pad, german, openBattery)
}

@Composable
private fun DeviceMenuScreen(
    state: BatteryMonitorState,
    vm: Bm2ViewModel,
    pad: PaddingValues,
    german: Boolean,
    openBattery: () -> Unit,
    externalScan: (() -> Unit)? = null,
) {
    fun tr(de: String, en: String) = if (german) de else en
    val preferred = vm.preferredAddress
    val known by vm.knownDevices.collectAsState()
    val displayName by vm.displayName.collectAsState()
    val saving by vm.batterySaveInProgress.collectAsState()
    val context = LocalContext.current
    var details by rememberSaveable(preferred) { mutableStateOf(false) }
    var permissionPending by remember { mutableStateOf(false) }
    var permissionDenied by remember { mutableStateOf(false) }
    // Timer makes reachability expire even when no more BLE packets arrive.
    val tick by produceState(System.currentTimeMillis()) {
        while (true) { value = System.currentTimeMillis(); delay(1_000L) }
    }
    val now = remember(tick, state) { System.currentTimeMillis() }
    val results = state.devices.filter { wasDiscovered(it.address, state.discoveredDeviceAddresses) }
        .sortedWith(compareBy<ScanDevice> { it.name.lowercase(Locale.ROOT) }.thenBy { it.address })
    val measurement = preferred?.let { state.menuMeasurement(it, now) }
    val type = state.latestBatteryType(preferred) ?: vm.preferredBatteryType
    val otherSaved = known.filterNot { it.address.equals(preferred, true) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        permissionPending = false
        permissionDenied = grants.values.any { !it }
        if (!permissionDenied) {
            vm.onDeviceInfoClosed()
            vm.scan()
        }
    }
    fun startSearch() {
        permissionDenied = false
        vm.onDeviceInfoClosed()
        if (externalScan != null) { externalScan(); return }
        permissionPending = true
        permissionLauncher.launch(if (Build.VERSION.SDK_INT >= 31) arrayOf(
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
        ) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION))
    }
    // Explicit discovery is owned by this menu. Passive monitoring is not stopped here.
    DisposableEffect(vm) {
        onDispose {
            if (vm.state.value.discoveryScanning) vm.stopScan()
            vm.onDeviceInfoClosed()
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(pad).background(MenuBackground),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "search") {
            Button(
                onClick = { if (state.discoveryScanning) vm.stopScan() else startSearch() },
                enabled = !saving && !permissionPending,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(when {
                    state.discoveryScanning -> tr("Suche beenden", "Stop search")
                    permissionPending -> tr("Berechtigung wird geprüft …", "Checking permission …")
                    else -> tr("Suchen", "Search")
                })
            }
            if (state.discoveryScanning) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        if (permissionDenied || !state.blePermissionGranted || !state.bluetoothAvailable) item(key = "radio-help") {
            Text(when {
                permissionDenied || !state.blePermissionGranted -> tr("Suchberechtigung fehlt.", "Discovery permission missing.")
                else -> tr("Bluetooth ist ausgeschaltet.", "Bluetooth is off.")
            }, color = MenuWarn, fontSize = 13.sp)
            TextButton(onClick = {
                val intent = if (!state.bluetoothAvailable && state.blePermissionGranted) Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
                    else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                context.startActivity(intent)
            }) { Text(tr("Android-Einstellungen öffnen", "Open Android settings")) }
        }
        item(key = "found-title") { MenuHeading(tr("Gefundene Geräte", "Found devices")) }
        if (results.isEmpty() && state.discoveryScanning) item(key = "found-empty") {
            MenuMessage(tr("Noch kein Gerät gefunden.", "No devices found yet."))
        }
        items(results, key = { "found-${it.address.uppercase(Locale.ROOT)}" }) { device ->
            val selected = device.address.equals(preferred, true)
            val title = known.firstOrNull { it.address.equals(device.address, true) }?.title
                ?: deviceDisplayTitle(device.address, null, device.name)
            val sample = state.menuMeasurement(device.address, now)
            DeviceSummaryCard(
                title = title,
                address = device.address,
                batteryType = device.advertisement?.batteryType?.takeIf { it in 1..3 } ?: type.takeIf { selected },
                sample = sample,
                present = stableMenuPresence(state, device.address, now),
                radioEnabled = state.bluetoothAvailable && state.blePermissionGranted,
                connected = state.connected && state.deviceAddress.equals(device.address, true),
                selected = selected,
                german = german,
                select = if (selected) null else ({ vm.onDeviceInfoClosed(); vm.selectDevice(device) }),
            )
        }
        item(key = "saved-title") { MenuHeading(tr("Gespeichertes Gerät", "Saved device")) }
        if (preferred == null) item(key = "saved-empty") {
            MenuMessage(tr("Noch kein Gerät gespeichert.", "No saved device."))
        } else {
            item(key = "saved-$preferred") {
                val present = stableMenuPresence(state, preferred, now)
                Card(colors = CardDefaults.cardColors(containerColor = MenuPanel), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text(displayName, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        PresenceLabel(present, state.bluetoothAvailable && state.blePermissionGranted,
                            state.connected && state.deviceAddress.equals(preferred, true), german,
                            connecting = state.connecting && state.deviceAddress.equals(preferred, true))
                        Text(deviceBatteryTypeName(type, german), color = Color.LightGray, fontSize = 16.sp)
                        MeasurementRow(measurement, german)
                        state.menuLastSeen(preferred)?.takeIf { !present }?.let {
                            Text("${tr("Zuletzt gesehen", "Last seen")}: ${menuDate(it)}", color = Color.Gray, fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = {
                            details = !details
                            if (!details) vm.onDeviceInfoClosed()
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (details) tr("Details ausblenden", "Hide details") else tr("Details", "Details"))
                        }
                    }
                }
            }
            if (details) item(key = "details-$preferred") {
                DeviceDetailsContent(state, vm, german, openBattery) { details = false }
            }
        }
        if (otherSaved.isNotEmpty()) {
            item(key = "other-title") { MenuHeading(tr("Weitere gespeicherte Geräte", "Other saved devices")) }
            items(otherSaved, key = { "known-${it.address.uppercase(Locale.ROOT)}" }) { device ->
                val candidate = state.devices.firstOrNull { it.address.equals(device.address, true) }
                DeviceSummaryCard(
                    title = device.title, address = device.address,
                    batteryType = candidate?.advertisement?.batteryType,
                    sample = state.menuMeasurement(device.address, now),
                    present = stableMenuPresence(state, device.address, now),
                    radioEnabled = state.bluetoothAvailable && state.blePermissionGranted,
                    connected = state.connected && state.deviceAddress.equals(device.address, true),
                    selected = false, german = german,
                    select = { vm.onDeviceInfoClosed(); vm.selectKnownDevice(device) },
                )
            }
        }
        item(key = "background") { BackgroundPermissionHint(preferred != null, german) }
    }
}

@Composable
private fun MenuHeading(title: String) { Text(title, fontWeight = FontWeight.Bold, fontSize = 19.sp, modifier = Modifier.padding(top = 6.dp)) }

@Composable
private fun MenuMessage(text: String) {
    Card(colors = CardDefaults.cardColors(containerColor = MenuPanel), modifier = Modifier.fillMaxWidth()) {
        Text(text, modifier = Modifier.padding(18.dp), color = Color.LightGray, fontSize = 14.sp)
    }
}

@Composable
private fun stableMenuPresence(state: BatteryMonitorState, address: String, now: Long): Boolean {
    val enabled = state.bluetoothAvailable && state.blePermissionGranted
    val observed = state.menuDevicePresent(address, now)
    var shown by remember(address, enabled) { mutableStateOf(observed) }
    LaunchedEffect(address, enabled, observed) {
        if (observed && !shown) delay(5_000L)
        shown = observed
    }
    return observed && shown
}

@Composable
private fun PresenceLabel(present: Boolean, radioEnabled: Boolean, connected: Boolean, german: Boolean, connecting: Boolean = false) {
    val label = when {
        !radioEnabled -> if (german) "Nicht erreichbar · Bluetooth aus / Zugriff fehlt" else "Unavailable · Bluetooth off / permission missing"
        connecting -> if (german) "Verbindung wird aufgebaut …" else "Connecting …"
        connected && present -> if (german) "Erreichbar · GATT verbunden" else "Available · GATT connected"
        present -> if (german) "In der Nähe · kürzlich empfangen" else "Nearby · recently received"
        else -> if (german) "Zurzeit nicht erreichbar" else "Currently unavailable"
    }
    Text("●  $label", color = if (present) MenuGood else Color.Gray, fontSize = 13.sp)
}

@Composable
private fun MeasurementRow(sample: DisplayMeasurement?, german: Boolean) {
    val locale = if (german) Locale.GERMANY else Locale.US
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(sample?.let { "%.2f V".format(locale, it.voltage) } ?: "– V", color = MenuAccent, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Text(sample?.let { "SOC ${it.soc} %" } ?: "SOC – %", color = MenuAccent, fontSize = 20.sp)
    }
}

@Composable
private fun DeviceSummaryCard(
    title: String, address: String, batteryType: Int?, sample: DisplayMeasurement?,
    present: Boolean, radioEnabled: Boolean, connected: Boolean, selected: Boolean,
    german: Boolean, select: (() -> Unit)?,
) {
    Card(colors = CardDefaults.cardColors(containerColor = if (selected) Color(0xFF18334C) else MenuPanel), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, modifier = Modifier.weight(1f), fontSize = 19.sp, fontWeight = FontWeight.Bold)
                if (selected) Text("✓", color = MenuAccent, fontSize = 24.sp)
            }
            PresenceLabel(present, radioEnabled, connected, german)
            Text(address, color = Color.Gray, fontSize = 12.sp)
            Text(deviceBatteryTypeName(batteryType, german), color = Color.LightGray, fontSize = 14.sp)
            MeasurementRow(sample, german)
            if (select != null) OutlinedButton(onClick = select, modifier = Modifier.fillMaxWidth()) {
                Text(if (german) "Auswählen" else "Select")
            }
        }
    }
}

@Composable
private fun DeviceDetailsContent(
    state: BatteryMonitorState, vm: Bm2ViewModel, german: Boolean,
    openBattery: () -> Unit, onDeleted: () -> Unit,
) {
    fun tr(de: String, en: String) = if (german) de else en
    val address = vm.preferredAddress ?: return
    val sameDevice = state.deviceAddress.equals(address, true)
    val adv = state.advertisement.takeIf { state.advertisementAddress.equals(address, true) }
    val firmware = state.firmware?.takeIf { sameDevice }?.version
        ?: adv?.firmware?.toLong()?.takeIf { it > 0L } ?: vm.preferredFirmware
    val ptype = state.ptype?.takeIf { sameDevice } ?: vm.preferredPtype
    val batteryType = state.latestBatteryType(address) ?: vm.preferredBatteryType
    val saving by vm.batterySaveInProgress.collectAsState()
    var confirmDelete by rememberSaveable(address) { mutableStateOf(false) }
    var refreshStartedAt by rememberSaveable(address) { mutableStateOf<Long?>(null) }
    val reading = sameDevice && (state.connecting || state.firmwareLoading)

    Card(colors = CardDefaults.cardColors(containerColor = MenuPanel), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(tr("Gerätedetails", "Device details"), fontSize = 21.sp, fontWeight = FontWeight.Bold)
            DetailValue(tr("Seriennummer (aus MAC)", "Serial identifier (from MAC)"), deviceSerialNumber(address) ?: "–")
            DetailValue("MAC", address)
            HorizontalDivider(color = Color.DarkGray)
            Text(tr("Name ändern", "Change name"), fontWeight = FontWeight.SemiBold)
            DeviceNameEditor(vm, german)
            HorizontalDivider(color = Color.DarkGray)
            DetailValue(tr("Batterietyp", "Battery type"), deviceBatteryTypeName(batteryType, german))
            OutlinedButton(onClick = openBattery, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
                Text(tr("Batterietyp ändern", "Change battery type"))
            }
            Text(tr("Zum Ändern wird eine Verbindung benötigt.", "Changing the battery type requires a connection."), color = Color.Gray, fontSize = 12.sp)
            HorizontalDivider(color = Color.DarkGray)
            DetailValue("ptype", ptype ?: tr("Noch nicht ermittelt", "Not detected yet"))
            DetailValue("Firmware", firmware?.let { "V$it" } ?: tr("Noch nicht gelesen", "Not read yet"))
            if (reading) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(if (state.connecting) tr("Verbindung wird aufgebaut …", "Connecting …")
                    else tr("Geräteinformationen werden gelesen …", "Reading device information …"), color = Color.LightGray, fontSize = 12.sp)
            }
            if (refreshStartedAt?.let { it > (state.firmwareReceivedAtMillis ?: 0L) } == true &&
                sameDevice && !state.connected && !reading && state.firmwareError == null) {
                Text(tr("Keine Verbindung.", "No connection."), color = MenuWarn, fontSize = 12.sp)
            }
            state.firmwareError?.takeIf { sameDevice }?.let {
                Text(if (german) it else "Device information could not be refreshed.", color = MenuWarn, fontSize = 12.sp)
            }
            OutlinedButton(
                onClick = { refreshStartedAt = System.currentTimeMillis(); vm.onDeviceInfoOpened() },
                enabled = !reading && !saving && !state.discoveryScanning && state.bluetoothAvailable && state.blePermissionGranted,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(tr("Geräteinformationen aktualisieren", "Refresh device information")) }
            TextButton(onClick = { confirmDelete = true }, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
                Text(tr("Gerät löschen", "Remove device"), color = MenuBad)
            }
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(tr("Gerät löschen?", "Remove device?")) },
        text = { Text(tr("Dieses Gerät aus der gespeicherten Auswahl und Hintergrundsuche entfernen? Das BM2 selbst wird nicht zurückgesetzt.", "Remove this device from saved devices and background monitoring? The BM2 itself will not be reset.")) },
        confirmButton = {
            TextButton(onClick = {
                confirmDelete = false
                if (vm.preferredAddress.equals(address, true)) {
                    vm.onDeviceInfoClosed()
                    vm.forgetPreferredDevice()
                    onDeleted()
                }
            }, enabled = !saving) { Text(tr("Löschen", "Remove"), color = MenuBad) }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(tr("Abbrechen", "Cancel")) } },
    )
}

@Composable
private fun DetailValue(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = Color.Gray, fontSize = 12.sp)
        Text(value, fontSize = 17.sp)
    }
}

@Composable
private fun DeviceNameEditor(vm: Bm2ViewModel, german: Boolean) {
    val address = vm.preferredAddress
    val storedName by vm.displayName.collectAsState()
    var savedName by rememberSaveable(address) { mutableStateOf(storedName) }
    var name by rememberSaveable(address) { mutableStateOf(storedName) }
    var savedFeedback by rememberSaveable(address) { mutableStateOf(false) }
    LaunchedEffect(storedName) {
        if (name == savedName) name = storedName
        savedName = storedName
    }
    val cleanName = name.trim().take(40)
    OutlinedTextField(value = name, onValueChange = { name = it.take(40); savedFeedback = false },
        label = { Text(if (german) "Anzeigename" else "Display name") }, singleLine = true,
        supportingText = { Text(if (german) "Leer lassen, um die Seriennummer zu verwenden."
            else "Leave empty to use the serial identifier.") },
        modifier = Modifier.fillMaxWidth())
    Button(onClick = {
        vm.renamePreferredDevice(cleanName)
        savedName = vm.preferredDisplayName
        name = savedName
        savedFeedback = true
    }, enabled = address != null && cleanName != savedName, modifier = Modifier.fillMaxWidth()) {
        Text(if (savedFeedback) { if (german) "Gespeichert" else "Saved" } else { if (german) "Name speichern" else "Save name" })
    }
}

@Composable
private fun BackgroundPermissionHint(hasDevice: Boolean, german: Boolean) {
    if (!hasDevice) return
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var allowed by remember(context) { mutableStateOf(BackgroundBleMonitor.hasBackgroundPermission(context)) }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) allowed = BackgroundBleMonitor.hasBackgroundPermission(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    if (!allowed) {
        TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }) {
            Text(if (german) "Hintergrundzugriff erlauben" else "Allow background access")
        }
    }
}

// Compatibility routes: every device-selection entry point shows the same menu.
@Composable
internal fun DeviceSelectionScreen(state: BatteryMonitorState, vm: Bm2ViewModel, pad: PaddingValues, german: Boolean, scanAll: () -> Unit) {
    var battery by rememberSaveable { mutableStateOf(false) }
    if (battery) {
        BackHandler { battery = false }
        BatteryParametersScreen(state, vm, pad, german) { battery = false }
    } else DeviceMenuScreen(state, vm, pad, german, openBattery = { battery = true }, externalScan = scanAll)
}

@Composable
internal fun DeviceInfoScreen(state: BatteryMonitorState, vm: Bm2ViewModel, pad: PaddingValues, german: Boolean, onDeleted: () -> Unit) {
    var battery by rememberSaveable { mutableStateOf(false) }
    DisposableEffect(vm) { onDispose { vm.onDeviceInfoClosed() } }
    if (battery) {
        BackHandler { battery = false }
        BatteryParametersScreen(state, vm, pad, german) { battery = false }
    } else LazyColumn(Modifier.fillMaxSize().padding(pad).background(MenuBackground), contentPadding = PaddingValues(18.dp)) {
        item { DeviceDetailsContent(state, vm, german, openBattery = { battery = true }, onDeleted = onDeleted) }
    }
}

private fun menuDate(time: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(time))

@Preview(name = "Messwerte", showBackground = true, backgroundColor = 0xFF15191F)
@Composable
private fun DeviceMeasurementsPreview() {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        MeasurementRow(DisplayMeasurement(11.80f, 20, 0, 0L, MeasurementSource.LIVE), german = true)
        MeasurementRow(DisplayMeasurement(14.90f, 100, 0, 0L, MeasurementSource.LIVE), german = true)
        MeasurementRow(null, german = true)
    }
}
