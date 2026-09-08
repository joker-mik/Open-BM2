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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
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
private val Grid = Color(0xFF56606A)

private val OpenBm2Colors = darkColorScheme(
    primary = Accent,
    secondary = Good,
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
    var showSettings by remember { mutableStateOf(false) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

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

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = Panel, modifier = Modifier.fillMaxWidth(0.82f)) {
                Spacer(Modifier.height(24.dp))
                Text("Open BM2", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(20.dp))
                DrawerEntry("Übersicht") {
                    showSettings = false
                    scope.launch { drawerState.close() }
                }
                DrawerEntry("Gerät & Einstellungen") {
                    showSettings = true
                    scope.launch { drawerState.close() }
                }
                Spacer(Modifier.height(12.dp))
                Text("Offline · keine Internet-Berechtigung", color = Good, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(20.dp))
            }
        },
    ) {
        Scaffold(
            containerColor = AppBlack,
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(if (showSettings) "Einstellungen" else vm.preferredDisplayName, fontWeight = FontWeight.SemiBold)
                            Text(connectionLabel(state), style = MaterialTheme.typography.labelSmall, color = connectionColor(state))
                        }
                    },
                    navigationIcon = {
                        Text(
                            "☰",
                            fontSize = 28.sp,
                            modifier = Modifier.padding(horizontal = 18.dp).clickable { scope.launch { drawerState.open() } },
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = AppBlack, titleContentColor = Color.White),
                )
            },
            bottomBar = {
                if (!showSettings) {
                    NavigationBar(containerColor = Color(0xFF11151A)) {
                        listOf("Spannung", "Start", "Ladetest", "Historie").forEachIndexed { index, label ->
                            NavigationBarItem(
                                selected = page == index,
                                onClick = { page = index },
                                icon = { Text(listOf("V", "↯", "+", "⌁")[index], fontSize = 20.sp) },
                                label = { Text(label, maxLines = 1) },
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            when {
                showSettings -> SettingsScreen(state, vm, innerPadding, ::requestPermissionsAndScan)
                !state.connected -> HomeConnectionScreen(state, vm, innerPadding, ::requestPermissionsAndScan)
                page == 0 -> VoltageScreen(state, vm, innerPadding)
                page == 1 -> CrankScreen(state, vm, innerPadding)
                page == 2 -> ChargeScreen(state, vm, innerPadding)
                else -> HistoryScreen(state, vm, innerPadding)
            }
        }
    }
}

@Composable
private fun DrawerEntry(label: String, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 16.dp),
    )
}

@Composable
private fun HomeConnectionScreen(
    state: OpenBm2State,
    vm: Bm2ViewModel,
    innerPadding: PaddingValues,
    requestScan: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding).background(AppBlack),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Text("Batteriemonitor", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text("Ein Gerät einrichten, danach direkt verbinden.", color = Color.LightGray)
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (vm.preferredAddress == null) {
                        Text("Noch kein Gerät eingerichtet", style = MaterialTheme.typography.titleLarge)
                        Text("Öffne das Hamburger-Menü oder suche jetzt einmal nach deinem BM2.", color = Color.LightGray)
                        Button(onClick = requestScan, modifier = Modifier.fillMaxWidth()) { Text("Gerät suchen") }
                    } else {
                        Text(vm.preferredDisplayName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(vm.preferredBluetoothName ?: "BM2", color = Color.LightGray)
                        Text(vm.preferredAddress ?: "", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                        Button(onClick = vm::connectPreferred, enabled = !state.connecting, modifier = Modifier.fillMaxWidth()) {
                            Text(if (state.connecting) "Verbinde …" else "Verbinden")
                        }
                    }
                    Text(state.statusText, style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
                }
            }
        }

        if (state.scanning || state.devices.isNotEmpty()) {
            item { Text("Geräte in der Nähe", style = MaterialTheme.typography.titleMedium) }
            items(state.devices, key = { it.address }) { device ->
                DeviceRow(device) { vm.connect(device) }
            }
            if (state.scanning) {
                item { OutlinedButton(onClick = vm::stopScan, modifier = Modifier.fillMaxWidth()) { Text("Suche stoppen") } }
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    state: OpenBm2State,
    vm: Bm2ViewModel,
    innerPadding: PaddingValues,
    requestScan: () -> Unit,
) {
    var name by remember(vm.preferredDisplayName) { mutableStateOf(vm.preferredDisplayName) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding).background(AppBlack),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Gerät", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    if (vm.preferredAddress == null) {
                        Text("Kein bevorzugtes Gerät gespeichert", color = Color.LightGray)
                    } else {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            label = { Text("Name in Open BM2") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(onClick = { vm.renamePreferredDevice(name) }, modifier = Modifier.fillMaxWidth()) { Text("Name speichern") }
                        Text("Bluetooth: ${vm.preferredBluetoothName ?: "unbekannt"}", color = Color.LightGray)
                        Text(vm.preferredAddress ?: "", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                        if (!state.connected) {
                            OutlinedButton(onClick = vm::connectPreferred, modifier = Modifier.fillMaxWidth()) { Text("Verbindung testen") }
                        }
                        TextButton(onClick = vm::forgetPreferredDevice, modifier = Modifier.fillMaxWidth()) { Text("Gerät vergessen", color = Bad) }
                    }
                    OutlinedButton(onClick = requestScan, modifier = Modifier.fillMaxWidth()) {
                        Text(if (state.scanning) "Suche läuft …" else if (vm.preferredAddress == null) "Gerät suchen" else "Gerät wechseln")
                    }
                }
            }
        }

        if (state.devices.isNotEmpty()) {
            item { Text("Gefundene Geräte", style = MaterialTheme.typography.titleMedium) }
            items(state.devices, key = { it.address }) { device -> DeviceRow(device) { vm.connect(device) } }
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Firmware", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(state.firmware?.let { "Version ${it.version}" } ?: "Noch nicht gelesen")
                    Button(onClick = vm::readFirmware, enabled = state.connected, modifier = Modifier.fillMaxWidth()) { Text("Firmware-Version auslesen") }
                }
            }
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Lokale Daten", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("History: ${state.history.size} Punkte")
                    state.historyLastUpdatedMillis?.let { Text("Zuletzt aktualisiert: ${formatDate(it)}", color = Color.LightGray) }
                    Text("Filter arbeiten nur mit lokal gespeicherten Daten und lösen keinen neuen BLE-Download aus.", style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
                }
            }
        }
    }
}

@Composable
private fun DeviceRow(device: ScanDevice, onConnect: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = Panel2), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text(device.name, fontWeight = FontWeight.SemiBold)
                Text(device.address, color = Color.Gray, style = MaterialTheme.typography.bodySmall)
            }
            Button(onClick = onConnect) { Text("Auswählen") }
        }
    }
}

@Composable
private fun VoltageScreen(state: OpenBm2State, vm: Bm2ViewModel, innerPadding: PaddingValues) {
    val live = state.live
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding).background(AppBlack),
        contentPadding = PaddingValues(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { VoltageOrb(live?.voltage) }
        item {
            Text(
                if (live == null) "Warte auf Messwert" else statusName(live.status),
                color = statusColor(live?.status ?: 0),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            live?.let { Text("Ladezustand ${it.soc}%", color = Color.LightGray) }
        }
        if (state.history.isNotEmpty()) {
            item {
                HistoryChart(
                    samples = filterByAge(state.history, 24 * 60),
                    title = "Letzte 24 Stunden · lokal",
                    modifier = Modifier.fillMaxWidth().height(250.dp),
                )
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Gerät", style = MaterialTheme.typography.titleMedium)
                    Text(state.firmware?.let { "Firmware ${it.version}" } ?: "Firmware noch nicht gelesen", color = Color.LightGray)
                    Text("History wird nicht automatisch neu geladen.", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                    OutlinedButton(onClick = vm::disconnect, modifier = Modifier.fillMaxWidth()) { Text("Trennen") }
                }
            }
        }
    }
}

@Composable
private fun VoltageOrb(voltage: Float?) {
    Box(
        modifier = Modifier.size(245.dp).border(5.dp, Accent.copy(alpha = 0.5f), CircleShape).background(Accent.copy(alpha = 0.12f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            voltage?.let { "%.2f V".format(Locale.US, it) } ?: "--.-- V",
            fontSize = 44.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun CrankScreen(state: OpenBm2State, vm: Bm2ViewModel, innerPadding: PaddingValues) {
    val result = state.crankTest
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding).background(AppBlack),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (state.crankLoading) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Letzten Startvorgang lesen", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(state.crankStageText, color = Color.LightGray)
                        if (state.crankReceivedBytes > 0) {
                            Text("Tatsächlich empfangen: ${state.crankReceivedBytes} Byte", color = Accent, fontWeight = FontWeight.SemiBold)
                        }
                        Text("Die Abfrage endet nach spätestens 3 Sekunden mit Ergebnis oder Fehlermeldung.", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                    }
                }
            }
        } else if (result == null) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Startvorgang", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text("Der zuletzt im BM2 gespeicherte Startvorgang wird direkt abgefragt.", color = Color.LightGray)
                        if (state.crankStageText != "Bereit") Text(state.crankStageText, color = Warn)
                        Button(onClick = vm::readCrankTest, modifier = Modifier.fillMaxWidth()) { Text("Letzten Starttest lesen") }
                    }
                }
            }
        } else {
            item {
                val ok = result.status == 1
                Text(if (ok) "Startsystem in Ordnung" else "Startspannung prüfen", color = if (ok) Good else Warn, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Startspannung", style = MaterialTheme.typography.titleMedium)
                        Text("%.2f V".format(Locale.US, result.crankVoltage), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = if (result.status == 1) Good else Warn)
                        result.curveMinimum?.let { Text("Kurvenminimum %.2f V".format(Locale.US, it), color = Color.LightGray) }
                        state.crankEstimatedAgeSeconds?.let { Text("Geschätzt vor %.1f s".format(Locale.US, it), color = Color.LightGray) }
                    }
                }
            }
            if (result.curve.size >= 2) item { CrankChart(result.curve, Modifier.fillMaxWidth().height(250.dp)) }
            item { OutlinedButton(onClick = vm::readCrankTest, modifier = Modifier.fillMaxWidth()) { Text("Erneut lesen") } }
        }
    }
}

@Composable
private fun ChargeScreen(state: OpenBm2State, vm: Bm2ViewModel, innerPadding: PaddingValues) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding).background(AppBlack),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        when {
            state.chargePhase != 0 -> item {
                Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(if (state.chargePhase == 1) "Leerlaufmessung" else "Messung bei höherer Drehzahl", style = MaterialTheme.typography.titleLarge)
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(state.chargeStatusText, color = Color.LightGray)
                    }
                }
            }
            state.chargeTest != null -> {
                val result = state.chargeTest
                item { ResultVoltageCard("Leerlauf", result.idleVoltage) }
                item { ResultVoltageCard("Hohe Drehzahl", result.highVoltage) }
                item { Button(onClick = vm::startChargeTest, modifier = Modifier.fillMaxWidth()) { Text("Erneut testen") } }
            }
            else -> item {
                Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Ladesystem testen", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text("Motor starten, Scheinwerfer einschalten und den Anweisungen folgen.", color = Color.LightGray)
                        Button(onClick = vm::startChargeTest, modifier = Modifier.fillMaxWidth()) { Text("Test starten") }
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultVoltageCard(label: String, voltage: Float) {
    Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            Text("%.2f V".format(Locale.US, voltage), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = Good)
        }
    }
}

private enum class HistoryPeriod(val label: String, val maxAgeMinutes: Int?) {
    DAY("24 h", 24 * 60),
    WEEK("7 Tage", 7 * 24 * 60),
    MONTH("30 Tage", 30 * 24 * 60),
    ALL("Alle", null),
}

private enum class HistoryType(val label: String) {
    ALL("Alle Daten"), EVENTS("Ereignisse"), STARTS("Starts"), STOPS("Stopps"),
}

@Composable
private fun HistoryScreen(state: OpenBm2State, vm: Bm2ViewModel, innerPadding: PaddingValues) {
    val context = LocalContext.current
    var period by remember { mutableStateOf(HistoryPeriod.DAY) }
    var type by remember { mutableStateOf(HistoryType.ALL) }

    val csvExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) Toast.makeText(context, if (vm.exportHistoryCsv(uri)) "CSV gespeichert" else "Export fehlgeschlagen", Toast.LENGTH_SHORT).show()
    }

    val periodFiltered = remember(state.history, period) {
        period.maxAgeMinutes?.let { filterByAge(state.history, it) } ?: state.history
    }
    val filtered = remember(periodFiltered, type) {
        when (type) {
            HistoryType.ALL -> periodFiltered
            HistoryType.EVENTS -> periodFiltered.filter { it.eventType == 2 || it.eventType == 3 }
            HistoryType.STARTS -> periodFiltered.filter { it.eventType == 2 }
            HistoryType.STOPS -> periodFiltered.filter { it.eventType == 3 }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding).background(AppBlack),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text("Zeitraum", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HistoryPeriod.entries.forEach { p ->
                    FilterChip(selected = p == period, onClick = { period = p }, label = { Text(p.label) })
                }
            }
        }
        item {
            Text("Anzeigen", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HistoryType.entries.forEach { t ->
                    FilterChip(selected = t == type, onClick = { type = t }, label = { Text(t.label) })
                }
            }
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Lokale History", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("${state.history.size} gespeichert · ${filtered.size} aktuell angezeigt")
                    state.historyLastUpdatedMillis?.let { Text("Stand: ${formatDate(it)}", color = Color.LightGray) }
                    Text("Zeitraum und Ereignisfilter arbeiten lokal. Es wird dabei nichts neu vom BM2 gelesen.", style = MaterialTheme.typography.bodySmall, color = Good)
                }
            }
        }

        if (state.historyLoading) {
            item {
                val expected = state.historyRequestedCount?.let { it * 4L + 19L }
                val progress = expected?.takeIf { it > 0 }?.let { (state.historyReceivedBytes.toFloat() / it.toFloat()).coerceIn(0f, 1f) }
                Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("History wird vom Gerät aktualisiert …")
                        if (progress != null) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth()) else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text("${state.historyReceivedBytes} Byte empfangen${expected?.let { " von ca. $it Byte" } ?: ""}", color = Color.LightGray)
                    }
                }
            }
        }

        if (periodFiltered.isNotEmpty()) {
            item { HistoryChart(periodFiltered, "Spannungsverlauf · ${period.label}", Modifier.fillMaxWidth().height(270.dp)) }
        }

        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.readHistory(null) }, enabled = state.connected && !state.historyLoading, modifier = Modifier.weight(1f)) { Text("Vom Gerät aktualisieren") }
                OutlinedButton(onClick = { csvExportLauncher.launch("openbm2-history.csv") }, enabled = state.history.isNotEmpty(), modifier = Modifier.weight(1f)) { Text("CSV") }
            }
        }

        if (filtered.isEmpty()) {
            item { Text("Für diesen Filter liegen keine Daten vor.", color = Color.LightGray) }
        } else {
            items(filtered.take(80)) { sample ->
                Card(colors = CardDefaults.cardColors(containerColor = Panel2), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text(Bm2Protocol.eventName(sample.eventType), color = eventColor(sample.eventType))
                            Text(ageLabel(sample.slotIndex * 2), style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("%.2f V".format(Locale.US, sample.voltage), fontWeight = FontWeight.SemiBold)
                            if (sample.eventType == 2 && sample.secondaryVoltage in 4f..18f) {
                                Text("Start %.2f V".format(Locale.US, sample.secondaryVoltage), style = MaterialTheme.typography.bodySmall, color = Warn)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun filterByAge(samples: List<HistorySample>, maxAgeMinutes: Int): List<HistorySample> =
    samples.filter { it.slotIndex * 2 <= maxAgeMinutes }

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
                if (samples.size >= 2) {
                    val chronological = samples.asReversed()
                    val path = Path()
                    chronological.forEachIndexed { index, sample ->
                        val denominator = max(1, chronological.lastIndex).toFloat()
                        val x = left + graphW * index / denominator
                        val yy = y(sample.voltage)
                        if (index == 0) path.moveTo(x, yy) else path.lineTo(x, yy)
                        if (sample.eventType == 2 || sample.eventType == 3) drawCircle(eventColor(sample.eventType), 3.5.dp.toPx(), Offset(x, yy))
                    }
                    drawPath(path, color = Good, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
                }
                val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.LTGRAY
                    textSize = 11.sp.toPx()
                }
                drawContext.canvas.nativeCanvas.apply {
                    drawText("15V", 5.dp.toPx(), y(15f) + 4.dp.toPx(), paint)
                    drawText("12V", 5.dp.toPx(), y(12f) + 4.dp.toPx(), paint)
                    drawText("9V", 10.dp.toPx(), y(9f), paint)
                    drawText("älter", left, size.height - 3.dp.toPx(), paint)
                    drawText("jetzt", right - 30.dp.toPx(), size.height - 3.dp.toPx(), paint)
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
            fun y(v: Float) = bottom - ((v.coerceIn(6f, 15f) - 6f) / 9f) * (bottom - top)
            val path = Path()
            curve.forEachIndexed { index, v ->
                val x = left + (right - left) * index / max(1, curve.lastIndex).toFloat()
                if (index == 0) path.moveTo(x, y(v)) else path.lineTo(x, y(v))
            }
            drawPath(path, Warn, style = Stroke(width = 2.dp.toPx()))
        }
    }
}

private fun connectionLabel(state: OpenBm2State): String = when {
    state.connected -> "● Verbunden"
    state.connecting -> "◌ Verbinde …"
    else -> "○ Nicht verbunden"
}

private fun connectionColor(state: OpenBm2State): Color = when {
    state.connected -> Good
    state.connecting -> Accent
    else -> Color.Gray
}

private fun statusName(status: Int): String = when (status) {
    1 -> "Batterie in Ordnung"
    2 -> "Batterie niedrig"
    3 -> "Batterie leer"
    4 -> "Batterie wird geladen"
    else -> "Status unbekannt"
}

private fun statusColor(status: Int): Color = when (status) {
    1, 4 -> Good
    2 -> Warn
    3 -> Bad
    else -> Color.LightGray
}

private fun eventColor(type: Int): Color = when (type) {
    2 -> Warn
    3 -> Accent
    else -> Color.LightGray
}

private fun ageLabel(minutes: Int): String = when {
    minutes < 60 -> "vor ~$minutes min"
    minutes < 24 * 60 -> "vor ~${minutes / 60} h"
    else -> "vor ~${minutes / (24 * 60)} Tagen"
}

private fun formatDate(time: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(time))
