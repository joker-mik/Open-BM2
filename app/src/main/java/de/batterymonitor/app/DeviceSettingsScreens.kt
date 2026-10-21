package de.batterymonitor.app

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import de.batterymonitor.app.background.BackgroundBleMonitor
import de.batterymonitor.app.ble.BatteryMonitorState
import de.batterymonitor.app.ble.ScanDevice
import de.batterymonitor.app.ble.latestBatteryType
import de.batterymonitor.app.ble.latestMeasurement
import de.batterymonitor.app.protocol.Bm2Protocol
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private val SettingsBackground = Color(0xFF07090C)
private val SettingsPanel = Color(0xFF15191F)
private val SettingsPanel2 = Color(0xFF20262E)
private val SettingsAccent = Color(0xFF4AA8FF)
private val SettingsGood = Color(0xFF6BCB77)
private val SettingsWarn = Color(0xFFFFB14A)
private val SettingsBad = Color(0xFFFF625A)
private val DefaultSocCurve = listOf(12.90f, 12.80f, 12.70f, 12.60f, 12.50f, 12.40f, 12.30f, 12.20f, 12.10f, 12.00f, 11.90f)
// A recent radio observation confirms presence, not a measured physical distance.
private const val PRESENCE_FRESHNESS_MS = 30_000L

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
    fun tr(de: String, en: String) = if (german) de else en
    val preferred = vm.preferredAddress
    val adv = state.advertisement.takeIf {
        preferred != null && state.advertisementAddress.equals(preferred, ignoreCase = true)
    }
    val shownFirmware = state.firmware?.version
        ?: adv?.firmware?.toLong()?.takeIf { it > 0L }
        ?: vm.preferredFirmware
    val shownPtype = state.ptype
        ?: vm.preferredPtype
        ?: ptypeHint(vm.preferredBluetoothName)
    val shownBatteryType = state.latestBatteryType(preferred) ?: vm.preferredBatteryType
    val measurement = state.latestMeasurement(preferred)
    val displayName by vm.displayName.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasBackgroundPermission by remember(context) { mutableStateOf(BackgroundBleMonitor.hasBackgroundPermission(context)) }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) hasBackgroundPermission = BackgroundBleMonitor.hasBackgroundPermission(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(pad).background(SettingsBackground),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = SettingsPanel)) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (preferred == null) tr("Kein BM2 ausgewählt", "No BM2 selected") else displayName,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    if (preferred != null) Text(preferred, color = Color.Gray, fontSize = 12.sp)

                    ModuleReachability(state, preferred, german)

                    Text("ptype: " + (shownPtype ?: tr("noch nicht erkannt", "not detected yet")))
                    Text(tr("Firmware", "Firmware") + ": " + (shownFirmware?.let { "V" + it } ?: "–"))

                    if (measurement != null) {
                        Text(
                            String.format(
                                Locale.US,
                                "%.2f V · SOC %d%%",
                                measurement.voltage,
                                measurement.soc,
                            ),
                            color = SettingsAccent,
                            fontSize = 15.sp,
                        )
                        Text(
                            "${tr("Letzte Aktualisierung", "Last update")}: ${formatKnownDeviceDate(measurement.receivedAtMillis)}",
                            color = Color.LightGray,
                            fontSize = 12.sp,
                        )
                    }

                    Button(onClick = openDevices, modifier = Modifier.fillMaxWidth()) {
                        Text(if (preferred == null) tr("Gerät suchen", "Search device") else tr("Gerät neu suchen", "Search device again"))
                    }

                    if (preferred != null) {
                        OutlinedButton(
                            onClick = { if (state.connected) vm.disconnect() else vm.connectPreferred() },
                            enabled = !state.connecting,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                when {
                                    state.connected -> tr("GATT trennen", "Disconnect GATT")
                                    state.connecting -> tr("Verbinde …", "Connecting …")
                                    else -> tr("Für Einstellungen verbinden", "Connect for settings")
                                },
                            )
                        }
                    }
                }
            }
        }

        if (preferred != null) {
            if (!hasBackgroundPermission) item {
                Card(colors = CardDefaults.cardColors(containerColor = SettingsPanel)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text(tr("Hintergrundsuche", "Background monitoring"), fontWeight = FontWeight.SemiBold)
                        Text(
                            tr(
                                "Die Hintergrundsuche benötigt Standortzugriff auch bei geschlossener App. Wähle in den App-Einstellungen für den Standort „Immer zulassen“.",
                                "Background monitoring needs location access while the app is closed. Choose “Allow all the time” for location in the app settings.",
                            ),
                            color = Color.LightGray,
                            fontSize = 13.sp,
                        )
                        OutlinedButton(
                            onClick = {
                                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(tr("App-Einstellungen", "App settings"))
                        }
                    }
                }
            }
            item { Text(tr("Gerätename", "Device name"), fontSize = 19.sp, fontWeight = FontWeight.Bold) }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = SettingsPanel)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        DeviceNameEditor(vm, german)
                    }
                }
            }

            item { Text(tr("Batterietyp", "Battery type"), fontSize = 19.sp, fontWeight = FontWeight.Bold) }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = SettingsPanel)) {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            shownBatteryType?.let { batteryTypeShortLabel(it, german) } ?: tr("Unbekannt", "Unknown"),
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Button(onClick = openBattery, modifier = Modifier.fillMaxWidth()) {
                            Text(tr("Batterietyp ändern", "Change battery type"))
                        }
                    }
                }
            }

            item {
                OutlinedButton(onClick = openDeviceInfo, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Details", "Details"))
                }
            }

            item {
                Text(
                    tr(
                        "Bekannte Module werden auch im Hintergrund gesucht. Der letzte Messwert bleibt sichtbar, bis ein neuer Wert empfangen wird.",
                        "Known modules are also monitored in the background. The last measurement stays visible until a new value arrives.",
                    ),
                    color = Color.Gray,
                    fontSize = 12.sp,
                )
            }
        }
    }
}

@Composable
private fun ModuleReachability(state: BatteryMonitorState, address: String?, german: Boolean) {
    fun tr(de: String, en: String) = if (german) de else en
    val sameDevice = address != null && state.deviceAddress.equals(address, ignoreCase = true)
    val connected = sameDevice && state.connected
    val seenAt = state.lastSeenAtMillis.takeIf { sameDevice }
    val now by produceState(System.currentTimeMillis(), seenAt, connected) {
        value = System.currentTimeMillis()
        if (!connected && seenAt != null) {
            val untilStale = seenAt + PRESENCE_FRESHNESS_MS - value
            if (untilStale >= 0L) {
                delay(untilStale + 1L)
                value = System.currentTimeMillis()
            }
        }
    }
    val recentlySeen = seenAt != null && now - seenAt in 0..PRESENCE_FRESHNESS_MS
    val reachable = state.blePermissionGranted && state.bluetoothAvailable && (connected || recentlySeen)
    val label = when {
        address == null -> tr("Kein Modul ausgewählt", "No module selected")
        !state.blePermissionGranted -> tr("Bluetooth-Zugriff fehlt", "Bluetooth permission required")
        !state.bluetoothAvailable -> tr("Bluetooth ausgeschaltet", "Bluetooth is off")
        reachable -> tr("Modul in Reichweite", "Module in range")
        state.scanning && seenAt == null -> tr("Modul wird gesucht …", "Searching for module …")
        state.scanning -> tr("Modul zurzeit nicht erreichbar", "Module currently unreachable")
        else -> tr("Reichweite unbekannt", "Range unknown")
    }
    Text(label, color = if (reachable) SettingsGood else Color.LightGray)
    if (!reachable && seenAt != null) {
        Text(
            "${tr("Zuletzt gesehen", "Last seen")}: ${formatKnownDeviceDate(seenAt)}",
            color = Color.Gray,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun DeviceNameEditor(vm: Bm2ViewModel, german: Boolean) {
    fun tr(de: String, en: String) = if (german) de else en
    val address = vm.preferredAddress
    val storedName by vm.displayName.collectAsState()
    var savedName by remember(address) { mutableStateOf(storedName) }
    var name by remember(address) { mutableStateOf(storedName) }
    var savedFeedback by remember(address) { mutableStateOf(false) }

    LaunchedEffect(storedName) {
        if (name == savedName) name = storedName
        savedName = storedName
    }
    val cleanName = name.trim().take(40)
    val canSave = address != null && cleanName.isNotEmpty() && cleanName != savedName
    OutlinedTextField(
        value = name,
        onValueChange = { name = it.take(40); savedFeedback = false },
        label = { Text(tr("Anzeigename", "Display name")) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Button(
        onClick = {
            vm.renamePreferredDevice(cleanName)
            savedName = cleanName
            name = cleanName
            savedFeedback = true
        },
        enabled = canSave,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(if (savedFeedback) tr("Gespeichert", "Saved") else tr("Name speichern", "Save name"))
    }
}

@Composable
private fun SettingsMenuRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).background(SettingsPanel).padding(horizontal = 20.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = Color.LightGray, fontSize = 13.sp)
        }
        Text("›", fontSize = 30.sp, color = Color.Gray)
    }
}

@Composable
internal fun DeviceSelectionScreen(
    state: BatteryMonitorState,
    vm: Bm2ViewModel,
    pad: PaddingValues,
    german: Boolean,
    scanAll: () -> Unit,
) {
    fun tr(de: String, en: String) = if (german) de else en
    val preferred = vm.preferredAddress
    val knownDevices by vm.knownDevices.collectAsState()

    LazyColumn(
        Modifier.fillMaxSize().padding(pad).background(SettingsBackground),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(tr("BM2 suchen", "Search BM2"), fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        item {
            Text(
                tr(
                    "Wie die Original-App: angezeigt werden nur Battery Monitor, ZX-1689 und Li Battery Monitor. Ein moderner Daten-Broadcast ist für die Geräteerkennung nicht erforderlich.",
                    "Like the original app: only Battery Monitor, ZX-1689 and Li Battery Monitor are shown. Modern data advertising is not required for discovery.",
                ),
                color = Color.LightGray,
                fontSize = 13.sp,
            )
        }

        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = scanAll, enabled = !state.connecting, modifier = Modifier.weight(1f)) {
                    Text(tr("Suche starten", "Start search"))
                }
                if (state.scanning) {
                    OutlinedButton(onClick = vm::stopScan, modifier = Modifier.weight(1f)) {
                        Text(tr("Stoppen", "Stop"))
                    }
                }
            }
        }
        if (state.scanning) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }

        item { SectionLabel(tr("Gefundene Geräte", "Found devices")) }
        if (state.devices.isEmpty()) {
            item {
                EmptyDeviceCard(
                    if (state.scanning) tr("Suche läuft …", "Searching …")
                    else tr("Noch kein unterstütztes BM2 gefunden", "No supported BM2 found yet"),
                )
            }
        } else {
            items(state.devices, key = { "found-${it.address}" }) { device ->
                DeviceCandidateCard(
                    device = device,
                    title = device.name,
                    bluetoothName = device.name,
                    address = device.address,
                    ptype = if (device.address.equals(preferred, true)) {
                        state.ptype ?: vm.preferredPtype ?: ptypeHint(device.name)
                    } else {
                        ptypeHint(device.name)
                    },
                    firmware = device.advertisement?.firmware?.toLong()?.takeIf { it > 0L }
                        ?: if (device.address.equals(preferred, true)) vm.preferredFirmware else null,
                    batteryType = device.advertisement?.batteryType?.takeIf { it in 1..3 }
                        ?: if (device.address.equals(preferred, true)) vm.preferredBatteryType else null,
                    selected = device.address.equals(preferred, true),
                    german = german,
                    onClick = { vm.selectDevice(device) },
                )
            }
        }

        if (knownDevices.isNotEmpty()) {
            item { SectionLabel(tr("Gespeicherte Geräte", "Saved devices")) }
            items(knownDevices, key = { "saved-${it.address}" }) { device ->
                val selected = device.address.equals(preferred, true)
                val seen = state.devices.firstOrNull { it.address.equals(device.address, true) }
                val adv = seen?.advertisement
                    ?: state.advertisement.takeIf { state.advertisementAddress.equals(device.address, true) }
                DeviceCandidateCard(
                    device = seen,
                    title = device.title,
                    bluetoothName = device.bluetoothName,
                    address = device.address,
                    ptype = state.ptype?.takeIf { state.deviceAddress.equals(device.address, true) }
                        ?: (if (selected) vm.preferredPtype else null)
                        ?: ptypeHint(device.bluetoothName),
                    firmware = adv?.firmware?.toLong()?.takeIf { it > 0L }
                        ?: (if (selected) vm.preferredFirmware else null)
                        ?: state.firmware?.version?.takeIf { state.deviceAddress.equals(device.address, true) },
                    batteryType = adv?.batteryType?.takeIf { it in 1..3 }
                        ?: (if (selected) vm.preferredBatteryType else null)
                        ?: state.batteryType?.typeNormalized?.takeIf { state.deviceAddress.equals(device.address, true) },
                    selected = selected,
                    german = german,
                    onClick = { vm.selectKnownDevice(device) },
                )
            }
        }

        item {
            Text(
                tr(
                    "Ausgewählte Module bleiben gespeichert und werden auch im Hintergrund gesucht. Tippe auf ein gespeichertes Gerät, um seine Messwerte anzuzeigen.",
                    "Selected modules stay saved and are monitored in the background. Tap a saved device to show its measurements.",
                ),
                color = Color.Gray,
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun DeviceCandidateCard(
    device: ScanDevice?,
    title: String,
    bluetoothName: String?,
    address: String,
    ptype: String?,
    firmware: Long?,
    batteryType: Int?,
    selected: Boolean,
    german: Boolean,
    onClick: () -> Unit,
) {
    fun tr(de: String, en: String) = if (german) de else en
    val adv = device?.advertisement
    Card(
        colors = CardDefaults.cardColors(containerColor = if (selected) Color(0xFF18334C) else SettingsPanel2),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    if (!bluetoothName.isNullOrBlank() && bluetoothName != title) {
                        Text(bluetoothName, color = Color.Gray, fontSize = 12.sp)
                    }
                    Text(address, color = Color.Gray, fontSize = 12.sp)
                }
                Text(if (selected) "✓" else "›", fontSize = 26.sp, color = if (selected) SettingsAccent else Color.Gray)
            }
            Text("ptype: " + (ptype ?: tr("nach GATT-Erkennung", "after GATT detection")), color = Color.LightGray, fontSize = 13.sp)
            Text(tr("Firmware", "Firmware") + ": " + (firmware?.let { "V" + it } ?: tr("unbekannt", "unknown")), color = Color.LightGray, fontSize = 13.sp)
            val shownBatteryType = batteryType ?: adv?.batteryType?.takeIf { it in 1..3 }
            Text(
                tr("Batterieart", "Battery type") + ": " +
                    (shownBatteryType?.let { batteryTypeShortLabel(it, german) } ?: tr("unbekannt", "unknown")),
                color = if (shownBatteryType != null) SettingsAccent else Color.Gray,
                fontSize = 13.sp,
            )
        }
    }
}

private fun ptypeHint(bleName: String?): String? = when {
    bleName.equals("Li Battery Monitor", ignoreCase = true) -> "bm2li"
    bleName.equals("Battery Monitor", ignoreCase = true) -> "batterymonitor2 / bm2ch852"
    bleName.equals("ZX-1689", ignoreCase = true) -> "batterymonitor2 / bm2ch852"
    else -> null
}

@Composable
private fun EmptyDeviceCard(text: String) {
    Card(colors = CardDefaults.cardColors(containerColor = SettingsPanel2), modifier = Modifier.fillMaxWidth()) {
        Text(text, color = Color.Gray, modifier = Modifier.fillMaxWidth().padding(22.dp))
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, color = Color.LightGray, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
}

@Composable
internal fun DeviceInfoScreen(
    state: BatteryMonitorState,
    vm: Bm2ViewModel,
    pad: PaddingValues,
    german: Boolean,
    onDeleted: () -> Unit,
) {
    fun tr(de: String, en: String) = if (german) de else en
    val preferred = vm.preferredAddress
    DisposableEffect(vm, preferred) {
        vm.onDeviceInfoOpened()
        onDispose { vm.onDeviceInfoClosed() }
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(pad).background(SettingsBackground),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = SettingsPanel)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(tr("Gerätename", "Device name"), fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    DeviceNameEditor(vm, german)
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = SettingsPanel)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(tr("Technische Daten", "Technical data"), fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    if (state.firmwareLoading || state.connecting) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(tr("Geräteinformationen werden aktualisiert …", "Refreshing device information …"), color = Color.LightGray, fontSize = 12.sp)
                    }
                    Text("MAC: ${vm.preferredAddress ?: "–"}")
                    Text("ptype: " + (state.ptype ?: vm.preferredPtype ?: ptypeHint(vm.preferredBluetoothName) ?: "–"))
                    Text(
                        state.firmware?.let { "Firmware " + it.version + " · 0x" + it.versionHex }
                            ?: state.advertisement?.firmware?.takeIf { it > 0 }?.let { "Firmware V" + it + " · Broadcast" }
                            ?: vm.preferredFirmware?.let { "Firmware V" + it }
                            ?: tr("Firmware: noch nicht gelesen", "Firmware: not read yet"),
                    )
                    Text("History: ${state.historyCount ?: state.history.size} ${tr("Slots", "slots")}")
                    state.historyLastUpdatedMillis?.let { Text("${tr("History-Stand", "History updated")}: ${formatKnownDeviceDate(it)}", color = Color.LightGray) }
                    state.firmwareError?.let { error ->
                        Text(
                            if (german) error else "Device information could not be refreshed. The last received data is still shown.",
                            color = SettingsWarn,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }
        if (vm.preferredAddress != null) {
            item {
                TextButton(
                    onClick = { vm.forgetPreferredDevice(); onDeleted() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(tr("Gerät aus Battery Monitor löschen", "Remove device from Battery Monitor"), color = SettingsBad)
                }
            }
        }
    }
}

@Composable
internal fun BatteryParametersScreen(
    state: BatteryMonitorState,
    vm: Bm2ViewModel,
    pad: PaddingValues,
    german: Boolean,
    onCancel: () -> Unit,
) {
    fun tr(de: String, en: String) = if (german) de else en
    val preferred = vm.preferredAddress
    val saving by vm.batterySaveInProgress.collectAsState()
    val saveError by vm.batterySaveError.collectAsState()
    val saveCompleted by vm.batterySaveCompleted.collectAsState()

    DisposableEffect(vm, preferred) {
        vm.onBatteryParametersOpened()
        onDispose { vm.onBatteryParametersClosed() }
    }

    val deviceType = state.latestBatteryType(preferred) ?: vm.preferredBatteryType
    val deviceCustom = state.batteryType?.customTypeNormalized?.takeIf { it in 1..2 } ?: 2
    val confirmedCurve = state.socCurve?.voltages?.takeIf { it.size == 11 }
    var selectedType by remember(preferred) { mutableStateOf(deviceType) }
    var customMode by remember(preferred) { mutableIntStateOf(deviceCustom) }
    var curve by remember(preferred) { mutableStateOf(confirmedCurve ?: DefaultSocCurve) }
    var edited by remember(preferred) { mutableStateOf(false) }
    var saveRequested by remember(preferred) { mutableStateOf(false) }
    var savedFeedback by remember(preferred) { mutableStateOf(false) }
    var observedSave by remember(preferred) { mutableLongStateOf(saveCompleted) }

    // Refresh the initial selection only while no local changes are being edited.
    // Disconnects and late device replies must not overwrite an unsaved draft.
    LaunchedEffect(deviceType, deviceCustom, confirmedCurve) {
        if (!edited && !saving) {
            selectedType = deviceType
            customMode = deviceCustom
            curve = confirmedCurve ?: DefaultSocCurve
        }
    }
    LaunchedEffect(saveCompleted) {
        if (saveRequested && saveCompleted != observedSave) {
            edited = false
            saveRequested = false
            savedFeedback = true
            selectedType = deviceType
            customMode = deviceCustom
            curve = confirmedCurve ?: DefaultSocCurve
        }
        observedSave = saveCompleted
    }

    val usesCurve = selectedType == 3 && customMode == 2
    val curveChanged = usesCurve && !sameSocCurve(curve, confirmedCurve)
    val hasChanges = selectedType != null && (
        selectedType != deviceType ||
            (selectedType == 3 && customMode != deviceCustom) ||
            curveChanged
        )
    val editable = state.connected && state.batteryConfigFresh && !state.batteryConfigLoading && !saving &&
        !state.firmwareLoading && !state.historyLoading && !state.crankLoading && state.chargePhase == 0
    val validCurve = !usesCurve || (curve.size == 11 && curve.all { it.isFinite() && it in 8f..16f })

    fun markEdited() {
        edited = true
        savedFeedback = false
    }
    fun chooseType(type: Int) {
        selectedType = type
        markEdited()
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(pad).background(SettingsBackground),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text(
                when {
                    saving -> tr("Einstellungen werden gespeichert …", "Saving settings …")
                    state.connected && state.batteryConfigLoading -> tr("Batterieparameter werden geladen …", "Loading battery parameters …")
                    state.connected -> tr("Änderungen werden erst mit Speichern übernommen.", "Changes are applied when you save.")
                    state.connecting -> tr("Batterieparameter werden geladen …", "Loading battery parameters …")
                    else -> tr("BM2 zurzeit nicht verbunden. Letzte Einstellungen werden angezeigt.", "BM2 is currently disconnected. The last settings are shown.")
                },
                color = if (state.connected) SettingsGood else Color.LightGray,
                fontSize = 13.sp,
            )
        }

        if (state.batteryConfigLoading || saving) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        item {
            Text(
                "${tr("Aktueller Batterietyp", "Current battery type")}: ${deviceType?.let { batteryTypeShortLabel(it, german) } ?: tr("noch nicht bekannt", "not known yet")}",
                color = Color.LightGray,
                fontSize = 14.sp,
            )
        }
        val error = saveError ?: state.batteryConfigError
        if (error != null) item {
            Text(
                if (saveError != null || german) error else "Battery settings could not be refreshed. Your changes have been kept.",
                color = SettingsWarn,
                fontSize = 13.sp,
            )
        }

        item {
            Text(tr("Batterietyp", "Battery type"), fontWeight = FontWeight.Bold, fontSize = 20.sp)
        }
        item {
            BatteryTypeButton(
                text = tr("Blei-Säure Batterie", "Lead-acid battery"),
                selected = selectedType == 1,
                enabled = editable,
            ) { chooseType(1) }
        }
        item {
            BatteryTypeButton(text = tr("AGM-Batterie", "AGM battery"), selected = selectedType == 2, enabled = editable) { chooseType(2) }
        }
        item {
            BatteryTypeButton(text = tr("Benutzerdefinierter Akku", "Custom battery"), selected = selectedType == 3, enabled = editable) { chooseType(3) }
        }

        if (selectedType == 3) {
            item {
                Text(tr("Benutzerdefinierter Modus", "Custom mode"), fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.padding(top = 4.dp))
            }
            item {
                CustomModeCard(
                    title = tr("Intelligenter Batteriealgorithmus", "Intelligent battery algorithm"),
                    description = tr("Das BM2 berechnet den Batteriestand mit seinem internen Algorithmus.", "The BM2 calculates state of charge with its internal algorithm."),
                    selected = customMode == 1,
                    enabled = editable,
                ) {
                    customMode = 1
                    markEdited()
                }
            }
            item {
                CustomModeCard(
                    title = tr("Spannung entspricht Leistung", "Voltage corresponds to charge"),
                    description = tr("SOC wird anhand der unten definierten Spannungskennlinie zugeordnet.", "SOC follows the voltage table defined below."),
                    selected = customMode == 2,
                    enabled = editable,
                ) {
                    customMode = 2
                    markEdited()
                }
            }
        }

        if (selectedType == 3 && customMode == 2) {
            item {
                Text(tr("Entsprechungstabelle für SOC und Spannung", "SOC / voltage table"), fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.padding(top = 8.dp))
            }
            if (confirmedCurve == null && !edited) item {
                Text(
                    tr("Die gespeicherte Kennlinie wurde noch nicht geladen.", "The saved voltage table has not been loaded yet."),
                    color = Color.LightGray,
                    fontSize = 13.sp,
                )
            }
            if (confirmedCurve != null || edited) items((0..10).toList(), key = { "soc-$it" }) { index ->
                val soc = 100 - index * 10
                val value = curve.getOrElse(index) { DefaultSocCurve[index] }
                SocVoltageRow(
                    soc = soc,
                    voltage = value,
                    enabled = editable,
                    onMinus = {
                        curve = curve.toMutableList().also { it[index] = (value - 0.01f).coerceIn(8.00f, 16.00f) }
                        markEdited()
                    },
                    onPlus = {
                        curve = curve.toMutableList().also { it[index] = (value + 0.01f).coerceIn(8.00f, 16.00f) }
                        markEdited()
                    },
                )
            }
            item {
                OutlinedButton(
                    onClick = { curve = DefaultSocCurve; markEdited() },
                    enabled = editable,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(tr("Standardwerte einsetzen", "Use default values"))
                }
            }
        }

        item {
            Button(
                onClick = {
                    val type = selectedType ?: return@Button
                    saveRequested = true
                    savedFeedback = false
                    vm.saveBatteryParameters(type, if (type == 3) customMode else 1, curve.takeIf { curveChanged })
                },
                enabled = editable && hasChanges && validCurve,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    when {
                        saving -> tr("Wird gespeichert …", "Saving …")
                        savedFeedback -> tr("Gespeichert", "Saved")
                        else -> tr("Einstellungen speichern", "Save settings")
                    },
                )
            }
        }
        item {
            OutlinedButton(onClick = onCancel, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
                Text(tr("Abbrechen", "Cancel"))
            }
        }
    }
}

private fun sameSocCurve(first: List<Float>, second: List<Float>?): Boolean =
    second != null && first.size == second.size && first.zip(second).all { (a, b) ->
        (a * 100f).roundToInt() == (b * 100f).roundToInt()
    }

@Composable
private fun BatteryTypeButton(text: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    if (selected) {
        Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().height(58.dp)) { Text(text, fontSize = 17.sp) }
    } else {
        OutlinedButton(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().height(58.dp)) { Text(text, fontSize = 17.sp) }
    }
}

@Composable
private fun CustomModeCard(title: String, description: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = if (selected) Color(0xFF18334C) else SettingsPanel2),
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick),
    ) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = if (selected) SettingsAccent else Color.White, fontWeight = FontWeight.Bold)
                Text(description, color = Color.LightGray, fontSize = 13.sp)
            }
            Text(if (selected) "●" else "○", color = if (selected) SettingsAccent else Color.Gray, fontSize = 24.sp)
        }
    }
}

@Composable
private fun SocVoltageRow(
    soc: Int,
    voltage: Float,
    enabled: Boolean,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = SettingsPanel2), modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("$soc%", fontSize = 19.sp, modifier = Modifier.weight(0.8f))
            TextButton(onClick = onMinus, enabled = enabled) { Text("−", fontSize = 24.sp) }
            Text("≥ %.2f V".format(Locale.US, voltage), fontSize = 19.sp, modifier = Modifier.weight(1.3f))
            TextButton(onClick = onPlus, enabled = enabled) { Text("+", fontSize = 24.sp) }
        }
    }
}

private fun batteryTypeShortLabel(type: Int, german: Boolean): String = when (type) {
    1 -> if (german) "Blei-Säure Batterie" else "Lead-acid battery"
    2 -> "AGM"
    3 -> if (german) "Benutzerdefiniert" else "Custom"
    else -> if (german) "Unbekannt" else "Unknown"
}

private fun formatKnownDeviceDate(time: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(time))
