package de.openbm2.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import de.openbm2.app.ble.Bm2State
import de.openbm2.app.ble.ScanDevice
import de.openbm2.app.protocol.HistorySample
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                OpenBm2App()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OpenBm2App(vm: Bm2ViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    var selectedTab by remember { mutableIntStateOf(0) }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
        onResult = { result -> if (result.values.all { it }) vm.scan() },
    )

    fun requestPermissionsAndScan() {
        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        permissionLauncher.launch(permissions)
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(title = { Text("Open BM2") })
                TabRow(selectedTabIndex = selectedTab) {
                    listOf("Live", "History", "RE").forEachIndexed { index, title ->
                        Tab(
                            selected = selectedTab == index,
                            onClick = { selectedTab = index },
                            text = { Text(title) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        when (selectedTab) {
            0 -> LiveTab(state, vm, innerPadding, ::requestPermissionsAndScan)
            1 -> HistoryTab(state, vm, innerPadding, ::requestPermissionsAndScan)
            else -> ReverseEngineeringTab(state, vm, innerPadding, ::requestPermissionsAndScan)
        }
    }
}

@Composable
private fun LiveTab(
    state: Bm2State,
    vm: Bm2ViewModel,
    innerPadding: PaddingValues,
    requestScan: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { StatusCard(state) }
        if (!state.connected) {
            item { ConnectionControls(state, vm, requestScan) }
            items(state.devices, key = { it.address }) { device ->
                DeviceCard(device = device, onConnect = { vm.connect(device) })
            }
        } else {
            item { LiveCard(state) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.readHistory(720) }, enabled = !state.historyLoading) {
                        Text("24 h laden")
                    }
                    OutlinedButton(onClick = vm::disconnect, enabled = !state.historyLoading) {
                        Text("Trennen")
                    }
                }
            }
            if (state.history.isNotEmpty()) {
                item {
                    Text(
                        "24-h-Daten geladen: ${state.history.size} Punkte. Diagramm folgt im nächsten UI-Schritt.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoryTab(
    state: Bm2State,
    vm: Bm2ViewModel,
    innerPadding: PaddingValues,
    requestScan: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!state.connected) {
            item { StatusCard(state) }
            item { ConnectionControls(state, vm, requestScan) }
            items(state.devices, key = { it.address }) { device ->
                DeviceCard(device = device, onConnect = { vm.connect(device) })
            }
        } else {
            item { HistoryControls(state = state, vm = vm) }
            if (state.historyLoading || state.history.isNotEmpty() || state.historyRawBytes > 0) {
                item { HistorySummary(state) }
            }
            if (state.history.isNotEmpty()) {
                item {
                    Text(
                        text = "Letzte History-Punkte (${minOf(state.history.size, 200)} von ${state.history.size})",
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                items(
                    items = state.history.takeLast(200).reversed(),
                    key = { it.slotIndex },
                ) { sample ->
                    HistoryRow(sample)
                }
            }
        }
    }
}

@Composable
private fun ReverseEngineeringTab(
    state: Bm2State,
    vm: Bm2ViewModel,
    innerPadding: PaddingValues,
    requestScan: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!state.connected) {
            item { StatusCard(state) }
            item { ConnectionControls(state, vm, requestScan) }
            items(state.devices, key = { it.address }) { device ->
                DeviceCard(device = device, onConnect = { vm.connect(device) })
            }
        } else {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Batteriekonfiguration / Reverse Engineering", style = MaterialTheme.typography.titleMedium)
                        Text("Nur Lesen: E5 02 Firmware + E8 01 Batterietyp + E9 01 SOC-/Spannungskennlinie")
                        Button(
                            onClick = vm::readBatteryConfig,
                            enabled = !state.batteryConfigLoading && !state.historyLoading,
                        ) {
                            Text(if (state.batteryConfigLoading) "Lese …" else "E5 + E8 + E9 auslesen")
                        }
                        Text(state.batteryConfigStatus, style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(
                            onClick = { clipboard.setText(AnnotatedString(buildReClipboardText(state))) },
                            enabled = hasReData(state),
                        ) {
                            Text("RE-Daten kopieren")
                        }
                        Text(
                            "Kopiert Firmware, Batterietyp, Kennlinie, F5-Zeitfelder und Rohdaten als Text.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            state.firmware?.let { info ->
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("E5 Firmware", style = MaterialTheme.typography.titleMedium)
                            Text("Version = ${info.version}")
                            Text("Hex = 0x${info.versionHex}")
                            Text("Raw: ${info.rawHex}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            state.batteryType?.let { info ->
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("E8 Batterietyp", style = MaterialTheme.typography.titleMedium)
                            Text("type raw = ${info.typeRaw}")
                            Text("customType raw = ${info.customTypeRaw}")
                            Text("normalisiert = ${info.typeNormalized} / ${info.customTypeNormalized}")
                            Text("Raw: ${info.rawHex}", style = MaterialTheme.typography.bodySmall)
                            Text("Chemie-Zuordnung der IDs ist noch nicht bestätigt.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            state.socCurve?.let { curve ->
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("E9 SOC-Kennlinie", style = MaterialTheme.typography.titleMedium)
                            if (curve.voltages.size == 11) {
                                Text("11 Kennlinienpunkte:", style = MaterialTheme.typography.labelLarge)
                                curve.voltages.forEachIndexed { index, voltage ->
                                    val raw = (voltage * 100f).roundToInt()
                                    Text(
                                        "Index %2d · ~%3d %%? · raw 0x%03X (%d) · %.2f V".format(
                                            Locale.US,
                                            index,
                                            index * 10,
                                            raw,
                                            raw,
                                            voltage,
                                        ),
                                    )
                                }
                            } else {
                                Text("Noch keine plausible 11-Punkt-Kennlinie erkannt.")
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(curve.parseNote, style = MaterialTheme.typography.bodySmall)
                            Text("Teil 1: ${curve.rawPart1Hex}", style = MaterialTheme.typography.bodySmall)
                            Text("Teil 2: ${curve.rawPart2Hex}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            if (state.e9Part1Hex.isNotBlank() && state.socCurve == null) {
                item { Text("E9 Teil 1 raw: ${state.e9Part1Hex}", style = MaterialTheme.typography.bodySmall) }
            }
            if (state.e9Part2Hex.isNotBlank() && state.socCurve == null) {
                item { Text("E9 Teil 2 raw: ${state.e9Part2Hex}", style = MaterialTheme.typography.bodySmall) }
            }

            state.live?.let { live ->
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("F5 Zeitfelder", style = MaterialTheme.typography.titleMedium)
                            Text("timeB = ${live.timeB}")
                            Text("timeC = ${live.timeC}")
                            Text("Noch keine bestätigte Semantik – nur Rohwerte.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            if (state.debugLine.isNotBlank()) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text("Letztes Rohdaten-Log", style = MaterialTheme.typography.labelLarge)
                            Spacer(Modifier.height(4.dp))
                            Text(state.debugLine, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectionControls(state: Bm2State, vm: Bm2ViewModel, requestScan: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = requestScan) {
            Text(if (state.scanning) "Erneut suchen" else "BM2 suchen")
        }
        if (state.scanning) {
            OutlinedButton(onClick = vm::stopScan) { Text("Stop") }
        }
    }
}

@Composable
private fun StatusCard(state: Bm2State) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(state.statusText, style = MaterialTheme.typography.titleMedium)
            state.deviceName?.let { Text(it) }
            state.historyCount?.let { Text("Gespeicherte Punkte: $it") }
            Text("Offline: keine INTERNET-Berechtigung", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun DeviceCard(device: ScanDevice, onConnect: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(16.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(device.name, style = MaterialTheme.typography.titleMedium)
                Text(device.address, style = MaterialTheme.typography.bodySmall)
            }
            Button(onClick = onConnect) { Text("Verbinden") }
        }
    }
}

@Composable
private fun LiveCard(state: Bm2State) {
    val live = state.live
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Live", style = MaterialTheme.typography.titleLarge)
            if (live == null) {
                Text("Warte auf F5-Livedaten …")
            } else {
                Text("%.2f V".format(live.voltage), style = MaterialTheme.typography.headlineMedium)
                Text("SOC: ${live.soc} %")
                Text("Status: ${statusName(live.status)} (${live.status})")
                Text("timeB=${live.timeB}, timeC=${live.timeC}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun HistoryControls(state: Bm2State, vm: Bm2ViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("History", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.readHistory(720) }, enabled = !state.historyLoading) { Text("24 h") }
            OutlinedButton(onClick = { vm.readHistory(5040) }, enabled = !state.historyLoading) { Text("7 Tage") }
            Button(onClick = { vm.readHistory(null) }, enabled = !state.historyLoading) { Text("Alle") }
        }
        OutlinedButton(onClick = vm::disconnect, enabled = !state.historyLoading) { Text("Trennen") }
    }
}

@Composable
private fun HistorySummary(state: Bm2State) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("History-Status", style = MaterialTheme.typography.titleMedium)
            if (state.historyLoading) {
                Text("Angefordert: ${state.historyRequestedCount ?: "?"} Punkte")
                Text("Empfangen: ${state.historyReceivedBytes / 1024} KiB")
                Text("Livedaten laufen während des Transfers weiter.", style = MaterialTheme.typography.bodySmall)
            } else {
                Text("Ausgewertet: ${state.history.size} Punkte")
                if (state.historyRawBytes > 0) Text("Rohtransfer: ${state.historyRawBytes} Byte")
                if (state.historyZeroBlocks > 0) Text("00 00 00 00-Blöcke: ${state.historyZeroBlocks}")
                if (state.historyTrailingBytes > 0) Text("Restbytes: ${state.historyTrailingBytes}")
                if (state.historyHeaderHex.isNotBlank()) Text("Header: ${state.historyHeaderHex}", style = MaterialTheme.typography.bodySmall)
                if (state.historyRawSaved) Text("Rohtransfer intern als bm2-history-last.bin gespeichert.", style = MaterialTheme.typography.bodySmall)
            }
            Text("Zeitbasis laut Original-App: 2-Minuten-Raster.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun HistoryRow(sample: HistorySample) {
    Card(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("%.2f V".format(sample.voltage), style = MaterialTheme.typography.titleMedium)
                Text(eventName(sample.eventType))
            }
            Text(
                "Slot #${sample.slotIndex + 1} · Feld=${sample.unknown16} · raw=%08X".format(sample.rawValue),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

private fun hasReData(state: Bm2State): Boolean =
    state.firmware != null || state.batteryType != null || state.socCurve != null || state.live != null || state.debugLine.isNotBlank()

private fun buildReClipboardText(state: Bm2State): String = buildString {
    appendLine("Open BM2 RE-Daten")
    appendLine("Status: ${state.batteryConfigStatus}")
    state.deviceName?.let { appendLine("Device: $it") }

    state.firmware?.let {
        appendLine("E5 Firmware: ${it.version} (0x${it.versionHex})")
        appendLine("E5 raw: ${it.rawHex}")
    }

    state.batteryType?.let {
        appendLine("E8 typeRaw=${it.typeRaw} customTypeRaw=${it.customTypeRaw} normalized=${it.typeNormalized}/${it.customTypeNormalized}")
        appendLine("E8 raw: ${it.rawHex}")
    }

    state.socCurve?.let { curve ->
        appendLine("E9 SOC-Kennlinie: ${curve.voltages.size} Punkte")
        curve.voltages.forEachIndexed { index, voltage ->
            val raw = (voltage * 100f).roundToInt()
            appendLine(
                "E9[$index] assumedSOC=${index * 10}% raw=0x%03X (%d) voltage=%.2fV".format(
                    Locale.US,
                    raw,
                    raw,
                    voltage,
                ),
            )
        }
        appendLine("E9 parse: ${curve.parseNote}")
        appendLine("E9 part1 raw: ${curve.rawPart1Hex}")
        appendLine("E9 part2 raw: ${curve.rawPart2Hex}")
    }

    if (state.socCurve == null) {
        if (state.e9Part1Hex.isNotBlank()) appendLine("E9 part1 raw: ${state.e9Part1Hex}")
        if (state.e9Part2Hex.isNotBlank()) appendLine("E9 part2 raw: ${state.e9Part2Hex}")
    }

    state.live?.let {
        appendLine(
            "F5: voltage=%.2fV SOC=%d status=%d (%s) timeB=%d timeC=%d".format(
                Locale.US,
                it.voltage,
                it.soc,
                it.status,
                statusName(it.status),
                it.timeB,
                it.timeC,
            ),
        )
    }

    if (state.debugLine.isNotBlank()) appendLine("Last raw log: ${state.debugLine}")
}.trim()

private fun statusName(status: Int): String = when (status) {
    1 -> "Batterie OK"
    2 -> "Batterie niedrig"
    3 -> "Batterie leer"
    4 -> "Wird geladen"
    else -> "Unbekannt"
}

private fun eventName(type: Int): String = when (type) {
    2 -> "Start"
    3 -> "Motor aus"
    else -> "Typ $type"
}
