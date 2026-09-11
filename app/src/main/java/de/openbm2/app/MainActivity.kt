package de.openbm2.app

import android.Manifest
import android.content.Intent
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
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import de.openbm2.app.ble.OpenBm2State
import de.openbm2.app.ble.ScanDevice
import de.openbm2.app.protocol.Bm2Protocol
import de.openbm2.app.protocol.HistorySample
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

private val AppBlack = Color(0xFF07090C)
private val Panel = Color(0xFF15191F)
private val Panel2 = Color(0xFF20262E)
private val Accent = Color(0xFF4AA8FF)
private val Good = Color(0xFF6BCB77)
private val Warn = Color(0xFFFFB14A)
private val Bad = Color(0xFFFF625A)
private const val FIVE_MINUTES_MS = 5 * 60 * 1000L

private data class VoltagePoint(val timeMillis: Long, val voltage: Float)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = AppBlack, surface = Panel)) { OpenBm2App() } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OpenBm2App(vm: Bm2ViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    var page by remember { mutableIntStateOf(0) }
    var settings by remember { mutableStateOf(false) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.all { it }) {
            if (vm.preferredAddress != null) vm.scanPreferredBroadcast() else vm.scan()
        }
    }
    fun scanWithPermission() {
        val p = if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
            )
        } else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        permissionLauncher.launch(p)
    }

    LaunchedEffect(Unit) {
        if (vm.preferredAddress != null && !state.connected && !state.connecting) vm.scanPreferredBroadcast()
    }

    ModalNavigationDrawer(drawerState = drawer, drawerContent = {
        ModalDrawerSheet(drawerContainerColor = Panel) {
            Spacer(Modifier.height(22.dp))
            Text("Open BM2", fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(20.dp))
            Text("Uebersicht", modifier = Modifier.fillMaxWidth().clickable { settings = false; page = 0; scope.launch { drawer.close() } }.padding(20.dp))
            Text("Geraet & Einstellungen", modifier = Modifier.fillMaxWidth().clickable { settings = true; scope.launch { drawer.close() } }.padding(20.dp))
            Text("Meldungen", modifier = Modifier.fillMaxWidth().clickable { context.startActivity(Intent(context, NotificationSettingsActivity::class.java)); scope.launch { drawer.close() } }.padding(20.dp))
            Spacer(Modifier.height(12.dp))
            Text("Offline - keine Internet-Berechtigung", color = Good, modifier = Modifier.padding(20.dp))
        }
    }) {
        Scaffold(containerColor = AppBlack, topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(if (settings) "Einstellungen" else vm.preferredDisplayName)
                        Text(connectionLabel(state), fontSize = 12.sp, color = if (state.connected) Good else Color.Gray)
                    }
                },
                navigationIcon = {
                    Text("=", fontSize = 28.sp, modifier = Modifier.padding(16.dp).clickable { scope.launch { drawer.open() } })
                },
                actions = {
                    if (vm.preferredAddress != null || state.connected) {
                        TextButton(
                            onClick = {
                                when {
                                    state.connected -> vm.disconnect()
                                    state.connecting -> Unit
                                    else -> vm.connectPreferred()
                                }
                            },
                            enabled = !state.connecting,
                        ) {
                            Text(
                                when {
                                    state.connected -> "Trennen"
                                    state.connecting -> "Verbinde..."
                                    else -> "Verbinden"
                                },
                                color = if (state.connected) Warn else Accent,
                            )
                        }
                    }
                },
            )
        }, bottomBar = {
            if (!settings) NavigationBar(containerColor = Color(0xFF11151A)) {
                listOf("Spannung", "Start", "Ladetest", "Historie").forEachIndexed { i, label ->
                    NavigationBarItem(selected = page == i, onClick = { page = i }, icon = { Text(listOf("V", "S", "+", "H")[i]) }, label = { Text(label) })
                }
            }
        }) { pad ->
            when {
                settings -> SettingsScreen(state, vm, pad, ::scanWithPermission)
                page == 0 -> VoltageScreen(state, vm, pad)
                page == 1 && state.connected -> CrankScreen(state, vm, pad)
                page == 2 && state.connected -> ChargeScreen(state, vm, pad)
                page == 3 -> HistoryScreen(state, vm, pad)
                else -> NeedsConnectionScreen(state, vm, pad)
            }
        }
    }
}

@Composable
private fun NeedsConnectionScreen(state: OpenBm2State, vm: Bm2ViewModel, pad: PaddingValues) {
    LazyColumn(Modifier.fillMaxSize().padding(pad).background(AppBlack), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Verbindung erforderlich", fontWeight = FontWeight.Bold, fontSize = 22.sp)
                    Text("Diese Funktion benoetigt eine direkte GATT-Verbindung zum BM2.", color = Color.LightGray)
                    if (vm.preferredAddress != null) Button(onClick = vm::connectPreferred, enabled = !state.connecting, modifier = Modifier.fillMaxWidth()) { Text(if (state.connecting) "Verbinde..." else "Verbinden") }
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(state: OpenBm2State, vm: Bm2ViewModel, pad: PaddingValues, scan: () -> Unit) {
    var name by remember(vm.preferredDisplayName) { mutableStateOf(vm.preferredDisplayName) }
    LazyColumn(Modifier.fillMaxSize().padding(pad).background(AppBlack), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Geraet", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    Text(vm.preferredAddress ?: "Noch kein BM2 gespeichert", color = Color.Gray)
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
                    Button(onClick = { vm.renamePreferredDevice(name) }, modifier = Modifier.fillMaxWidth()) { Text("Name speichern") }
                    OutlinedButton(onClick = scan, modifier = Modifier.fillMaxWidth()) { Text("Geraet suchen / wechseln") }
                    TextButton(onClick = vm::forgetPreferredDevice, modifier = Modifier.fillMaxWidth()) { Text("Geraet vergessen", color = Bad) }
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Geraeteinformationen", fontWeight = FontWeight.Bold)
                    if (state.connected) {
                        Text(state.firmware?.let { "Firmware ${it.version} - Quelle: E5/GATT" } ?: "Firmware noch nicht gelesen")
                        Button(onClick = vm::readFirmware) { Text("Firmware lesen") }
                    } else {
                        Text("Firmware: Verbindung erforderlich", color = Color.Gray)
                    }
                    Text("History lokal: ${state.history.size} Punkte")
                    state.historyLastUpdatedMillis?.let { Text("Stand ${formatDate(it)}", color = Color.LightGray) }
                }
            }
        }
        if (!state.connected) {
            items(state.devices, key = { it.address }) { d -> DeviceRow(d) { vm.connect(d) } }
        }
    }
}

@Composable
private fun DeviceRow(device: ScanDevice, select: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = Panel2)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Column { Text(device.name); Text(device.address, color = Color.Gray, fontSize = 12.sp) }
            Button(onClick = select) { Text("Auswaehlen") }
        }
    }
}

@Composable
private fun VoltageScreen(state: OpenBm2State, vm: Bm2ViewModel, pad: PaddingValues) {
    val live = state.live
    val adv = state.advertisement
    val voltage = if (state.connected) live?.voltage else adv?.voltage
    val soc = if (state.connected) live?.soc else adv?.soc
    val status = if (state.connected) live?.status else adv?.status
    val updatedAt = if (state.connected) state.liveReceivedAtMillis else state.advertisementReceivedAtMillis
    val voltagePoints = remember { mutableStateListOf<VoltagePoint>() }
    var detailsExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(updatedAt, voltage) {
        if (updatedAt != null && voltage != null && voltagePoints.lastOrNull()?.timeMillis != updatedAt) {
            voltagePoints += VoltagePoint(updatedAt, voltage)
            val cutoff = updatedAt - FIVE_MINUTES_MS
            while (voltagePoints.isNotEmpty() && voltagePoints.first().timeMillis < cutoff) voltagePoints.removeAt(0)
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(pad).background(AppBlack),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                "Letzte Aktualisierung: ${updatedAt?.let(::formatDate) ?: "-"}",
                color = Color.LightGray,
                fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        item { BatteryGauge(voltage, soc) }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            status?.let(::overviewStatusName) ?: if (state.connected) "Warte auf Livedaten" else "Warte auf Broadcast",
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold,
                            color = status?.let(::statusColor) ?: Color.LightGray,
                        )
                        Text("Batterietyp: ${adv?.let { batteryTypeName(it.batteryType) } ?: "-"}", color = Color.LightGray)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(if (state.connected) "LIVE" else "BROADCAST", color = if (state.connected) Good else Accent, fontWeight = FontWeight.Bold)
                        if (status == 4) Text("Wird geladen...", color = Good, fontSize = 13.sp)
                    }
                }
            }
        }

        if (!state.connected && adv != null) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Panel2), modifier = Modifier.fillMaxWidth().clickable { detailsExpanded = !detailsExpanded }) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(if (detailsExpanded) "Details ausblenden" else "Details anzeigen", fontWeight = FontWeight.Bold)
                        if (detailsExpanded) {
                            Text("MAC: ${state.advertisementAddress ?: vm.preferredAddress ?: "-"}", color = Color.LightGray)
                            Text("Startbezogener Wert: %.2f V".format(Locale.US, adv.savedCrankVoltage), color = Color.LightGray)
                            Text("Startbewertung: ${adv.crankStatus}", color = Color.LightGray)
                            Text("Rohwert Byte 15: ${adv.unknown15}", color = Color.LightGray)
                            Text("Firmware absichtlich nur bei Verbindung", color = Color.Gray, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        item { VoltageTrendChart(voltagePoints.toList(), updatedAt) }
    }
}

@Composable
private fun BatteryGauge(voltage: Float?, soc: Int?) {
    Box(Modifier.fillMaxWidth().height(250.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(225.dp)) {
            val stroke = 18.dp.toPx()
            val inset = stroke / 2f
            val arcSize = Size(size.width - stroke, size.height - stroke)
            val topLeft = Offset(inset, inset)
            drawArc(Panel2, 135f, 270f, false, topLeft, arcSize, style = Stroke(width = stroke, cap = StrokeCap.Round))
            if (soc != null) {
                drawArc(Good, 135f, 270f * soc.coerceIn(0, 100) / 100f, false, topLeft, arcSize, style = Stroke(width = stroke, cap = StrokeCap.Round))
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(voltage?.let { "%.2f V".format(Locale.US, it) } ?: "--.-- V", fontSize = 42.sp, fontWeight = FontWeight.Bold)
            Text(soc?.let { "$it %" } ?: "-- %", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Good)
            Text("SOC", color = Color.LightGray, fontSize = 13.sp)
        }
    }
}

@Composable
private fun VoltageTrendChart(points: List<VoltagePoint>, newestTime: Long?) {
    Card(colors = CardDefaults.cardColors(containerColor = Color.Black), modifier = Modifier.fillMaxWidth().height(210.dp)) {
        Column(Modifier.fillMaxSize().padding(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Spannungsverlauf - letzte 5 min", color = Color.LightGray)
                Text("live", color = Good, fontSize = 12.sp)
            }
            Canvas(Modifier.fillMaxSize()) {
                val left = 38.dp.toPx()
                val top = 12.dp.toPx()
                val right = size.width - 8.dp.toPx()
                val bottom = size.height - 24.dp.toPx()
                val minV = 9f
                val maxV = 16f
                val end = newestTime ?: System.currentTimeMillis()
                val start = end - FIVE_MINUTES_MS
                val visible = points.filter { it.timeMillis in start..end }
                val labelPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.LTGRAY; textSize = 10.sp.toPx() }
                listOf(10f, 12f, 14f, 16f).forEach { level ->
                    val y = bottom - ((level - minV) / (maxV - minV)) * (bottom - top)
                    drawLine(Color.DarkGray, Offset(left, y), Offset(right, y), strokeWidth = 1.dp.toPx())
                    drawContext.canvas.nativeCanvas.drawText("${level.toInt()}V", 2.dp.toPx(), y + 3.dp.toPx(), labelPaint)
                }
                drawContext.canvas.nativeCanvas.drawText("-5 min", left, size.height - 3.dp.toPx(), labelPaint)
                drawContext.canvas.nativeCanvas.drawText("jetzt", right - 28.dp.toPx(), size.height - 3.dp.toPx(), labelPaint)
                if (visible.isEmpty()) return@Canvas
                val path = Path()
                visible.forEachIndexed { index, point ->
                    val fraction = ((point.timeMillis - start).toFloat() / FIVE_MINUTES_MS.toFloat()).coerceIn(0f, 1f)
                    val x = left + (right - left) * fraction
                    val y = bottom - ((point.voltage.coerceIn(minV, maxV) - minV) / (maxV - minV)) * (bottom - top)
                    if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    if (visible.size == 1) drawCircle(Good, radius = 3.dp.toPx(), center = Offset(x, y))
                }
                if (visible.size >= 2) drawPath(path, Good, style = Stroke(width = 2.dp.toPx()))
            }
        }
    }
}

@Composable
private fun CrankScreen(state: OpenBm2State, vm: Bm2ViewModel, pad: PaddingValues) {
    val r = state.crankTest
    LazyColumn(Modifier.fillMaxSize().padding(pad).background(AppBlack), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (state.crankLoading) item { Card(colors = CardDefaults.cardColors(containerColor = Panel)) { Column(Modifier.padding(18.dp)) { Text("Startkurve wird gelesen", fontWeight = FontWeight.Bold); LinearProgressIndicator(modifier = Modifier.fillMaxWidth()); Text("${state.crankReceivedBytes} Byte - ${state.crankStageText}", color = Color.LightGray) } } }
        else if (r == null) item { Card(colors = CardDefaults.cardColors(containerColor = Panel)) { Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { Text("Letzter Starttest", fontWeight = FontWeight.Bold, fontSize = 22.sp); Text("E6 wird direkt aus dem BM2 gelesen. Broadcast-Werte werden hier nicht verwendet.", color = Color.LightGray); Button(onClick = vm::readCrankTest, modifier = Modifier.fillMaxWidth()) { Text("Starttest lesen") } } } }
        else {
            item { Card(colors = CardDefaults.cardColors(containerColor = Panel)) { Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { Text("BM2-Bewertung ${r.status}", fontWeight = FontWeight.Bold, color = if (r.status == 1) Good else Warn); Text("BM2-Startwert", color = Color.LightGray); Text("%.2f V".format(Locale.US, r.crankVoltage), fontSize = 36.sp, fontWeight = FontWeight.Bold); Text("Tiefster Kurvenwert", color = Color.LightGray); Text(r.curveMinimum?.let { "%.2f V".format(Locale.US, it) } ?: "-", fontSize = 28.sp, fontWeight = FontWeight.Bold); Text("Diese Werte sind nicht zwingend identisch.", fontSize = 12.sp, color = Warn) } } }
            if (r.curve.size >= 2) item { LineChart(r.curve, 6f, 15f, "E6-Startkurve") }
            item { OutlinedButton(onClick = vm::readCrankTest, modifier = Modifier.fillMaxWidth()) { Text("Erneut lesen") } }
        }
    }
}

@Composable
private fun ChargeScreen(state: OpenBm2State, vm: Bm2ViewModel, pad: PaddingValues) {
    LazyColumn(Modifier.fillMaxSize().padding(pad).background(AppBlack), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Card(colors = CardDefaults.cardColors(containerColor = Panel)) { Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { Text("Ladesystem-Test", fontSize = 22.sp, fontWeight = FontWeight.Bold); Text("Der Test besteht bewusst aus zwei manuellen Schritten. Open BM2 sendet E2 erst nach deiner Bestaetigung.", color = Color.LightGray); when (state.chargePhase) { 0 -> if (state.chargeTest == null) Button(onClick = vm::startChargeTest, modifier = Modifier.fillMaxWidth()) { Text("1 - Leerlauf messen") }; 1 -> { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()); Text("E1: ${state.chargeStatusText}") }; 2 -> { Text(state.chargeStatusText, color = Good); Text("Drehzahl jetzt erhoehen und stabil halten. Erst dann fortfahren."); Button(onClick = vm::continueChargeTest, modifier = Modifier.fillMaxWidth()) { Text("2 - Hohe Drehzahl messen") } }; 3 -> { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()); Text("E2: ${state.chargeStatusText}") } }; Text("Status 4/Activity-Flag sind kein sicherer Motorlaufnachweis.", fontSize = 12.sp, color = Warn) } } }
        state.chargeTest?.let { r -> item { Card(colors = CardDefaults.cardColors(containerColor = Panel)) { Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) { Text("BM2-Ergebnisstatus ${r.status}", fontWeight = FontWeight.Bold); Text("Leerlauf %.2f V".format(Locale.US, r.idleVoltage), fontSize = 26.sp); Text("Hohe Drehzahl %.2f V".format(Locale.US, r.highVoltage), fontSize = 26.sp); Text("Keine automatische Regler-/Diodendiagnose ohne gesicherten Motorlauf.", color = Warn, fontSize = 12.sp); Button(onClick = vm::startChargeTest, modifier = Modifier.fillMaxWidth()) { Text("Neuen Test starten") } } } } }
    }
}

private enum class HistoryType(val label: String) { ALL("Alle"), EVENTS("Ereignisse"), STARTS("Starts"), STOPS("Stopps") }

@Composable
private fun HistoryScreen(state: OpenBm2State, vm: Bm2ViewModel, pad: PaddingValues) {
    val context = LocalContext.current
    var type by remember { mutableStateOf(HistoryType.ALL) }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri -> if (uri != null) Toast.makeText(context, if (vm.exportHistoryCsv(uri)) "CSV gespeichert" else "Export fehlgeschlagen", Toast.LENGTH_SHORT).show() }
    val filtered = when (type) { HistoryType.ALL -> state.history; HistoryType.EVENTS -> state.history.filter { it.eventType in 2..3 }; HistoryType.STARTS -> state.history.filter { it.eventType == 2 }; HistoryType.STOPS -> state.history.filter { it.eventType == 3 } }
    LazyColumn(Modifier.fillMaxSize().padding(pad).background(AppBlack), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { HistoryType.entries.forEach { t -> FilterChip(selected = type == t, onClick = { type = t }, label = { Text(t.label) }) } } }
        item { Card(colors = CardDefaults.cardColors(containerColor = Panel)) { Column(Modifier.padding(16.dp)) { Text("Lokale History", fontWeight = FontWeight.Bold); Text("${state.history.size} gespeichert - ${filtered.size} angezeigt"); Text("Filter loesen keinen neuen BLE-Download aus.", color = Good, fontSize = 12.sp); if (!state.connected) Text("Zum Aktualisieren BM2 verbinden.", color = Warn, fontSize = 12.sp) } } }
        if (state.historyLoading) item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
        item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(onClick = { vm.readHistory(null) }, enabled = state.connected && !state.historyLoading, modifier = Modifier.weight(1f)) { Text("Aktualisieren") }; OutlinedButton(onClick = { csv.launch("openbm2-history.csv") }, enabled = state.history.isNotEmpty(), modifier = Modifier.weight(1f)) { Text("CSV") } } }
        items(filtered.take(100)) { s -> Card(colors = CardDefaults.cardColors(containerColor = Panel2)) { Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) { Column { Text(Bm2Protocol.eventName(s.eventType)); Text("vor ~${s.slotIndex * 2} min", color = Color.Gray, fontSize = 12.sp) }; Column { Text("%.2f V".format(Locale.US, s.voltage)); if (s.eventType == 2 && s.secondaryVoltage in 4f..18f) Text("Start %.2f V".format(Locale.US, s.secondaryVoltage), color = Warn) } } } }
    }
}

@Composable
private fun HistoryChart(samples: List<HistorySample>, title: String) { LineChart(samples.asReversed().map { it.voltage }, 9f, 16f, title) }

@Composable
private fun LineChart(values: List<Float>, minV: Float, maxV: Float, title: String) {
    Card(colors = CardDefaults.cardColors(containerColor = Color.Black), modifier = Modifier.fillMaxWidth().height(240.dp)) { Column(Modifier.fillMaxSize().padding(10.dp)) { Text(title, color = Color.LightGray); Canvas(Modifier.fillMaxSize()) { if (values.size < 2) return@Canvas; val left = 35.dp.toPx(); val top = 10.dp.toPx(); val right = size.width - 8.dp.toPx(); val bottom = size.height - 22.dp.toPx(); val path = Path(); values.forEachIndexed { i, v -> val x = left + (right - left) * i / max(1, values.lastIndex).toFloat(); val y = bottom - ((v.coerceIn(minV, maxV) - minV) / (maxV - minV)) * (bottom - top); if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }; drawPath(path, Good, style = Stroke(width = 2.dp.toPx())); val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.LTGRAY; textSize = 11.sp.toPx() }; drawContext.canvas.nativeCanvas.drawText("%.0fV".format(maxV), 2.dp.toPx(), top + 5.dp.toPx(), paint); drawContext.canvas.nativeCanvas.drawText("%.0fV".format(minV), 2.dp.toPx(), bottom, paint) } } }
}

private fun overviewStatusName(status: Int) = when (status) { 1 -> "Batterie OK"; 2 -> "Batterie niedrig"; 3 -> "Batterie leer"; 4 -> "Laden erkannt"; else -> "Status $status" }
private fun statusName(status: Int) = when (status) { 1 -> "Batterie in Ordnung"; 2 -> "Batterie niedrig"; 3 -> "Batterie leer"; 4 -> "Laden erkannt"; else -> "Status $status" }
private fun statusColor(status: Int) = when (status) { 1, 4 -> Good; 2 -> Warn; 3 -> Bad; else -> Color.LightGray }
private fun batteryTypeName(type: Int) = when (type) { 1 -> "Blei"; 2 -> "AGM"; 3 -> "Benutzerdefiniert"; else -> "Unbekannt" }
private fun connectionLabel(state: OpenBm2State) = when { state.connected -> "Verbunden"; state.connecting -> "Verbinde..."; state.scanning -> "Broadcast aktiv"; else -> "Nicht verbunden" }
private fun formatDate(time: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(time))
