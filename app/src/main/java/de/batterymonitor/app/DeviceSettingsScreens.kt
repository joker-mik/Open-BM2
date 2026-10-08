package de.batterymonitor.app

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.batterymonitor.app.ble.BatteryMonitorState
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private val SettingsBackground = Color(0xFF07090C)
private val SettingsPanel = Color(0xFF15191F)
private val SettingsAccent = Color(0xFF4AA8FF)
internal val DefaultSocCurve = listOf(12.90f, 12.80f, 12.70f, 12.60f, 12.50f, 12.40f, 12.30f, 12.20f, 12.10f, 12.00f, 11.90f)

@Composable
internal fun measurementClock(): Long {
    val now by produceState(System.currentTimeMillis()) {
        while (true) { value = System.currentTimeMillis(); delay(250L) }
    }
    return now
}

@Composable
internal fun OperationFeedback(vm: Bm2ViewModel) {
    val busy by vm.operationBusy.collectAsState()
    val message by vm.operationMessage.collectAsState()
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
}

@Composable
internal fun SettingsHubScreen(
    state: BatteryMonitorState, vm: Bm2ViewModel, pad: PaddingValues, german: Boolean,
    openDevices: () -> Unit, openBattery: () -> Unit, openDeviceInfo: () -> Unit,
) {
    fun tr(de: String, en: String) = if (german) de else en
    val revision by vm.profileRevision.collectAsState()
    val preferred = remember(revision) { vm.preferredAddress }
    val displayName = remember(revision) { vm.preferredDisplayName }
    val config by vm.batteryConfiguration.collectAsState()
    val measurement = latestMeasurement(state, preferred)
    val fresh = measurement?.isFresh(measurementClock()) == true
    val type = config?.type ?: state.advertisement?.takeIf { state.advertisementAddress.equals(preferred, true) }?.batteryType
        ?: vm.preferredBatteryType
    var name by rememberSaveable(preferred) { mutableStateOf(displayName) }
    var nameSaved by remember { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize().padding(pad).background(SettingsBackground), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = SettingsPanel), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (preferred == null) tr("Mein Gerät", "My device") else displayName, style = MaterialTheme.typography.titleLarge)
                    Text(
                        if (preferred == null) tr("Noch kein Gerät ausgewählt", "No device selected")
                        else if (fresh) tr("Messwerte werden empfangen", "Receiving measurements")
                        else tr("Keine aktuellen Messwerte", "No current measurements"),
                        color = if (fresh) SettingsAccent else Color.LightGray,
                    )
                    if (preferred != null) {
                        Text(if (fresh) "%.2f V".format(Locale.getDefault(), measurement!!.voltage) else "— V", fontSize = 36.sp, fontWeight = FontWeight.Medium)
                        Text(if (fresh) "${measurement!!.soc} %" else "— %", style = MaterialTheme.typography.titleMedium)
                        measurement?.let { Text(tr("Zuletzt: ", "Last received: ") + formatKnownDeviceDate(it.receivedAtMillis), style = MaterialTheme.typography.bodySmall, color = Color.LightGray) }
                    } else Button(onClick = openDevices) { Text(tr("Gerät hinzufügen", "Add device")) }
                }
            }
        }
        if (preferred != null) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = SettingsPanel)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(value = name, onValueChange = { name = it.take(40); nameSaved = false }, label = { Text(tr("Anzeigename", "Display name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        TextButton(onClick = { vm.renamePreferredDevice(name); nameSaved = true }, enabled = name.isNotBlank()) { Text(if (nameSaved) tr("Name gespeichert", "Name saved") else tr("Name speichern", "Save name")) }
                        SettingsMenuRow(tr("Batterietyp", "Battery type"), type?.let { batteryTypeShortLabel(it, german) } ?: tr("Auswählen", "Select"), openBattery)
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(tr("Geräteauswahl", "Device selection"), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = openDevices) { Text(tr("Gerät suchen", "Find device")) }
                }
            }
            item { SettingsMenuRow(tr("Technische Details", "Technical details"), tr("Geräteinformationen und Verwaltung", "Device information and management"), openDeviceInfo) }
        }
    }
}

@Composable
private fun SettingsMenuRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = Color.LightGray)
            Text(subtitle, style = MaterialTheme.typography.bodyLarge)
        }
        Text("›", fontSize = 28.sp, color = SettingsAccent, modifier = Modifier.padding(start = 12.dp))
    }
}

@Composable
internal fun DeviceSelectionScreen(
    state: BatteryMonitorState, vm: Bm2ViewModel, pad: PaddingValues, german: Boolean,
    onSelected: () -> Unit, scanAll: () -> Unit,
) {
    fun tr(de: String, en: String) = if (german) de else en
    val preferred = vm.preferredAddress
    LaunchedEffect(Unit) { scanAll() }
    DisposableEffect(Unit) { onDispose { vm.stopScan() } }
    LazyColumn(Modifier.fillMaxSize().padding(pad).background(SettingsBackground), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Text(tr("Wähle dein Gerät in der Nähe.", "Choose your nearby device."), color = Color.LightGray) }
        item {
            if (state.discovering) OutlinedButton(onClick = vm::stopScan, modifier = Modifier.fillMaxWidth()) { Text(tr("Suche stoppen", "Stop search")) }
            else Button(onClick = scanAll, modifier = Modifier.fillMaxWidth()) { Text(tr("Erneut suchen", "Search again")) }
        }
        if (state.discovering) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (state.devices.isEmpty()) item {
            Text(if (state.discovering) tr("Geräte werden gesucht …", "Searching for devices …") else tr("Kein Gerät gefunden. Bitte näher herangehen und erneut suchen.", "No device found. Move closer and try again."), color = Color.LightGray)
        }
        items(state.devices, key = { it.address }) { device ->
            val selected = device.address.equals(preferred, true)
            Card(colors = CardDefaults.cardColors(containerColor = SettingsPanel), modifier = Modifier.fillMaxWidth().clickable { vm.selectDevice(device); onSelected() }) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (selected) vm.preferredDisplayName else device.name, style = MaterialTheme.typography.titleMedium)
                    Text(device.address, style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
                    Text(if (selected) tr("Gespeichert · Einstellungen öffnen", "Saved · Open settings") else tr("Gerät auswählen", "Select device"), color = SettingsAccent)
                }
            }
        }
        if (preferred != null && state.devices.none { it.address.equals(preferred, true) }) item {
            Card(colors = CardDefaults.cardColors(containerColor = SettingsPanel), modifier = Modifier.fillMaxWidth().clickable(onClick = onSelected)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(vm.preferredDisplayName, style = MaterialTheme.typography.titleMedium)
                    Text(tr("Gespeichert · aktuell nicht gefunden", "Saved · not currently found"), color = Color.LightGray)
                    Text(tr("Einstellungen öffnen", "Open settings"), color = SettingsAccent)
                }
            }
        }
    }
}

@Composable
internal fun DeviceInfoScreen(state: BatteryMonitorState, vm: Bm2ViewModel, pad: PaddingValues, german: Boolean, onDeleted: () -> Unit) {
    fun tr(de: String, en: String) = if (german) de else en
    val busy by vm.operationBusy.collectAsState()
    DisposableEffect(Unit) { onDispose { vm.cancelOperation() } }
    LazyColumn(Modifier.fillMaxSize().padding(pad).background(SettingsBackground), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = SettingsPanel)) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(vm.preferredDisplayName, style = MaterialTheme.typography.titleLarge)
                    Text("MAC: ${vm.preferredAddress ?: "—"}")
                    Text(tr("Modellkennung: ", "Model: ") + (state.ptype ?: vm.preferredPtype ?: "—"))
                    Text("Firmware: " + (state.firmware?.version ?: vm.preferredFirmware)?.let { "V$it" }.orEmpty().ifEmpty { "—" })
                    Text("History: ${state.historyCount ?: state.history.size}")
                    OutlinedButton(onClick = vm::readFirmware, enabled = !busy && vm.preferredAddress != null) { Text(tr("Firmwarestand aktualisieren", "Refresh firmware version")) }
                    OperationFeedback(vm)
                }
            }
        }
        item { TextButton(onClick = { vm.forgetPreferredDevice(); onDeleted() }) { Text(tr("Gerät vergessen", "Forget device"), color = MaterialTheme.colorScheme.error) } }
    }
}

@Composable
internal fun BatteryParametersScreen(state: BatteryMonitorState, vm: Bm2ViewModel, pad: PaddingValues, german: Boolean, onSaved: () -> Unit) {
    fun tr(de: String, en: String) = if (german) de else en
    val preferred = vm.preferredAddress
    val config by vm.batteryConfiguration.collectAsState()
    val busy by vm.operationBusy.collectAsState()
    var selectedType by rememberSaveable(preferred) { mutableIntStateOf(config?.type ?: vm.preferredBatteryType ?: 0) }
    var customMode by rememberSaveable(preferred) { mutableIntStateOf(config?.customMode ?: 2) }
    var curve by rememberSaveable(preferred) { mutableStateOf(List(11) { "" }) }
    var dirty by rememberSaveable(preferred) { mutableStateOf(false) }
    var initialized by rememberSaveable(preferred) { mutableStateOf(false) }
    LaunchedEffect(preferred) { if (preferred != null) vm.readBatteryConfig() }
    LaunchedEffect(config) {
        if (!dirty) config?.let {
            selectedType = it.type; customMode = it.customMode
            curve = it.curve?.map { voltage -> "%.2f".format(Locale.US, voltage) } ?: List(11) { "" }
            initialized = true
        }
    }
    DisposableEffect(Unit) { onDispose { vm.cancelOperation() } }
    val curveValues = curve.map { it.replace(',', '.').toFloatOrNull() }
    val usesCurve = selectedType == 3 && customMode == 2
    val validCurve = curveValues.all { it != null && it.isFinite() && it in 8f..16f }
    LazyColumn(Modifier.fillMaxSize().padding(pad).background(SettingsBackground), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { OperationFeedback(vm) }
        item { Text(tr("Batterietyp", "Battery type"), style = MaterialTheme.typography.titleLarge) }
        items(listOf(1, 2, 3)) { type ->
            ChoiceRow(batteryTypeShortLabel(type, german), selectedType == type, !busy) { selectedType = type; dirty = true }
        }
        if (selectedType == 3) {
            item { Text(tr("Berechnung des Ladezustands", "State of charge calculation"), style = MaterialTheme.typography.titleMedium) }
            item { ChoiceRow(tr("Intelligenter Batteriealgorithmus", "Intelligent battery algorithm"), customMode == 1, !busy) { customMode = 1; dirty = true } }
            item { ChoiceRow(tr("Spannungskennlinie", "Voltage curve"), customMode == 2, !busy) { customMode = 2; dirty = true } }
        }
        if (usesCurve) {
            item { Text(tr("Spannung je Ladezustand · 8,00–16,00 V", "Voltage by state of charge · 8.00–16.00 V"), color = Color.LightGray) }
            items((0..10).toList(), key = { "soc-$it" }) { index ->
                OutlinedTextField(
                    value = curve[index],
                    onValueChange = { value -> curve = curve.toMutableList().also { it[index] = value }; dirty = true },
                    label = { Text("${100 - index * 10} %") },
                    suffix = { Text("V") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true, enabled = !busy,
                    isError = curve[index].isNotEmpty() && (curveValues[index]?.let { !it.isFinite() || it !in 8f..16f } ?: true),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item { OutlinedButton(onClick = { curve = DefaultSocCurve.map { "%.2f".format(Locale.US, it) }; dirty = true }, enabled = !busy) { Text(tr("Standardwerte einsetzen", "Use default values")) } }
        }
        item {
            Button(
                onClick = { vm.saveBatteryConfiguration(BatteryConfiguration(selectedType, customMode, if (usesCurve) curveValues.filterNotNull() else config?.curve)) { dirty = false; onSaved() } },
                enabled = !busy && preferred != null && (initialized || dirty) && (!usesCurve || validCurve),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(tr("Übernehmen", "Apply")) }
        }
        item { TextButton(onClick = vm::readBatteryConfig, enabled = !busy && !dirty) { Text(tr("Einstellungen neu laden", "Reload settings")) } }
    }
}

@Composable
private fun ChoiceRow(text: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick, enabled = enabled)
        Text(text, modifier = Modifier.weight(1f).padding(start = 6.dp), color = if (enabled) MaterialTheme.colorScheme.onSurface else Color.Gray)
    }
}

private fun batteryTypeShortLabel(type: Int, german: Boolean): String = when (type) {
    1 -> if (german) "Blei-Säure Batterie" else "Lead-acid battery"
    2 -> if (german) "AGM-Batterie" else "AGM battery"
    3 -> if (german) "Benutzerdefiniert" else "Custom"
    else -> if (german) "Unbekannt" else "Unknown"
}

private fun formatKnownDeviceDate(time: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(time))
