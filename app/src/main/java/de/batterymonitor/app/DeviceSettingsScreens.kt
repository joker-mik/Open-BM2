package de.batterymonitor.app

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.batterymonitor.app.ble.BatteryMonitorState
import de.batterymonitor.app.ble.ScanDevice
import de.batterymonitor.app.protocol.Bm2Protocol
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private val SettingsBackground = Color(0xFF07090C)
private val SettingsPanel = Color(0xFF15191F)
private val SettingsPanel2 = Color(0xFF20262E)
private val SettingsAccent = Color(0xFF4AA8FF)
private val SettingsGood = Color(0xFF6BCB77)
private val SettingsWarn = Color(0xFFFFB14A)
private val SettingsBad = Color(0xFFFF625A)
private val DefaultSocCurve = listOf(12.90f, 12.80f, 12.70f, 12.60f, 12.50f, 12.40f, 12.30f, 12.20f, 12.10f, 12.00f, 11.90f)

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
    val shownBatteryType = state.batteryType?.typeNormalized
        ?: adv?.batteryType?.takeIf { it in 1..3 }
        ?: vm.preferredBatteryType

    var name by remember(preferred, vm.preferredDisplayName) { mutableStateOf(vm.preferredDisplayName) }

    LazyColumn(
        Modifier.fillMaxSize().padding(pad).background(SettingsBackground),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = SettingsPanel)) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (preferred == null) tr("Kein BM2 ausgewählt", "No BM2 selected") else vm.preferredDisplayName,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    if (preferred != null) Text(preferred, color = Color.Gray, fontSize = 12.sp)

                    Text(
                        when {
                            state.connected -> tr("GATT verbunden · F5-Livedaten", "GATT connected · F5 live data")
                            adv != null -> tr("Broadcast aktiv", "Advertising active")
                            preferred != null -> tr("Warte auf Broadcast …", "Waiting for advertising …")
                            else -> tr("Bitte zuerst Gerät suchen", "Please search for a device first")
                        },
                        color = if (state.connected) SettingsGood else if (adv != null) SettingsAccent else Color.LightGray,
                    )

                    Text("ptype: " + (shownPtype ?: tr("noch nicht erkannt", "not detected yet")))
                    Text(tr("Firmware", "Firmware") + ": " + (shownFirmware?.let { "V" + it } ?: "–"))

                    if (adv != null && !state.connected) {
                        Text(
                            String.format(
                                Locale.US,
                                "%.2f V · SOC %d%% · Status %d · %s",
                                adv.voltage,
                                adv.soc,
                                adv.status,
                                batteryTypeShortLabel(adv.batteryType, german),
                            ),
                            color = SettingsAccent,
                            fontSize = 15.sp,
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
            item { Text(tr("Gerätename", "Device name"), fontSize = 19.sp, fontWeight = FontWeight.Bold) }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = SettingsPanel)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            label = { Text(tr("Anzeigename", "Display name")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(onClick = { vm.renamePreferredDevice(name) }, modifier = Modifier.fillMaxWidth()) {
                            Text(tr("Name speichern", "Save name"))
                        }
                    }
                }
            }

            item { Text(tr("Batterietyp", "Battery type"), fontSize = 19.sp, fontWeight = FontWeight.Bold) }
            item {
                Text(
                    if (state.connected) {
                        tr("Auswahl wird direkt ins BM2 geschrieben.", "Selection is written directly to the BM2.")
                    } else {
                        tr("Zum Ändern kurz per GATT verbinden. Der aktuell gesendete Typ wird trotzdem aus dem Broadcast angezeigt.", "Connect briefly via GATT to change it. The currently advertised type is still shown.")
                    },
                    color = if (state.connected) SettingsGood else Color.LightGray,
                    fontSize = 13.sp,
                )
            }
            item {
                BatteryTypeButton(
                    text = tr("Gewöhnliche 12-V-Blei-Säure-Batterie", "Standard 12 V lead-acid battery"),
                    selected = shownBatteryType == 1,
                    enabled = state.connected,
                ) { vm.setBatteryType(1) }
            }
            item {
                BatteryTypeButton(
                    text = tr("AGM-Batterie", "AGM battery"),
                    selected = shownBatteryType == 2,
                    enabled = state.connected,
                ) { vm.setBatteryType(2) }
            }
            item {
                BatteryTypeButton(
                    text = tr("Benutzerdefinierter Akku", "Custom battery"),
                    selected = shownBatteryType == 3,
                    enabled = state.connected,
                ) { vm.setBatteryType(3, state.batteryType?.customTypeNormalized ?: 2) }
            }

            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = openBattery, modifier = Modifier.weight(1f)) {
                        Text(tr("Custom", "Custom"))
                    }
                    OutlinedButton(onClick = openDeviceInfo, modifier = Modifier.weight(1f)) {
                        Text(tr("Details", "Details"))
                    }
                }
            }

            item {
                Text(
                    tr(
                        "Außerhalb einer GATT-Verbindung überwacht Battery Monitor dieses gespeicherte BM2 per MAC-gefiltertem Broadcast – auch im Hintergrund. Warnungen werden direkt aus den empfangenen Werten erzeugt.",
                        "Outside a GATT connection Battery Monitor monitors this saved BM2 with MAC-filtered advertising, including in the background. Alerts are generated directly from received values.",
                    ),
                    color = Color.Gray,
                    fontSize = 12.sp,
                )
            }
        }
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
            items(state.devices, key = { it.address }) { device ->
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

        if (preferred != null) {
            item { SectionLabel(tr("Gespeichertes Gerät", "Saved device")) }
            item {
                val adv = state.advertisement.takeIf { state.advertisementAddress.equals(preferred, true) }
                DeviceCandidateCard(
                    device = null,
                    title = vm.preferredDisplayName,
                    bluetoothName = vm.preferredBluetoothName,
                    address = preferred,
                    ptype = state.ptype?.takeIf { state.deviceAddress.equals(preferred, true) }
                        ?: vm.preferredPtype
                        ?: ptypeHint(vm.preferredBluetoothName),
                    firmware = adv?.firmware?.toLong()?.takeIf { it > 0L }
                        ?: vm.preferredFirmware
                        ?: state.firmware?.version?.takeIf { state.deviceAddress.equals(preferred, true) },
                    batteryType = adv?.batteryType?.takeIf { it in 1..3 }
                        ?: vm.preferredBatteryType
                        ?: state.batteryType?.typeNormalized,
                    selected = true,
                    german = german,
                    onClick = vm::connectPreferred,
                )
            }
        }

        item {
            Text(
                tr(
                    "Nach der Auswahl wird das BM2 als einziges Gerät gespeichert. Bei Geräten mit Daten-Broadcast werden Spannung, SOC, Status, Batterietyp und Firmware danach passiv verarbeitet – auch im Hintergrund.",
                    "After selection the BM2 is stored as the single device. For devices with data advertising, voltage, SOC, status, battery type and firmware are then processed passively, including in the background.",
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
    var name by remember(vm.preferredAddress, vm.preferredDisplayName) { mutableStateOf(vm.preferredDisplayName) }

    LazyColumn(
        Modifier.fillMaxSize().padding(pad).background(SettingsBackground),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = SettingsPanel)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(tr("Gerätename", "Device name"), fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(tr("Name", "Name")) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(onClick = { vm.renamePreferredDevice(name) }, enabled = vm.preferredAddress != null, modifier = Modifier.fillMaxWidth()) {
                        Text(tr("Name speichern", "Save name"))
                    }
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = SettingsPanel)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(tr("Technische Daten", "Technical data"), fontWeight = FontWeight.Bold, fontSize = 20.sp)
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
                    if (state.connected) {
                        Text(tr("Datenquelle aktuell: F5/GATT", "Current data source: F5/GATT"), color = SettingsGood)
                        OutlinedButton(onClick = vm::readFirmware, modifier = Modifier.fillMaxWidth()) { Text(tr("Firmware neu lesen", "Read firmware again")) }
                    } else {
                        Text(tr("Datenquelle aktuell: Broadcast", "Current data source: advertising"), color = SettingsAccent)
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
) {
    fun tr(de: String, en: String) = if (german) de else en

    LaunchedEffect(state.connected, state.deviceAddress) {
        if (state.connected) vm.readBatteryConfig()
    }

    val deviceType = state.batteryType?.typeNormalized
        ?: state.advertisement?.batteryType?.takeIf { it in 1..3 }
        ?: vm.preferredBatteryType
        ?: 1
    val deviceCustom = state.batteryType?.customTypeNormalized?.takeIf { it in 1..2 } ?: 2

    var selectedType by remember(deviceType, state.deviceAddress) { mutableIntStateOf(deviceType) }
    var customMode by remember(deviceCustom, state.deviceAddress) { mutableIntStateOf(deviceCustom) }
    var curve by remember(state.socCurve?.voltages, state.deviceAddress) {
        mutableStateOf(state.socCurve?.voltages?.takeIf { it.size == 11 } ?: DefaultSocCurve)
    }

    fun chooseType(type: Int) {
        selectedType = type
        if (state.connected) vm.setBatteryType(type, if (type == 3) customMode else 1)
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(pad).background(SettingsBackground),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text(
                if (state.connected) {
                    tr("Parameter werden direkt mit dem verbundenen BM2 abgeglichen.", "Parameters are read from the connected BM2.")
                } else {
                    tr("Batterieparameter können nur bei bestehender GATT-Verbindung geändert werden.", "Battery parameters can only be changed while GATT is connected.")
                },
                color = if (state.connected) SettingsGood else SettingsWarn,
                fontSize = 13.sp,
            )
        }

        if (state.batteryConfigLoading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        item { Text(state.batteryConfigStatus, color = Color.LightGray, fontSize = 12.sp) }

        item {
            Text(tr("Batterietyp", "Battery type"), fontWeight = FontWeight.Bold, fontSize = 20.sp)
        }
        item {
            BatteryTypeButton(
                text = tr("Gewöhnliche 12-V-Blei-Säure-Batterie", "Standard 12 V lead-acid battery"),
                selected = selectedType == 1,
                enabled = state.connected,
            ) { chooseType(1) }
        }
        item {
            BatteryTypeButton(text = tr("AGM-Batterie", "AGM battery"), selected = selectedType == 2, enabled = state.connected) { chooseType(2) }
        }
        item {
            BatteryTypeButton(text = tr("Benutzerdefinierter Akku", "Custom battery"), selected = selectedType == 3, enabled = state.connected) { chooseType(3) }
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
                    enabled = state.connected,
                ) {
                    customMode = 1
                    vm.setBatteryType(3, 1)
                }
            }
            item {
                CustomModeCard(
                    title = tr("Spannung entspricht Leistung", "Voltage corresponds to charge"),
                    description = tr("SOC wird anhand der unten definierten Spannungskennlinie zugeordnet.", "SOC follows the voltage table defined below."),
                    selected = customMode == 2,
                    enabled = state.connected,
                ) {
                    customMode = 2
                    vm.setBatteryType(3, 2)
                }
            }
        }

        if (selectedType == 3 && customMode == 2) {
            item {
                Text(tr("Entsprechungstabelle für SOC und Spannung", "SOC / voltage table"), fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.padding(top = 8.dp))
            }
            items((0..10).toList(), key = { "soc-$it" }) { index ->
                val soc = 100 - index * 10
                val value = curve.getOrElse(index) { DefaultSocCurve[index] }
                SocVoltageRow(
                    soc = soc,
                    voltage = value,
                    enabled = state.connected,
                    onMinus = {
                        curve = curve.toMutableList().also { it[index] = (value - 0.01f).coerceIn(8.00f, 16.00f) }
                    },
                    onPlus = {
                        curve = curve.toMutableList().also { it[index] = (value + 0.01f).coerceIn(8.00f, 16.00f) }
                    },
                )
            }
            item {
                Button(
                    onClick = { vm.saveSocCurve(curve) },
                    enabled = state.connected && curve.size == 11 && !state.batteryConfigLoading,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(tr("Kennlinie im BM2 speichern", "Save curve to BM2"))
                }
            }
            item {
                OutlinedButton(onClick = { curve = DefaultSocCurve }, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Standardwerte einsetzen", "Use default values"))
                }
            }
        }

        if (state.connected) {
            item {
                OutlinedButton(onClick = vm::readBatteryConfig, enabled = !state.batteryConfigLoading, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Batterieparameter neu lesen", "Read battery parameters again"))
                }
            }
        }
    }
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
    1 -> if (german) "Blei-Säure" else "Lead-acid"
    2 -> "AGM"
    3 -> if (german) "Benutzerdefiniert" else "Custom"
    else -> if (german) "Unbekannt" else "Unknown"
}

private fun formatKnownDeviceDate(time: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(time))
