package de.openbm2.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.widget.Toast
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import de.openbm2.app.ble.Bm2State
import de.openbm2.app.ble.ScanDevice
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
            if (state.historyRawBytes > 0) {
                item {
                    Text(
                        "History-Rohdaten empfangen: ${state.historyRawBytes} Byte. Die dekodierte History ist noch experimentell.",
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
    val context = LocalContext.current
    val rawExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream"),
        onResult = { uri ->
            if (uri != null) {
                val ok = vm.exportHistoryRaw(uri)
                Toast.makeText(
                    context,
                    if (ok) "History-Rohdaten gespeichert" else "Speichern fehlgeschlagen",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        },
    )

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

            if (state.historyLoading || state.historyRawBytes > 0 || state.history.isNotEmpty()) {
                item { HistorySummary(state) }
            }

            if (state.historyRawSaved && !state.historyLoading) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Rohdaten sichern", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Speichert den kompletten unveränderten BM2-History-Transfer als Binärdatei. Diese Datei ist für das weitere Reverse Engineering wichtiger als die derzeitige Interpretation.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Button(onClick = { rawExportLauncher.launch("openbm2-history-raw.bin") }) {
                                Text("History-Rohdaten speichern")
                            }
                        }
                    }
                }
            }

            if (state.history.isNotEmpty()) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Dekodierung noch nicht freigegeben", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Die bisherigen 3 V / 31 V / 37 V-Werte zeigen, dass der History-Parser noch falsch ausgerichtet ist. Deshalb werden die vermeintlichen Einzelmesswerte vorerst nicht mehr als echte Spannungswerte dargestellt.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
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
    val context = LocalContext.current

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
                            onClick = { copyReData(context, state) },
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

            state.live?.let { live ->
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("F5 Zeitfelder", style = MaterialTheme.typography.titleMedium)
                            Text("timeB = ${live.timeB}")
                            Text("timeC = ${live.timeC}")
                            Text("Beobachtung am realen Gerät: timeB läuft 0…3000 in ca. 120 s.", style = MaterialTheme.typography.bodySmall)
                            Text(
                                "Hypothese 25 Hz / 40 ms pro Tick: timeB ≈ %.2f s, timeC ≈ %.2f s".format(
                                    Locale.US,
                                    live.timeB / 25f,
                                    live.timeC / 25f,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                            )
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
                Text("%.2f V".format(Locale.US, live.voltage), style = MaterialTheme.typography.headlineMedium)
                Text("SOC: ${live.soc} %")
                Text("Status: ${statusName(live.status)} (${live.status})")
                Text("timeB=${live.timeB}, timeC=${live.timeC}", style = MaterialTheme.typography.bodySmall)
            }
        }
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
                Text("Vorläufig dekodiert: ${state.history.size} Punkte")
                if (state.historyRawBytes > 0) Text("Rohtransfer: ${state.historyRawBytes} Byte")
                if (state.historyZeroBlocks > 0) Text("00 00 00 00-Blöcke: ${state.historyZeroBlocks}")
                if (state.historyTrailingBytes > 0) Text("Restbytes: ${state.historyTrailingBytes}")
                if (state.historyHeaderHex.isNotBlank()) Text("Header: ${state.historyHeaderHex}", style = MaterialTheme.typography.bodySmall)
                if (state.historyRawSaved) Text("Unveränderter Rohtransfer intern gespeichert.", style = MaterialTheme.typography.bodySmall)
            }
            Text("Zeitbasis laut Original-App: 2-Minuten-Raster.", style = MaterialTheme.typography.bodySmall)
            state.historyCount?.let { count ->
                val days = count * 2.0 / 60.0 / 24.0
                Text("$count Slots × 2 min entsprechen rechnerisch %.1f Tagen.".format(Locale.US, days), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun copyReData(context: Context, state: Bm2State) {
    val text = buildReClipboardText(state)
    val result = runCatching {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Open BM2 RE-Daten", text))
    }
    Toast.makeText(
        context,
        if (result.isSuccess) "RE-Daten kopiert" else "Kopieren fehlgeschlagen",
        Toast.LENGTH_SHORT,
    ).show()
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
            "F5: voltage=%.2fV SOC=%d status=%d (%s) timeB=%d timeC=%d timeB_s25Hz=%.2f timeC_s25Hz=%.2f".format(
                Locale.US,
                it.voltage,
                it.soc,
                it.status,
                statusName(it.status),
                it.timeB,
                it.timeC,
                it.timeB / 25f,
                it.timeC / 25f,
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
