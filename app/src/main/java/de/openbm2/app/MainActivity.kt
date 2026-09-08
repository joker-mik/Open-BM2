package de.openbm2.app

import android.Manifest
import android.graphics.Paint as AndroidPaint
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import de.openbm2.app.ble.Bm2State
import de.openbm2.app.ble.ScanDevice
import de.openbm2.app.protocol.Bm2Protocol
import de.openbm2.app.protocol.HistorySample
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val AppBlack = Color(0xFF050505)
private val Panel = Color(0xFF1C1C1E)
private val Panel2 = Color(0xFF2B2B2E)
private val BmBlue = Color(0xFF25A9F0)
private val BmGreen = Color(0xFF67C52A)
private val BmOrange = Color(0xFFFF6D19)
private val BmRed = Color(0xFFF13A31)
private val Grid = Color(0xFF565656)

private val OpenBm2Colors = darkColorScheme(
    primary = BmBlue,
    secondary = BmGreen,
    background = AppBlack,
    surface = Panel,
    onPrimary = Color.White,
    onBackground = Color.White,
    onSurface = Color.White,
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = OpenBm2Colors) {
                OpenBm2App()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OpenBm2App(vm: Bm2ViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    var page by remember { mutableIntStateOf(0) }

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
        containerColor = AppBlack,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(state.deviceName ?: "Open BM2", fontWeight = FontWeight.SemiBold)
                        if (state.connected) {
                            Text(
                                state.deviceAddress ?: state.statusText,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.LightGray,
                            )
                        }
                    }
                },
                navigationIcon = {
                    Text(
                        if (state.connected) "●" else "○",
                        color = if (state.connected) BmBlue else Color.Gray,
                        fontSize = 28.sp,
                        modifier = Modifier.padding(start = 18.dp, end = 12.dp),
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = AppBlack,
                    titleContentColor = Color.White,
                ),
            )
        },
        bottomBar = {
            NavigationBar(containerColor = Color(0xFF181818)) {
                listOf("Spannung", "Startvorgang", "Ladetest", "Historie").forEachIndexed { index, label ->
                    NavigationBarItem(
                        selected = page == index,
                        onClick = { page = index },
                        icon = {
                            Text(
                                when (index) {
                                    0 -> "▣"
                                    1 -> "▰"
                                    2 -> "✚"
                                    else -> "⌁"
                                },
                                fontSize = 22.sp,
                            )
                        },
                        label = { Text(label, maxLines = 1) },
                    )
                }
            }
        },
    ) { innerPadding ->
        if (!state.connected) {
            ConnectionScreen(state, vm, innerPadding, ::requestPermissionsAndScan)
        } else {
            when (page) {
                0 -> VoltageScreen(state, vm, innerPadding)
                1 -> CrankScreen(state, vm, innerPadding)
                2 -> ChargeScreen(state, vm, innerPadding)
                else -> HistoryScreen(state, vm, innerPadding)
            }
        }
    }
}

@Composable
private fun ConnectionScreen(
    state: Bm2State,
    vm: Bm2ViewModel,
    innerPadding: PaddingValues,
    requestScan: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding).background(AppBlack),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Open BM2", style = MaterialTheme.typography.headlineMedium, color = BmBlue)
                    Text("Offline-Batteriemonitor für BM2/JMP-kompatible Geräte")
                    Text(state.statusText, color = Color.LightGray)
                    Text("Keine INTERNET-Berechtigung", style = MaterialTheme.typography.bodySmall, color = BmGreen)
                    Button(onClick = requestScan, modifier = Modifier.fillMaxWidth()) {
                        Text(if (state.scanning) "Erneut suchen" else "BM2 suchen")
                    }
                    if (state.scanning) {
                        OutlinedButton(onClick = vm::stopScan, modifier = Modifier.fillMaxWidth()) { Text("Scan stoppen") }
                    }
                }
            }
        }

        items(state.devices, key = { it.address }) { device ->
            DeviceCard(device = device, onConnect = { vm.connect(device) })
        }
    }
}

@Composable
private fun DeviceCard(device: ScanDevice, onConnect: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(device.name, style = MaterialTheme.typography.titleMedium)
                Text(device.address, color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
            }
            Button(onClick = onConnect) { Text("Verbinden") }
        }
    }
}

@Composable
private fun VoltageScreen(state: Bm2State, vm: Bm2ViewModel, innerPadding: PaddingValues) {
    val live = state.live
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding).background(AppBlack),
        contentPadding = PaddingValues(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text(
                if (live == null) "Warte auf Livedaten …" else "${live.soc}%",
                color = statusColor(live?.status ?: 0),
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
            )
        }
        item { VoltageOrb(live?.voltage) }
        item {
            Text(
                if (live == null) "Verbunden" else statusName(live.status),
                color = statusColor(live?.status ?: 0),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Medium,
            )
        }
        item {
            HistoryChart(
                samples = state.history.take(720),
                title = "Spannungsverlauf · letzte 24 h",
                modifier = Modifier.fillMaxWidth().height(240.dp),
            )
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { vm.readHistory(720) },
                    enabled = !state.historyLoading,
                    modifier = Modifier.weight(1f),
                ) { Text(if (state.historyLoading) "Lädt …" else "24 h aktualisieren") }
                OutlinedButton(onClick = vm::disconnect, modifier = Modifier.weight(1f)) { Text("Trennen") }
            }
        }
        item { DeviceInfoCard(state, vm) }
    }
}

@Composable
private fun VoltageOrb(voltage: Float?) {
    Box(
        modifier = Modifier
            .size(245.dp)
            .border(7.dp, BmBlue.copy(alpha = 0.35f), CircleShape)
            .background(BmBlue.copy(alpha = 0.22f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize().padding(12.dp)) {
            drawCircle(BmBlue.copy(alpha = 0.22f), radius = size.minDimension / 2f)
            drawCircle(BmBlue, radius = size.minDimension / 2f, style = Stroke(width = 4.dp.toPx()))
        }
        Text(
            voltage?.let { "%.2fV".format(Locale.US, it) } ?: "--.--V",
            color = Color.White,
            fontSize = 44.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun DeviceInfoCard(state: Bm2State, vm: Bm2ViewModel) {
    Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Gerät", style = MaterialTheme.typography.titleMedium)
            state.firmware?.let { Text("Firmware V${it.version}") }
            state.batteryType?.let { Text(Bm2Protocol.batteryTypeLabel(it), color = BmBlue) }
            state.live?.let {
                Text("timeB=${it.timeB} · timeC=${it.timeC}", style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
            }
            if (state.batteryConfigLoading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            OutlinedButton(
                onClick = vm::readBatteryConfig,
                enabled = !state.batteryConfigLoading && !state.historyLoading,
            ) { Text("Gerätedaten lesen") }
            state.socCurve?.takeIf { it.voltages.size == 11 }?.let { curve ->
                Spacer(Modifier.height(4.dp))
                Text("Benutzerdefinierte SOC-Kennlinie (E9)", fontWeight = FontWeight.SemiBold)
                curve.voltages.forEachIndexed { index, v ->
                    Text("${100 - index * 10}%  ≥ %.2f V".format(Locale.US, v), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun CrankScreen(state: Bm2State, vm: Bm2ViewModel, innerPadding: PaddingValues) {
    val result = state.crankTest
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding).background(AppBlack),
        contentPadding = PaddingValues(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (state.crankLoading) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Letzten Startvorgang lesen …", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        } else if (result == null) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Test des Startsystems", style = MaterialTheme.typography.headlineSmall, color = BmBlue)
                        Text("Der BM2 erfasst Startvorgänge automatisch. Hier wird der zuletzt gespeicherte Starttest mit E6 01 ausgelesen.")
                        Button(onClick = vm::readCrankTest, modifier = Modifier.fillMaxWidth()) { Text("Letzten Starttest lesen") }
                    }
                }
            }
        } else {
            item {
                val ok = result.status == 1
                Text(
                    if (ok) "Startsystem in Ordnung" else "Startspannung niedrig",
                    color = if (ok) BmGreen else BmRed,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Startspannung", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "%.2f V".format(Locale.US, result.crankVoltage),
                            color = if (result.status == 1) BmGreen else BmOrange,
                            style = MaterialTheme.typography.displaySmall,
                            fontWeight = FontWeight.Bold,
                        )
                        result.curveMinimum?.let {
                            Text("Tiefster 10-ms-Kurvenpunkt: %.2f V".format(Locale.US, it), color = Color.LightGray)
                        }
                        state.crankEstimatedAgeSeconds?.let {
                            Text("Zeitpunkt geschätzt: vor %.1f s · Block ${result.block}".format(Locale.US, it), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            item {
                CrankChart(result.curve, Modifier.fillMaxWidth().height(260.dp))
            }
            item {
                Button(onClick = vm::readCrankTest, modifier = Modifier.fillMaxWidth()) { Text("Erneut lesen") }
            }
        }
    }
}

@Composable
private fun ChargeScreen(state: Bm2State, vm: Bm2ViewModel, innerPadding: PaddingValues) {
    val result = state.chargeTest
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding).background(AppBlack),
        contentPadding = PaddingValues(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (state.chargePhase == 2) {
            item {
                Text("Schritt 2", color = BmBlue, style = MaterialTheme.typography.headlineMedium)
                Text("Test bei hoher Drehzahl", color = BmBlue, style = MaterialTheme.typography.headlineSmall)
            }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("Erhöhen Sie die Drehzahl auf etwa 2500 U/min und halten Sie sie ungefähr fünf Sekunden.")
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text("Der BM2 misst keine Drehzahl; die App wartet auf das Ergebnisfenster.", style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
                    }
                }
            }
        } else if (state.chargePhase == 1) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Schritt 1 · Leerlaufmessung", color = BmBlue, style = MaterialTheme.typography.headlineSmall)
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        } else if (result != null) {
            item {
                Text(
                    if (result.status == 1) "Ladesystem in Ordnung" else "Ladesystem prüfen",
                    color = if (result.status == 1) BmGreen else BmRed,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            item { ChargeResultCard("Ladespannung im Leerlauf", result.idleVoltage) }
            item { ChargeResultCard("Ladespannung bei hoher Drehzahl", result.highVoltage) }
            item {
                Button(onClick = vm::startChargeTest, modifier = Modifier.fillMaxWidth()) { Text("Erneut testen") }
            }
        } else {
            item {
                Text("Schritt 1", color = BmBlue, style = MaterialTheme.typography.headlineMedium)
                Text("Leerlauf Test", color = BmBlue, style = MaterialTheme.typography.headlineSmall)
            }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("1. Starten Sie den Motor")
                        Text("2. Schalten Sie die Scheinwerfer ein")
                        Text("3. Schalten Sie Klimaanlage und andere Verbraucher aus")
                        Text("4. Starten Sie den Test")
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = vm::startChargeTest,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = BmGreen),
                        ) { Text("TEST STARTEN", fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChargeResultCard(title: String, voltage: Float) {
    Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("%.2f V".format(Locale.US, voltage), color = BmGreen, style = MaterialTheme.typography.displaySmall)
            val normalized = ((voltage - 12.0f) / 3.0f).coerceIn(0f, 1f)
            LinearProgressIndicator(progress = { normalized }, modifier = Modifier.fillMaxWidth())
            Text(if (voltage in 13.0f..14.7f) "Spannung im Normalbereich" else "Spannung außerhalb des Normalbereichs")
        }
    }
}

@Composable
private fun HistoryScreen(state: Bm2State, vm: Bm2ViewModel, innerPadding: PaddingValues) {
    val context = LocalContext.current
    val rawExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (uri != null) Toast.makeText(context, if (vm.exportHistoryRaw(uri)) "Rohdaten gespeichert" else "Speichern fehlgeschlagen", Toast.LENGTH_SHORT).show()
    }
    val csvExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        if (uri != null) Toast.makeText(context, if (vm.exportHistoryCsv(uri)) "CSV gespeichert" else "Speichern fehlgeschlagen", Toast.LENGTH_SHORT).show()
    }

    val events = state.history.filter { it.eventType == 2 || it.eventType == 3 }.take(40)
    val trips = remember(state.history) { buildTrips(state.history).take(20) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding).background(AppBlack),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.readHistory(720) }, enabled = !state.historyLoading, modifier = Modifier.weight(1f)) { Text("24 h") }
                OutlinedButton(onClick = { vm.readHistory(5040) }, enabled = !state.historyLoading, modifier = Modifier.weight(1f)) { Text("7 Tage") }
                Button(onClick = { vm.readHistory(null) }, enabled = !state.historyLoading, modifier = Modifier.weight(1f)) { Text("Alle") }
            }
        }
        if (state.historyLoading) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("History wird geladen …")
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text("${state.historyReceivedBytes / 1024} KiB empfangen", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        item {
            HistoryChart(
                samples = downsampleForChart(state.history, 1200),
                title = "Spannungsverlauf · ${state.history.size} Punkte",
                modifier = Modifier.fillMaxWidth().height(270.dp),
            )
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("History", style = MaterialTheme.typography.titleLarge)
                    Text("Dekodiert: ${state.history.size} Punkte")
                    Text("Rohtransfer: ${state.historyRawBytes} Byte")
                    Text("4-Byte-Format: VVV / K / YYY / Ereignis", style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
                    Text("Ereignis 2 = Motorstart · Ereignis 3 = Motor aus", style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
                    if (state.historyTrailingBytes == 0 && state.history.isNotEmpty()) {
                        Text("Parserausrichtung: vollständig · keine Restbytes", color = BmGreen, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { csvExportLauncher.launch("openbm2-history.csv") },
                    enabled = state.history.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                ) { Text("CSV exportieren") }
                OutlinedButton(
                    onClick = { rawExportLauncher.launch("openbm2-history-raw.bin") },
                    enabled = state.historyRawSaved,
                    modifier = Modifier.weight(1f),
                ) { Text("RAW speichern") }
            }
        }

        if (trips.isNotEmpty()) {
            item { Text("Fahrten aus Start/Stop-Markern", style = MaterialTheme.typography.titleMedium, color = BmOrange) }
            items(trips) { trip ->
                Card(colors = CardDefaults.cardColors(containerColor = Panel2), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Start vor ~${trip.startAgeMinutes} min · Ende vor ~${trip.endAgeMinutes} min")
                        Text("Dauer ~${trip.durationMinutes} min", color = Color.LightGray)
                        trip.crankVoltage?.let { Text("Startspannung %.2f V".format(Locale.US, it), color = BmOrange) }
                    }
                }
            }
        }

        if (events.isNotEmpty()) {
            item { Text("Letzte Ereignisse", style = MaterialTheme.typography.titleMedium) }
            items(events) { sample ->
                Card(colors = CardDefaults.cardColors(containerColor = Panel2), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text(Bm2Protocol.eventName(sample.eventType), color = if (sample.eventType == 2) BmOrange else BmBlue)
                            Text("vor ~${sample.slotIndex * 2} min", style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("%.2f V".format(Locale.US, sample.voltage))
                            if (sample.eventType == 2) Text("Start %.2f V".format(Locale.US, sample.secondaryVoltage), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

private data class TripUi(
    val startAgeMinutes: Int,
    val endAgeMinutes: Int,
    val durationMinutes: Int,
    val crankVoltage: Float?,
)

private fun buildTrips(samples: List<HistorySample>): List<TripUi> {
    if (samples.isEmpty()) return emptyList()
    val chronological = samples.sortedByDescending { it.slotIndex }
    var start: HistorySample? = null
    val trips = mutableListOf<TripUi>()
    chronological.forEach { sample ->
        when (sample.eventType) {
            2 -> start = sample
            3 -> {
                val s = start
                if (s != null && s.slotIndex >= sample.slotIndex) {
                    val duration = (s.slotIndex - sample.slotIndex) * 2
                    trips += TripUi(
                        startAgeMinutes = s.slotIndex * 2,
                        endAgeMinutes = sample.slotIndex * 2,
                        durationMinutes = duration,
                        crankVoltage = s.secondaryVoltage.takeIf { it in 5f..15f },
                    )
                    start = null
                }
            }
        }
    }
    return trips.reversed()
}

private fun downsampleForChart(samples: List<HistorySample>, maxPoints: Int): List<HistorySample> {
    if (samples.size <= maxPoints) return samples
    val step = max(1, samples.size / maxPoints)
    return samples.filterIndexed { index, _ -> index % step == 0 }.take(maxPoints)
}

@Composable
private fun HistoryChart(samples: List<HistorySample>, title: String, modifier: Modifier = Modifier) {
    Card(colors = CardDefaults.cardColors(containerColor = Color.Black), modifier = modifier) {
        Column(Modifier.fillMaxSize().padding(10.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = Color.LightGray)
            Spacer(Modifier.height(6.dp))
            Canvas(Modifier.fillMaxSize()) {
                val left = 42.dp.toPx()
                val top = 8.dp.toPx()
                val right = size.width - 8.dp.toPx()
                val bottom = size.height - 24.dp.toPx()
                val graphW = max(1f, right - left)
                val graphH = max(1f, bottom - top)
                val minV = 9f
                val maxV = 15f

                fun y(v: Float): Float = bottom - ((v.coerceIn(minV, maxV) - minV) / (maxV - minV)) * graphH

                listOf(9f, 11f, 12f, 13f, 15f).forEach { value ->
                    val yy = y(value)
                    drawLine(Grid.copy(alpha = 0.55f), Offset(left, yy), Offset(right, yy), strokeWidth = 1f)
                }
                for (i in 0..6) {
                    val xx = left + graphW * i / 6f
                    drawLine(Grid.copy(alpha = 0.35f), Offset(xx, top), Offset(xx, bottom), strokeWidth = 1f)
                }

                if (samples.size >= 2) {
                    val chronological = samples.reversed()
                    val path = Path()
                    chronological.forEachIndexed { index, sample ->
                        val x = left + graphW * index / max(1, chronological.lastIndex).toFloat()
                        val yy = y(sample.voltage)
                        if (index == 0) path.moveTo(x, yy) else path.lineTo(x, yy)
                        if (sample.eventType == 2 || sample.eventType == 3) {
                            drawCircle(if (sample.eventType == 2) BmOrange else BmBlue, radius = 3.5.dp.toPx(), center = Offset(x, yy))
                        }
                    }
                    drawPath(path, color = BmGreen, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
                }

                val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.LTGRAY
                    textSize = 11.sp.toPx()
                }
                drawContext.canvas.nativeCanvas.apply {
                    drawText("15.0V", 0f, y(15f) + 4.dp.toPx(), paint)
                    drawText("13.0V", 0f, y(13f) + 4.dp.toPx(), paint)
                    drawText("12.0V", 0f, y(12f) + 4.dp.toPx(), paint)
                    drawText("9.0V", 6.dp.toPx(), y(9f), paint)
                    if (samples.isNotEmpty()) {
                        val hours = samples.size * 2f / 60f
                        drawText("-${"%.1f".format(Locale.US, hours)}h", left, size.height - 3.dp.toPx(), paint)
                        drawText("jetzt", right - 30.dp.toPx(), size.height - 3.dp.toPx(), paint)
                    }
                }
            }
        }
    }
}

@Composable
private fun CrankChart(curve: List<Float>, modifier: Modifier = Modifier) {
    Card(colors = CardDefaults.cardColors(containerColor = Color.Black), modifier = modifier) {
        Canvas(Modifier.fillMaxSize().padding(12.dp)) {
            if (curve.size < 2) return@Canvas
            val left = 34.dp.toPx()
            val top = 10.dp.toPx()
            val right = size.width - 8.dp.toPx()
            val bottom = size.height - 28.dp.toPx()
            val minV = 6f
            val maxV = 15f
            fun y(v: Float) = bottom - ((v.coerceIn(minV, maxV) - minV) / (maxV - minV)) * (bottom - top)
            listOf(6f, 9f, 12f, 15f).forEach { v ->
                drawLine(Grid.copy(alpha = 0.5f), Offset(left, y(v)), Offset(right, y(v)), strokeWidth = 1f)
            }
            val path = Path()
            curve.forEachIndexed { index, v ->
                val x = left + (right - left) * index / max(1, curve.lastIndex).toFloat()
                if (index == 0) path.moveTo(x, y(v)) else path.lineTo(x, y(v))
            }
            drawPath(path, BmOrange, style = Stroke(width = 2.dp.toPx()))

            val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.LTGRAY
                textSize = 11.sp.toPx()
            }
            drawContext.canvas.nativeCanvas.apply {
                drawText("15V", 0f, y(15f) + 4.dp.toPx(), paint)
                drawText("12V", 0f, y(12f) + 4.dp.toPx(), paint)
                drawText("9V", 5.dp.toPx(), y(9f) + 4.dp.toPx(), paint)
                drawText("0s", left, size.height - 4.dp.toPx(), paint)
                drawText("%.2fs".format(Locale.US, curve.size * 0.01f), right - 36.dp.toPx(), size.height - 4.dp.toPx(), paint)
            }
        }
    }
}

private fun statusName(status: Int): String = when (status) {
    1 -> "Batterie in Ordnung"
    2 -> "Batterie niedrig"
    3 -> "Batterie leer"
    4 -> "Batterie wird geladen"
    else -> "Status unbekannt"
}

private fun statusColor(status: Int): Color = when (status) {
    1 -> BmGreen
    2 -> BmOrange
    3 -> BmRed
    4 -> BmGreen
    else -> Color.LightGray
}
