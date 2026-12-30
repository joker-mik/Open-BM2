package de.batterymonitor.app

import android.Manifest
import android.content.res.Configuration
import androidx.compose.ui.platform.LocalConfiguration
import android.graphics.Paint as AndroidPaint
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalUriHandler
import de.batterymonitor.app.ble.BatteryMonitorBleClient
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.batterymonitor.app.ble.BatteryMonitorState
import de.batterymonitor.app.ble.MeasurementSource
import de.batterymonitor.app.ble.ScanDevice
import de.batterymonitor.app.ble.latestBatteryType
import de.batterymonitor.app.ble.latestMeasurement
import de.batterymonitor.app.ble.broadcastSavedStart
import de.batterymonitor.app.ble.latestSavedCurve
import de.batterymonitor.app.ble.BROADCAST_INDICATOR_MS
import de.batterymonitor.app.ble.hasRecentAdvertisement
import de.batterymonitor.app.ble.hasActiveGattConnection
import de.batterymonitor.app.protocol.Bm2Protocol
import de.batterymonitor.app.protocol.HistorySample
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.text.SimpleDateFormat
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
private val Orange = Color(0xFFFF6A00)

private enum class DrawerPage { NONE, SETTINGS, DEVICES, DEVICE_INFO, BATTERY, NOTIFICATIONS, LANGUAGE, EXPORT, DEBUG, HISTORY_UPDATE, LICENSE }
private enum class HistoryType { ALL, EVENTS, STARTS, STOPS }

class MainActivity : ComponentActivity() {
    private val bm2ViewModel: Bm2ViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(20, 23, 30)
        window.navigationBarColor = android.graphics.Color.BLACK
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        window.decorView.systemUiVisibility = 0
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = false
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = AppBlack, surface = Panel)) {
                BatteryMonitorApp(bm2ViewModel)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        bm2ViewModel.onUiStarted()
    }

    override fun onStop() {
        if (!isChangingConfigurations) bm2ViewModel.onUiStopped()
        super.onStop()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BatteryMonitorApp(vm: Bm2ViewModel) {
    val state by vm.state.collectAsState()
    val languageMode by vm.languageMode.collectAsState()
    val displayName by vm.displayName.collectAsState()
    val batterySaving by vm.batterySaveInProgress.collectAsState()
    val german = when (languageMode) {
        Bm2ViewModel.LANGUAGE_DE -> true
        Bm2ViewModel.LANGUAGE_EN -> false
        else -> Locale.getDefault().language.equals("de", ignoreCase = true)
    }
    fun tr(de: String, en: String) = if (german) de else en

    val compact = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val serviceProgress by de.batterymonitor.app.background.HistoryAutoSyncService.progress.collectAsState()
    val backgroundPercent = serviceProgress?.takeIf { it.first.equals(vm.preferredAddress, true) }?.second
    var completed by remember(state.deviceAddress) { mutableStateOf(false) }
    var previousRevision by remember(state.deviceAddress) { mutableStateOf(state.historyResultRevision) }
    LaunchedEffect(state.historyResultRevision, state.historyLoading) {
        completed = !state.historyLoading && state.historyResultRevision > previousRevision
        previousRevision = state.historyResultRevision
        if (completed) {
            delay(1500L)
            completed = false
        }
    }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var drawerPage by rememberSaveable { mutableStateOf(DrawerPage.NONE) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var pendingFullScan by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.all { it }) {
            if (pendingFullScan) vm.scan() else if (vm.preferredAddress != null) vm.scanPreferredBroadcast() else vm.scan()
        }
    }

    fun scanWithPermission(fullScan: Boolean = false) {
        pendingFullScan = fullScan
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

    fun closeDrawerPage() {
        if (drawerPage != DrawerPage.NOTIFICATIONS) page = 0
        drawerPage = DrawerPage.NONE
    }

    // Consume Back while the navigation drawer is open or opening.
    // Once it is closed on a main tab, Android handles Back normally.
    val drawerVisible = drawer.isOpen || drawer.targetValue == DrawerValue.Open
    BackHandler(enabled = drawerVisible || drawerPage != DrawerPage.NONE) {
        if (drawerVisible) {
            scope.launch { drawer.close() }
        } else if (drawerPage != DrawerPage.BATTERY || !batterySaving) {
            closeDrawerPage()
        }
    }

    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = false,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = Panel) {
                Column(Modifier.fillMaxHeight().fillMaxWidth()) {
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                        Spacer(Modifier.height(22.dp))
                        Text("Battery Monitor", fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(20.dp))
                        DrawerEntry(R.drawable.ic_nav_overview, tr("Übersicht", "Overview")) { drawerPage = DrawerPage.NONE; page = 0; scope.launch { drawer.close() } }
                        DrawerEntry(R.drawable.ic_settings, tr("Geräteeinstellung", "Device settings")) { drawerPage = DrawerPage.SETTINGS; scope.launch { drawer.close() } }
                        DrawerEntry(R.drawable.ic_notifications, tr("Meldungen", "Notifications")) {
                            drawerPage = DrawerPage.NOTIFICATIONS; scope.launch { drawer.close() }
                        }
                        DrawerEntry(R.drawable.ic_language, tr("Sprache", "Language")) { drawerPage = DrawerPage.LANGUAGE; scope.launch { drawer.close() } }
                        DrawerEntry(R.drawable.ic_nav_history, tr("Aktualisierung History", "History updates")) { drawerPage = DrawerPage.HISTORY_UPDATE; scope.launch { drawer.close() } }
                        ParkingLocationToggle(german)
                        DrawerEntry(R.drawable.ic_database, tr("Datenexport", "Data export")) { drawerPage = DrawerPage.EXPORT; scope.launch { drawer.close() } }
                        DrawerEntry(R.drawable.ic_database, tr("Broadcast-Debug", "Broadcast debug")) { drawerPage = DrawerPage.DEBUG; scope.launch { drawer.close() } }
                        DrawerEntry(R.drawable.ic_license, tr("Lizenz", "License")) { drawerPage = DrawerPage.LICENSE; scope.launch { drawer.close() } }
                        Spacer(Modifier.height(12.dp))
                    }
                    Text(
                        text = "Version ${BuildConfig.VERSION_NAME}",
                        fontSize = 12.sp,
                        color = Color.LightGray,
                        modifier = Modifier.align(Alignment.End).padding(start = 16.dp, end = 20.dp, top = 8.dp, bottom = 16.dp),
                    )
                }
            }
        },
    ) {
        Scaffold(
            containerColor = AppBlack,
            topBar = {
                TopAppBar(
                    expandedHeight = if (compact) 48.dp else 64.dp,
                    title = {
                        Column {
                            Text(
                                when (drawerPage) {
                                    DrawerPage.SETTINGS -> tr("Geräteeinstellung", "Device settings")
                                    DrawerPage.DEVICES -> tr("Bluetooth-Gerät", "Bluetooth device")
                                    DrawerPage.DEVICE_INFO -> tr("Geräteinformationen", "Device information")
                                    DrawerPage.BATTERY -> tr("Batterieparameter", "Battery parameters")
                                    DrawerPage.NOTIFICATIONS -> tr("Meldungen", "Notifications")
                                    DrawerPage.LANGUAGE -> tr("Sprache", "Language")
                                    DrawerPage.LICENSE -> tr("Lizenz", "License")
                                    DrawerPage.DEBUG -> tr("Broadcast-Debug", "Broadcast debug")
                                    DrawerPage.EXPORT -> tr("Datenexport", "Data export")
                                    DrawerPage.HISTORY_UPDATE -> tr("Aktualisierung History", "History updates")
                                    DrawerPage.NONE -> displayName
                                },
                            )
                        }
                    },
                    navigationIcon = {
                        val menu = drawerPage == DrawerPage.NONE
                        IconButton(
                            enabled = drawerPage != DrawerPage.BATTERY || !batterySaving,
                            onClick = { if (menu) scope.launch { drawer.open() } else closeDrawerPage() },
                        ) {
                            Icon(
                                painterResource(if (menu) R.drawable.ic_menu else R.drawable.ic_arrow_back),
                                contentDescription = if (menu) tr("Menü öffnen", "Open menu") else tr("Zurück", "Back"),
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    },
                    actions = {
                        if (state.historyLoading || completed || backgroundPercent != null) {
                            val percent = when {
                                state.historyLoading -> de.batterymonitor.app.ble.historyPercent(state.historyReceivedBytes, state.historyRequestedCount)
                                backgroundPercent != null -> backgroundPercent
                                else -> 100
                            }
                            Text(percent?.let { "History $it %" } ?: "History …", color = Accent, fontSize = 14.sp)
                        }
                        if (drawerPage in listOf(DrawerPage.NONE, DrawerPage.SETTINGS, DrawerPage.DEVICE_INFO)) {
                            val selected = vm.preferredAddress
                            val receivedAt = state.advertisementReceivedAtMillis
                            val receiving = state.hasRecentAdvertisement(selected, System.currentTimeMillis())
                            val expiredAt by produceState<Long?>(null, selected, receivedAt) {
                                if (receivedAt != null) {
                                    delay((receivedAt + BROADCAST_INDICATOR_MS + 1L - System.currentTimeMillis())
                                        .coerceIn(0L, BROADCAST_INDICATOR_MS + 1L))
                                    value = receivedAt
                                }
                            }
                            val broadcast = receiving && expiredAt != receivedAt
                            val sessions by BatteryMonitorBleClient.activeGattSessions.collectAsState()
                            val gatt = sessions.values.any { it.equals(selected, true) }
                            val nearby = broadcast || gatt
                            val description = when {
                                gatt -> tr("Gerät in Reichweite, GATT verbunden", "Device in range, GATT connected")
                                nearby -> tr("Gerät in Reichweite", "Device in range")
                                else -> tr("Gerät nicht erreichbar", "Device out of range")
                            }
                            Canvas(Modifier.padding(horizontal = 16.dp).size(24.dp).semantics { contentDescription = description }) {
                                val off = Color(0xFF92969C)
                                drawCircle(if (gatt) Accent else off, radius = 10.dp.toPx(), style = Stroke(width = 2.dp.toPx()))
                                drawCircle(if (nearby) Good else off, radius = 5.dp.toPx())
                            }
                        }
                    },
                )
            },
            bottomBar = {
                if (drawerPage == DrawerPage.NONE) {
                    val labels = listOf(
                        tr("Übersicht", "Overview"),
                        tr("Startvorgang", "Cranking"),
                        tr("Ladetest", "Charge"),
                        tr("Fahrten", "Trips"),
                        tr("History", "History"),
                    )
                    val icons = listOf(
                        R.drawable.ic_nav_overview,
                        R.drawable.ic_nav_cranking,
                        R.drawable.ic_nav_charge,
                        R.drawable.ic_nav_trips,
                        R.drawable.ic_nav_history,
                    )
                    NavigationBar(containerColor = Color.Black, modifier = if (compact) Modifier.height(48.dp) else Modifier) {
                        labels.forEachIndexed { i, label ->
                            NavigationBarItem(
                                selected = page == i,
                                onClick = { page = i },
                                icon = {
                                    Icon(
                                        painter = painterResource(icons[i]),
                                        contentDescription = if (compact) label else null,
                                        modifier = Modifier.size(24.dp),
                                    )
                                },
                                label = if (compact) null else ({ Text(label, fontSize = 10.sp) }),
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = Color.White,
                                    unselectedIconColor = Color.White,
                                    selectedTextColor = Color.White,
                                    unselectedTextColor = Color.White,
                                    indicatorColor = Color(0xFF292929),
                                ),
                            )
                        }
                    }
                }
            },
        ) { pad ->
            when (drawerPage) {
                DrawerPage.SETTINGS -> SettingsHubScreen(
                    state = state,
                    vm = vm,
                    pad = pad,
                    german = german,
                    openDevices = { drawerPage = DrawerPage.DEVICES },
                    openBattery = { drawerPage = DrawerPage.BATTERY },
                    openDeviceInfo = { drawerPage = DrawerPage.DEVICE_INFO },
                )
                DrawerPage.DEVICES -> DeviceSelectionScreen(state, vm, pad, german) { scanWithPermission(true) }
                DrawerPage.DEVICE_INFO -> DeviceInfoScreen(state, vm, pad, german) { drawerPage = DrawerPage.NONE; page = 0 }
                DrawerPage.BATTERY -> BatteryParametersScreen(state, vm, pad, german) { drawerPage = DrawerPage.SETTINGS }
                DrawerPage.DEBUG -> BroadcastDebugScreen(vm.preferredAddress, pad, german)
                DrawerPage.LICENSE -> LicenseScreen(pad, german)
                DrawerPage.LANGUAGE -> LanguageScreen(vm, pad, languageMode, german)
                DrawerPage.NOTIFICATIONS -> NotificationSettingsScreen(pad, german)
                DrawerPage.EXPORT -> ExportScreen(vm, pad, german)
                DrawerPage.HISTORY_UPDATE -> HistoryUpdateSettingsScreen(vm, pad, german)
                DrawerPage.NONE -> when (page) {
                    0 -> VoltageScreen(state, vm, pad, german)
                    1 -> CrankScreen(state, vm, pad, german)
                    2 -> ChargeTestScreen(state, vm, pad, german)
                    3 -> TripsScreen(vm, pad, german)
                    else -> HistoryChartScreen(state, vm, pad, german)
                }
            }
        }
    }
}

@Composable
private fun DrawerEntry(icon: Int, text: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp))
        Text(text)
    }
}

@Composable
private fun ParkingLocationToggle(german: Boolean) {
    val context = LocalContext.current
    val enabled by remember(context) { ParkingLocation.enabled(context) }
        .collectAsState(initial = ParkingLocation.isEnabled(context))
    Row(
        Modifier.fillMaxWidth()
            .toggleable(
                value = enabled,
                role = Role.Switch,
                onValueChange = {
                    ParkingLocation.setEnabled(context, it)
                    de.batterymonitor.app.background.BackgroundBleMonitor.refreshService(context, refresh = true)
                },
            )
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(painterResource(R.drawable.ic_parking), contentDescription = null, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (german) "Parkplatz speichern" else "Save parking location")
            Text(
                if (german) "Beim Ausschalten wird die gespeicherte Position gelöscht."
                else "Turning this off deletes the saved location.",
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = Color.LightGray,
            )
        }
        Switch(checked = enabled, onCheckedChange = null)
    }
}

@Composable
private fun SettingsScreen(state: BatteryMonitorState, vm: Bm2ViewModel, pad: PaddingValues, scan: () -> Unit, german: Boolean) {
    fun tr(de: String, en: String) = if (german) de else en
    var name by remember(vm.preferredDisplayName) { mutableStateOf(vm.preferredDisplayName) }
    LazyColumn(Modifier.fillMaxSize().padding(pad).background(AppBlack), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(tr("Gerät", "Device"), fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    Text(vm.preferredAddress ?: tr("Noch kein BM2 gespeichert", "No BM2 saved yet"), color = Color.Gray)
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(tr("Name", "Name")) }, modifier = Modifier.fillMaxWidth())
                    Button(onClick = { vm.renamePreferredDevice(name) }, modifier = Modifier.fillMaxWidth()) { Text(tr("Name speichern", "Save name")) }
                    OutlinedButton(onClick = scan, modifier = Modifier.fillMaxWidth()) { Text(tr("Gerät suchen / wechseln", "Find / change device")) }
                    TextButton(onClick = vm::forgetPreferredDevice, modifier = Modifier.fillMaxWidth()) { Text(tr("Gerät vergessen", "Forget device"), color = Bad) }
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("Geräteinformationen", "Device information"), fontWeight = FontWeight.Bold)
                    if (state.connected) {
                        Text(state.firmware?.let { "Firmware ${it.version} · E5/GATT" } ?: tr("Firmware noch nicht gelesen", "Firmware not read yet"))
                        Button(onClick = vm::readFirmware) { Text(tr("Firmware lesen", "Read firmware")) }
                    } else Text(tr("Firmware: Verbindung erforderlich", "Firmware: connection required"), color = Color.Gray)
                    Text("History: ${state.storedHistory.size}")
                    state.historyLastUpdatedMillis?.let { Text("${tr("Stand", "Updated")} ${formatDate(it)}", color = Color.LightGray) }
                }
            }
        }
        if (!state.connected) items(state.devices, key = { it.address }) { d -> DeviceRow(d, german) { vm.connect(d) } }
    }
}

@Composable
private fun DeviceRow(device: ScanDevice, german: Boolean, select: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = Panel2)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column { Text(device.name); Text(device.address, color = Color.Gray, fontSize = 12.sp) }
            Button(onClick = select) { Text(if (german) "Auswählen" else "Select") }
        }
    }
}

@Composable
private fun LanguageScreen(vm: Bm2ViewModel, pad: PaddingValues, selected: String, german: Boolean) {
    fun tr(de: String, en: String) = if (german) de else en
    LazyColumn(Modifier.fillMaxSize().padding(pad).background(AppBlack), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { LanguageRow("Systemsprache / System language", selected == Bm2ViewModel.LANGUAGE_SYSTEM) { vm.setLanguageMode(Bm2ViewModel.LANGUAGE_SYSTEM) } }
        item { LanguageRow("Deutsch", selected == Bm2ViewModel.LANGUAGE_DE) { vm.setLanguageMode(Bm2ViewModel.LANGUAGE_DE) } }
        item { LanguageRow("English", selected == Bm2ViewModel.LANGUAGE_EN) { vm.setLanguageMode(Bm2ViewModel.LANGUAGE_EN) } }
    }
}

@Composable
private fun LanguageRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = selected, onClick = onClick)
            Text(label, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun ExportScreen(vm: Bm2ViewModel, pad: PaddingValues, german: Boolean) {
    fun tr(de: String, en: String) = if (german) de else en
    val context = LocalContext.current
    val history = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) Toast.makeText(context, if (vm.exportHistoryCsv(uri)) tr("History exportiert", "History exported") else tr("Export fehlgeschlagen", "Export failed"), Toast.LENGTH_SHORT).show()
    }
    val starts = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) Toast.makeText(context, if (vm.exportCrankCsv(uri)) tr("Startvorgänge exportiert", "Crank tests exported") else tr("Export fehlgeschlagen", "Export failed"), Toast.LENGTH_SHORT).show()
    }
    val trips = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) Toast.makeText(context, if (vm.exportTripsCsv(uri)) tr("Fahrten exportiert", "Trips exported") else tr("Export fehlgeschlagen", "Export failed"), Toast.LENGTH_SHORT).show()
    }
    val charge = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) Toast.makeText(context, if (vm.exportChargeCsv(uri)) tr("Ladetest exportiert", "Charging test exported") else tr("Export fehlgeschlagen", "Export failed"), Toast.LENGTH_SHORT).show()
    }
    val crankHistory by vm.crankHistory.collectAsState()
    val exportState by vm.state.collectAsState()
    val hasChargeResult = exportState.chargeTest != null && exportState.chargeTestRecordedAtMillis != null
    LazyColumn(Modifier.fillMaxSize().padding(pad).background(AppBlack), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(tr("CSV-Export", "CSV export"), fontWeight = FontWeight.Bold, fontSize = 21.sp)
                    Button(onClick = { history.launch("batterymonitor-history.csv") }, modifier = Modifier.fillMaxWidth()) { Text(tr("History exportieren", "Export history")) }
                    Button(onClick = { starts.launch("batterymonitor-startvorgaenge.csv") }, modifier = Modifier.fillMaxWidth()) { Text(tr("Startvorgänge exportieren", "Export crank tests")) }
                    Button(onClick = { trips.launch("batterymonitor-fahrten.csv") }, modifier = Modifier.fillMaxWidth()) { Text(tr("Fahrten exportieren", "Export trips")) }
                    Button(
                        onClick = { charge.launch("batterymonitor-ladetest.csv") },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(tr("Letzten Ladetest exportieren", "Export last charging test")) }
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel2)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(tr("Lokale Daten", "Local data"), fontWeight = FontWeight.Bold)
                    Text("History: ${exportState.storedHistory.size}")
                    Text("${tr("Startvorgänge", "Crank tests")}: ${crankHistory.size} / 5")
                    Text("${tr("Fahrten", "Trips")}: ${vm.trips().size}")
                    Text(tr("Letzter Ladetest: ", "Last charging test: ") + (if (hasChargeResult) tr("gespeichert", "saved") else tr("nicht vorhanden", "not available")))
                    Text("${tr("Dateispeicher", "File storage")}: ${formatBytes(vm.localStorageBytes())}")
                    Text(tr("Fahrten werden derzeit aus den 2-Minuten-Start/Stop-Ereignissen der History abgeleitet.", "Trips are currently derived from the 2-minute start/stop history events."), color = Color.LightGray, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun VoltageScreen(state: BatteryMonitorState, vm: Bm2ViewModel, pad: PaddingValues, german: Boolean) {
    fun tr(de: String, en: String) = if (german) de else en
    val preferred = vm.preferredAddress
    val retained by vm.retainedMeasurement.collectAsState()
    val newestReceived = state.latestMeasurement(preferred)
    // A previously received advertisement must never override a newer GATT F5 notification.
    val measurement = if (newestReceived != null &&
        newestReceived.receivedAtMillis >= (retained?.receivedAtMillis ?: 0L)) newestReceived else retained
    val voltage = measurement?.voltage
    val soc = measurement?.soc
    val status = measurement?.status
    val updatedAt = measurement?.receivedAtMillis
    val batteryType = state.latestBatteryType(preferred) ?: vm.preferredBatteryType
    val voltagePoints by vm.voltageTrends.collectAsState()

    val curves by vm.crankHistory.collectAsState()
    val curve = remember(preferred, curves) { latestSavedCurve(preferred, curves) }
    val observed by vm.startObservation.collectAsState()
    val packet = state.broadcastSavedStart(preferred)
    val register = observed?.takeIf { it.address.equals(preferred, true) &&
        it.start.receivedAtMillis >= (state.advertisementReceivedAtMillis ?: 0L) }
    val broadcast = register?.start ?: packet
    val broadcastText = broadcast?.let {
        val value = "%.2f V".format(Locale.US, it.voltage)
        "${tr("Startwert (Broadcast)", "Start value (broadcast)")} · $value · ${formatDate(it.receivedAtMillis)}"
    } ?: tr("Noch kein Startwert im Broadcast", "No start value in broadcast yet")

    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val details: @Composable () -> Unit = {
        Text("${tr("Letzte Messung", "Last measurement")}: ${updatedAt?.let(::formatDate) ?: "–"}", modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center, color = Color.LightGray, fontSize = 12.sp)
        Text(
            overviewStatusName(status, german),
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            textAlign = TextAlign.Center,
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold,
            color = status?.let(::statusColor) ?: Color.LightGray,
        )
        if (curve != null) {
            val value = "%.2f V".format(Locale.US, curve.crankVoltage)
            val date = DateFormat.getDateInstance(DateFormat.SHORT).format(Date(curve.fetchedAtMillis))
            Text("${tr("Kurve abgerufen", "Curve retrieved")} $date · $value · ${crankRatingName(curve.status, german)}",
                fontSize = 13.sp)
        }
        Text(broadcastText, fontSize = 12.sp, color = Color.LightGray)
        if (broadcast != null) {
            val changed = register?.changedAt
            val changeText = if (changed == null) tr("Noch keine Änderung des Startwerts beobachtet", "No voltage change observed yet")
                else tr("Startwert geändert", "Start value changed") + " · " + formatDate(changed)
            Text(changeText, fontSize = 12.sp, color = Color.LightGray)
        }
        if (curve == null && broadcast != null) {
            Text(crankRatingName(broadcast.rating, german), fontSize = 13.sp)
        }
    }
    val typeName = batteryType?.let { batteryTypeName(it, german) } ?: tr("Blei-Säure", "Lead-acid")
    val body = Modifier.fillMaxSize().padding(pad).background(AppBlack).padding(horizontal = 12.dp, vertical = 6.dp)
    if (landscape) {
        Row(body, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                BatteryGauge(voltage, soc, typeName, minOf(maxHeight * 1.1f, maxWidth - 100.dp))
                ParkingButton(preferred, german, Modifier.align(Alignment.TopEnd))
            }
            BoxWithConstraints(Modifier.weight(1.2f).fillMaxHeight()) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    details()
                    Box(Modifier.fillMaxWidth().height((this@BoxWithConstraints.maxHeight - 104.dp).coerceAtLeast(116.dp))) {
                        VoltageTrendChart(voltagePoints.toList(), updatedAt, german)
                    }
                }
            }
        }
    } else {
        Column(body, verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Box(Modifier.fillMaxWidth()) {
                BatteryGauge(voltage, soc, typeName)
                ParkingButton(preferred, german, Modifier.align(Alignment.TopEnd))
            }
            details()
            Box(Modifier.fillMaxWidth().weight(1f)) {
                VoltageTrendChart(voltagePoints.toList(), updatedAt, german)
            }
        }
    }
}

@Composable
private fun BatteryGauge(voltage: Float?, soc: Int?, batteryType: String, limit: androidx.compose.ui.unit.Dp = 270.dp) {
    val fraction = soc?.coerceIn(0, 100)?.div(100f)
    val yellow = Color(0xFFFFCA28)
    val socColor = when {
        fraction == null -> Color.LightGray
        fraction <= 0.5f -> lerp(Bad, yellow, fraction * 2f)
        else -> lerp(yellow, Good, (fraction - 0.5f) * 2f)
    }
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val diameter = minOf(limit, 270.dp, maxWidth - 48.dp).coerceAtLeast(1.dp)
        val scale = (diameter.value / 270f).coerceIn(0.6f, 1f)
        // The 270-degree arc ends above the bottom of its bounding circle.
        val arcHeight = diameter * 0.8535534f + 18.dp * 0.1464466f
        Canvas(Modifier.width(diameter).height(arcHeight)) {
            val stroke = 18.dp.toPx()
            val inset = stroke / 2f
            val arcSize = Size(size.width - stroke, size.width - stroke)
            val topLeft = Offset(inset, inset)
            drawArc(Panel2, 135f, 270f, false, topLeft, arcSize, style = Stroke(width = stroke, cap = StrokeCap.Round))
            if (fraction != null && fraction > 0f) {
                val pivot = Offset(size.width / 2f, size.width / 2f)
                // The visible 270° span occupies three quarters of the sweep gradient.
                val gradient = Brush.sweepGradient(
                    0f to Bad, 0.375f to yellow, 0.75f to Good, 0.875f to Good, 0.98f to Bad, 1f to Bad,
                    center = pivot,
                )
                rotate(135f, pivot) {
                    drawArc(gradient, 0f, 270f * fraction, false, topLeft, arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round))
                }
            }
        }
        Box(Modifier.height(arcHeight).padding(top = diameter - arcHeight), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(voltage?.let { "%.2f V".format(Locale.US, it) } ?: "--.-- V", fontSize = (33 * scale).sp, fontWeight = FontWeight.Bold)
                Text(soc?.let { "$it % · SOC" } ?: "-- % · SOC", fontSize = (24 * scale).sp,
                    color = socColor, fontWeight = FontWeight.Bold)
                Text(batteryType, fontSize = (13 * scale).sp, color = Color.LightGray)
            }
        }
    }
}

@Composable
private fun VoltageTrendChart(points: List<VoltagePoint>, newestTime: Long?, german: Boolean) {
    Card(colors = CardDefaults.cardColors(containerColor = Color.Black), modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(10.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                val left = 42.dp.toPx()
                val top = 12.dp.toPx()
                val right = size.width - 8.dp.toPx()
                val bottom = size.height - 24.dp.toPx()
                if (right <= left || bottom <= top) return@Canvas
                val gridColor = Color(0xFF414141)
                val end = newestTime ?: System.currentTimeMillis()
                val start = end - LIVE_CHART_WINDOW_MILLIS
                fun xFor(timeMillis: Long): Float =
                    left + (right - left) * liveChartTimeFraction(timeMillis, start, end)
                val visible = points
                    .filter { it.timeMillis in start..end && it.voltage.isFinite() }
                    .sortedBy { it.timeMillis }
                val scale = voltageChartScale(visible)
                val minV = scale.minVoltage
                val maxV = scale.maxVoltage
                val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.LTGRAY
                    textSize = 10.sp.toPx()
                }

                scale.ticks.forEach { level ->
                    val y = bottom - ((level - minV) / (maxV - minV)) * (bottom - top)
                    drawLine(gridColor, Offset(left, y), Offset(right, y), 1.dp.toPx())
                    val label = if (level % 1f == 0f) "${level.toInt()}V" else "%.1fV".format(Locale.US, level)
                    drawContext.canvas.nativeCanvas.drawText(label, 2.dp.toPx(), y + 3.dp.toPx(), paint)
                }
                val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
                liveChartTimeTicks(start, end).forEach { tick ->
                    val x = xFor(tick.timeMillis)
                    drawLine(gridColor, Offset(x, top), Offset(x, bottom), 1.dp.toPx())
                    if (tick.showLabel) {
                        val label = timeFormat.format(Date(tick.timeMillis))
                        val labelLeft = x - paint.measureText(label) / 2f
                        // A label travels with its grid line; do not pin it to
                        // the edge when it would no longer fit in the canvas.
                        if (labelLeft >= 0f && labelLeft + paint.measureText(label) <= size.width) {
                            drawContext.canvas.nativeCanvas.drawText(label, labelLeft, size.height - 3.dp.toPx(), paint)
                        }
                    }
                }
                // Keep all four plot boundaries fixed while minute ticks scroll.
                drawRect(
                    color = gridColor,
                    topLeft = Offset(left, top),
                    size = Size(right - left, bottom - top),
                    style = Stroke(width = 1.dp.toPx()),
                )
                if (visible.isEmpty()) return@Canvas

                fun yFor(voltage: Float): Float =
                    bottom - ((voltage.coerceIn(minV, maxV) - minV) / (maxV - minV)) * (bottom - top)

                val path = Path()
                var previous: VoltagePoint? = null
                visible.forEach { point ->
                    val x = xFor(point.timeMillis)
                    val y = yFor(point.voltage)
                    if (liveChartBreaksBetween(previous, point)) path.moveTo(x, y) else path.lineTo(x, y)
                    previous = point
                }
                if (visible.size >= 2) {
                    drawPath(path, Good, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                } else {
                    val only = visible.single()
                    val x = xFor(only.timeMillis)
                    drawCircle(Good, 2.5.dp.toPx(), Offset(x, yFor(only.voltage)))
                }
            }
        }
    }
}

@Composable
private fun CrankHelpButton(german: Boolean, modifier: Modifier = Modifier) {
    fun tr(de: String, en: String) = if (german) de else en
    var open by rememberSaveable { mutableStateOf(false) }
    val title = tr("Starttest verstehen", "Understanding the cranking test")
    TestHelpButton(title, modifier) { open = true }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(tr("Ab 9,60 V liegt die vom BM2 gespeicherte Startspannung im Bereich „In Ordnung“. Springt der Motor trotzdem schlecht an, kommen auch der Anlasser, die Kabel oder die Masseverbindungen als Ursache infrage.",
                    "At 9.60 V or above, the cranking voltage recorded by the BM2 is in the OK range. If the engine still struggles to start, the starter, cables or ground connections may also be involved."))
                Text(tr("Unter 9,60 V liegt die Startspannung im Bereich „Schwacher Start“. Tritt das wiederholt auf, lass Batterie und Startsystem prüfen.",
                    "Below 9.60 V, the cranking voltage is in the weak-start range. If this happens repeatedly, have the battery and starting system checked."))
                Text(tr("„Minimum“ ist der tiefste Messpunkt im Diagramm. Er kann von der Startspannung oben abweichen. Die Sekundenangaben der Kurve sind Näherungswerte.",
                    "Minimum is the lowest point on the curve. It can differ from the cranking voltage shown above. The time marks on the curve are approximate."))
                Text(tr("Ziehe die Ansicht nach unten, um den letzten verfügbaren Startvorgang bei erreichbarem BM2 abzurufen. Eine bereits abgeholte Kurve wird möglicherweise nicht erneut geliefert.",
                    "Pull down to retrieve the latest available cranking curve when the BM2 is in range. A curve that has already been retrieved may not be delivered again."))
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text(tr("Schließen", "Close")) } },
    )
}

@Composable
private fun CrankScreen(state: BatteryMonitorState, vm: Bm2ViewModel, pad: PaddingValues, german: Boolean) {
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val all by vm.crankHistory.collectAsState()
    val readPhase by vm.crankReadPhase.collectAsState()
    val stored = all.filter { it.deviceAddress.equals(vm.preferredAddress, ignoreCase = true) }.take(5)
    val historyStart = remember(vm.preferredAddress, state.storedHistory) {
        latestHistoryStart(state.storedHistory, vm.preferredAddress)
    }
    val pager = rememberPagerState(pageCount = { stored.size.coerceAtLeast(1) })
    LaunchedEffect(vm.preferredAddress, stored.firstOrNull()?.fetchedAtMillis) {
        if (stored.isNotEmpty()) pager.scrollToPage(0)
    }
    DisposableEffect(vm, vm.preferredAddress) {
        vm.onCrankScreenOpened()
        onDispose { vm.onCrankScreenClosed() }
    }
    Bm2PullToRefresh(vm, state, HistorySyncScope.LATEST_START_ONLY, german,
        modifier = Modifier.fillMaxSize().padding(pad).background(AppBlack),
        nonScrollingContent = true) {
        Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (readPhase in listOf(CrankReadPhase.WAITING, CrankReadPhase.CONNECTING)) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            historyStart?.let { point ->
                val label = if (german) "Letzter Start laut History" else "Latest start in history"
                val value = "%.2f V".format(Locale.US, point.secondaryRaw / 100f)
                Text("$label · $value · ≈ ${formatDate(point.timeMillis)}", color = Accent, fontSize = 13.sp)
            }
            state.crankFailureDetail?.takeIf { state.deviceAddress.equals(vm.preferredAddress, true) }?.let { detail ->
                Text(if (german) detail else "Could not read the cranking curve.",
                    color = Warn, fontSize = 13.sp)
            }
            if (stored.isEmpty()) {
                CrankHelpButton(german, Modifier.align(Alignment.End))
                Text(if (german) "Noch keine Startkurven gespeichert." else "No cranking curves saved yet.", color = Color.LightGray)
            } else {
                HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth()) { index ->
                    val item = stored[index]
                    val summary: @Composable () -> Unit = {
                        val fetched = if (german) "Kurve abgerufen" else "Curve retrieved"
                        Text("$fetched · ${formatDate(item.fetchedAtMillis)}", color = Color.LightGray, fontSize = 13.sp)
                        Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
                            Box(Modifier.fillMaxWidth()) {
                                Column(Modifier.fillMaxWidth().padding(if (landscape) 6.dp else 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(if (german) "Startspannung" else "Cranking voltage", color = Color.LightGray)
                                    Text("%.2f V".format(Locale.US, item.crankVoltage), fontSize = if (landscape) 28.sp else 38.sp, fontWeight = FontWeight.Bold)
                                    Text(crankRatingName(item.status, german), color = if (item.status == 1) Good else Warn, fontWeight = FontWeight.Bold)
                                    CrankVoltageRange(item.crankVoltage, german)
                                }
                                CrankHelpButton(german, Modifier.align(Alignment.TopEnd).padding(6.dp))
                            }
                        }
                    }
                    val plot: @Composable (Modifier) -> Unit = { bounds ->
                        Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = bounds) {
                            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(if (german) "Spannungsverlauf" else "Voltage curve", fontWeight = FontWeight.SemiBold)
                                CrankingVoltageChart(item.curve, Modifier.weight(1f).fillMaxWidth())
                                Text("${if (german) "Minimum" else "Minimum"}: ${item.curveMinimum?.let { "%.2f V".format(Locale.US, it) } ?: "–"}", color = Color.LightGray, fontSize = 13.sp)
                            }
                        }
                    }
                    if (landscape) {
                        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { summary() }
                            plot(Modifier.weight(1.2f).fillMaxHeight())
                        }
                    } else {
                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            summary()
                            plot(Modifier.fillMaxWidth().weight(1f))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    repeat(stored.size) { index ->
                        Box(Modifier.padding(horizontal = 7.dp, vertical = 6.dp).size(if (pager.currentPage == index) 11.dp else 8.dp)
                            .background(if (index < stored.size && pager.currentPage == index) Accent else Panel2, androidx.compose.foundation.shape.CircleShape))
                    }
                }
            }
        }
    }
}

@Composable
private fun CrankVoltageRange(voltage: Float, german: Boolean) {
    // The only confirmed V8 electrical rating boundary for the saved E6 header
    // voltage is 9.60 V. The 0..12 V bar is a display scale, not another limit.
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(if (german) "Schwacher Start" else "Weak start", color = Warn, fontSize = 12.sp)
            Text(if (german) "In Ordnung" else "OK", color = Good, fontSize = 12.sp)
        }
        Canvas(Modifier.fillMaxWidth().height(53.dp)) {
            val left = 12.dp.toPx()
            val right = size.width - 12.dp.toPx()
            if (right <= left) return@Canvas
            val barWidth = right - left
            val barY = 19.dp.toPx()
            val split = left + barWidth * BM2_CRANK_OK_MIN_VOLTS / CRANK_RANGE_DISPLAY_MAX_VOLTS
            val markerX = left + barWidth * (voltage / CRANK_RANGE_DISPLAY_MAX_VOLTS).coerceIn(0f, 1f)

            drawLine(Warn, Offset(left, barY), Offset(split, barY),
                strokeWidth = 11.dp.toPx(), cap = StrokeCap.Round)
            drawLine(Good, Offset(split, barY), Offset(right, barY),
                strokeWidth = 11.dp.toPx(), cap = StrokeCap.Round)
            drawLine(Color.White.copy(alpha = 0.85f),
                Offset(split, barY - 11.dp.toPx()), Offset(split, barY + 12.dp.toPx()),
                strokeWidth = 1.5.dp.toPx())
            // Blue indicator shows the exact E6 result on the display scale.
            drawLine(Accent, Offset(markerX, 1.dp.toPx()), Offset(markerX, barY - 4.dp.toPx()),
                strokeWidth = 2.dp.toPx())
            drawCircle(Accent, radius = 5.dp.toPx(), center = Offset(markerX, barY))

            val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.LTGRAY
                textSize = 11.sp.toPx()
            }
            val labelY = size.height - 4.dp.toPx()
            val leftLabel = "0 V"
            val thresholdLabel = "9,60 V"
            val rightLabel = "12 V"
            drawContext.canvas.nativeCanvas.drawText(leftLabel, left, labelY, paint)
            drawContext.canvas.nativeCanvas.drawText(
                thresholdLabel, split - paint.measureText(thresholdLabel) / 2f, labelY, paint,
            )
            drawContext.canvas.nativeCanvas.drawText(
                rightLabel, right - paint.measureText(rightLabel), labelY, paint,
            )
        }
    }
}

@Composable
private fun CrankingVoltageChart(values: List<Float>, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val left = 36.dp.toPx()
        val right = size.width - 12.dp.toPx()
        val top = 14.dp.toPx()
        val bottom = size.height - 24.dp.toPx()
        if (right <= left || bottom <= top) return@Canvas
        val minV = 6f
        val maxV = 15f
        val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.LTGRAY
            textSize = 11.sp.toPx()
        }
        listOf(6f, 9f, 12f, 15f).forEach { level ->
            val y = bottom - (level - minV) / (maxV - minV) * (bottom - top)
            drawLine(if (level == 9f || level == 12f) Accent.copy(alpha = 0.5f) else Color.DarkGray,
                Offset(left, y), Offset(right, y), 1.dp.toPx())
            drawContext.canvas.nativeCanvas.drawText("${level.toInt()}V", 2.dp.toPx(), y + 4.dp.toPx(), paint)
        }

        // OEM reverse engineering indicates ~10 ms between E6 curve samples.
        // Times are approximate; don't invent a fixed six-second duration.
        val duration = crankCurveDurationSeconds(values.size).coerceAtLeast(0.001f)
        crankTimeTicksSeconds(values.size).forEach { seconds ->
            val x = left + (right - left) * (seconds / duration).coerceIn(0f, 1f)
            drawLine(Color.DarkGray.copy(alpha = 0.6f),
                Offset(x, top), Offset(x, bottom), 1.dp.toPx())
            drawLine(Color.LightGray, Offset(x, bottom), Offset(x, bottom + 7.dp.toPx()),
                1.dp.toPx())
            val label = if (seconds % 1f == 0f) "${seconds.toInt()} s"
                else "%.1f s".format(Locale.US, seconds)
            drawContext.canvas.nativeCanvas.drawText(
                label, x - paint.measureText(label) / 2f, bottom + 21.dp.toPx(), paint,
            )
        }
        drawLine(Color.Gray, Offset(left, bottom), Offset(right, bottom), 1.dp.toPx())

        val path = Path()
        values.forEachIndexed { i, value ->
            val x = left + (right - left) * i / max(1, values.lastIndex).toFloat()
            val y = bottom - (value.coerceIn(minV, maxV) - minV) / (maxV - minV) * (bottom - top)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, Good, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
    }
}

private fun crankRatingName(status: Int, german: Boolean): String = when (status) {
    1 -> if (german) "Start in Ordnung" else "Start OK"
    2 -> if (german) "Schwacher Start" else "Weak start"
    0 -> if (german) "Keine Bewertung" else "No rating"
    else -> if (german) "Startbewertung $status" else "Start rating $status"
}

@Composable
private fun ChargeScreen(state: BatteryMonitorState, vm: Bm2ViewModel, pad: PaddingValues, german: Boolean) {
    fun tr(de: String, en: String) = if (german) de else en
    LazyColumn(Modifier.fillMaxSize().padding(pad).background(AppBlack), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (!state.connected) item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(tr("Ladetest benötigt GATT", "Charge test requires GATT"), fontWeight = FontWeight.Bold)
                    Button(onClick = vm::connectPreferred, modifier = Modifier.fillMaxWidth()) { Text(tr("Verbinden", "Connect")) }
                }
            }
        } else item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(tr("Ladesystem-Test", "Charging system test"), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    when (state.chargePhase) {
                        0 -> if (state.chargeTest == null) Button(onClick = vm::startChargeTest, modifier = Modifier.fillMaxWidth()) { Text(tr("1 · Leerlauf messen", "1 · Measure idle")) }
                        1 -> { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("E1: ${state.chargeStatusText}") }
                        2 -> { Text(state.chargeStatusText, color = Good); Button(onClick = vm::continueChargeTest, modifier = Modifier.fillMaxWidth()) { Text(tr("2 · Hohe Drehzahl messen", "2 · Measure high RPM")) } }
                        3 -> { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("E2: ${state.chargeStatusText}") }
                    }
                    Text(tr("Status 4 und Activity-Flag sind kein sicherer Motorlaufnachweis.", "Status 4 and activity flag do not prove engine running."), color = Warn, fontSize = 12.sp)
                }
            }
        }
        state.chargeTest?.let { r -> item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel2)) {
                Column(Modifier.padding(16.dp)) {
                    Text("${tr("BM2-Ergebnisstatus", "BM2 result status")} ${r.status}", fontWeight = FontWeight.Bold)
                    Text("${tr("Leerlauf", "Idle")}: %.2f V".format(Locale.US, r.idleVoltage), fontSize = 24.sp)
                    Text("${tr("Hohe Drehzahl", "High RPM")}: %.2f V".format(Locale.US, r.highVoltage), fontSize = 24.sp)
                }
            }
        } }
    }
}

@Composable
private fun TripsScreen(vm: Bm2ViewModel, pad: PaddingValues, german: Boolean) {
    TripLogScreen(vm, pad, german)
}

@Composable
private fun HistoryScreen(state: BatteryMonitorState, vm: Bm2ViewModel, pad: PaddingValues, german: Boolean) {
    fun tr(de: String, en: String) = if (german) de else en
    var type by remember { mutableStateOf(HistoryType.ALL) }
    val filtered = when (type) {
        HistoryType.ALL -> state.history
        HistoryType.EVENTS -> state.history.filter { it.eventType in 2..3 }
        HistoryType.STARTS -> state.history.filter { it.eventType == 2 }
        HistoryType.STOPS -> state.history.filter { it.eventType == 3 }
    }
    LazyColumn(Modifier.fillMaxSize().padding(pad).background(AppBlack), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    HistoryType.ALL to tr("Alle", "All"),
                    HistoryType.EVENTS to tr("Ereignisse", "Events"),
                    HistoryType.STARTS to tr("Starts", "Starts"),
                    HistoryType.STOPS to tr("Stopps", "Stops"),
                ).forEach { (t, label) -> FilterChip(selected = type == t, onClick = { type = t }, label = { Text(label) }) }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.readHistory(null) }, enabled = state.connected && !state.historyLoading, modifier = Modifier.weight(1f)) { Text(tr("Synchronisieren", "Sync")) }
                if (!state.connected) OutlinedButton(onClick = vm::connectPreferred, modifier = Modifier.weight(1f)) { Text(tr("Verbinden", "Connect")) }
            }
        }
        if (state.historyLoading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (filtered.size >= 2) item { HistoryChart(filtered, tr("Spannungshistory", "Voltage history")) }
        items(filtered.take(150)) { s ->
            Card(colors = CardDefaults.cardColors(containerColor = Panel2)) {
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column { Text(Bm2Protocol.eventName(s.eventType)); Text("~${s.slotIndex * 2} min", color = Color.Gray, fontSize = 12.sp) }
                    Text("%.2f V".format(Locale.US, s.voltage), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun HistoryChart(samples: List<HistorySample>, title: String) {
    LineChart(samples.asReversed().map { it.voltage }, 9f, 16f, title)
}

@Composable
private fun MiniLineChart(values: List<Float>, minV: Float, maxV: Float) {
    Canvas(Modifier.fillMaxWidth().height(110.dp).padding(top = 8.dp)) {
        if (values.size < 2) return@Canvas
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = size.width * i / max(1, values.lastIndex).toFloat()
            val y = size.height - ((v.coerceIn(minV, maxV) - minV) / (maxV - minV)) * size.height
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, Good, style = Stroke(2.dp.toPx()))
    }
}

@Composable
private fun LineChart(values: List<Float>, minV: Float, maxV: Float, title: String) {
    Card(colors = CardDefaults.cardColors(containerColor = Color.Black), modifier = Modifier.fillMaxWidth().height(230.dp)) {
        Column(Modifier.fillMaxSize().padding(10.dp)) {
            Text(title, color = Color.LightGray)
            Canvas(Modifier.fillMaxSize()) {
                if (values.size < 2) return@Canvas
                val left = 35.dp.toPx(); val top = 10.dp.toPx(); val right = size.width - 8.dp.toPx(); val bottom = size.height - 22.dp.toPx()
                val path = Path()
                values.forEachIndexed { i, v ->
                    val x = left + (right - left) * i / max(1, values.lastIndex).toFloat()
                    val y = bottom - ((v.coerceIn(minV, maxV) - minV) / (maxV - minV)) * (bottom - top)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, Good, style = Stroke(2.dp.toPx()))
            }
        }
    }
}

private fun statusColor(status: Int) = when (status) { 1, 4 -> Good; 2 -> Warn; 3 -> Bad; else -> Color.LightGray }
private fun batteryTypeName(type: Int, german: Boolean) = when (type) {
    1 -> if (german) "Blei-Säure" else "Lead-acid"
    2 -> "AGM"
    3 -> if (german) "Benutzerdefiniert" else "Custom"
    else -> if (german) "Unbekannt" else "Unknown"
}
private fun formatDate(time: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(time))
private fun formatBytes(bytes: Long): String = if (bytes < 1024 * 1024) "%.1f kB".format(Locale.US, bytes / 1024.0) else "%.1f MB".format(Locale.US, bytes / 1024.0 / 1024.0)

@Composable
private fun LicenseScreen(pad: PaddingValues, german: Boolean) {
    val uri = LocalUriHandler.current
    val repository = "https://github.com/joker-mik/Open-BM2"
    var expanded by rememberSaveable { mutableStateOf(false) }
    val resources = LocalContext.current.resources
    Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Battery Monitor · ${BuildConfig.VERSION_NAME}", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (german) "Projektlizenz" else "Project license", fontWeight = FontWeight.Bold)
                Text("GPL-3.0-or-later", fontWeight = FontWeight.Bold)
                Text(if (german) "Für Open-BM2 gilt die GNU General Public License, Version 3 oder wahlweise jede spätere Version."
                    else "Open-BM2 is licensed under the GNU General Public License, version 3 or (at your option) any later version.")
                OutlinedButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) {
                        if (german) "Lizenztext ausblenden" else "Hide license text"
                    } else if (german) "Vollständigen Lizenztext anzeigen" else "Show full license text")
                }
                if (expanded) {
                    val license = remember(resources) {
                        resources.openRawResource(R.raw.gpl_v3).bufferedReader().use { it.readText() }
                    }
                    for (paragraph in remember(license) { license.trim().split("\n\n") }) Text(paragraph)
                }
                OutlinedButton(onClick = { uri.openUri(repository) }) {
                    Text(if (german) "Quellcode auf GitHub öffnen" else "Open source code on GitHub")
                }
            }
        }
    }
}
