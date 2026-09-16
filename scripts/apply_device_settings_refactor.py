from pathlib import Path


def replace(path: str, old: str, new: str, count: int = 1) -> None:
    p = Path(path)
    text = p.read_text(encoding="utf-8")
    found = text.count(old)
    if found < count:
        raise SystemExit(f"{path}: expected at least {count} occurrences, found {found}: {old[:120]!r}")
    p.write_text(text.replace(old, new, count), encoding="utf-8")


# MainActivity: full-screen navigation with explicit back behavior.
path = "app/src/main/java/de/batterymonitor/app/MainActivity.kt"
replace(path,
    "import androidx.activity.ComponentActivity\nimport androidx.activity.compose.rememberLauncherForActivityResult",
    "import androidx.activity.ComponentActivity\nimport androidx.activity.compose.BackHandler\nimport androidx.activity.compose.rememberLauncherForActivityResult")
replace(path,
    "private enum class DrawerPage { NONE, SETTINGS, LANGUAGE, EXPORT }",
    "private enum class DrawerPage { NONE, SETTINGS, DEVICES, DEVICE_INFO, BATTERY, LANGUAGE, EXPORT }")
replace(path,
'''    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.all { it }) {
            if (vm.preferredAddress != null) vm.scanPreferredBroadcast() else vm.scan()
        }
    }

    fun scanWithPermission() {
        val p = if (Build.VERSION.SDK_INT >= 31) {
''',
'''    val context = LocalContext.current
    var pendingFullScan by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.all { it }) {
            if (pendingFullScan) vm.scan() else if (vm.preferredAddress != null) vm.scanPreferredBroadcast() else vm.scan()
        }
    }

    fun scanWithPermission(fullScan: Boolean = false) {
        pendingFullScan = fullScan
        val p = if (Build.VERSION.SDK_INT >= 31) {
''')
replace(path,
'''    LaunchedEffect(Unit) {
        if (vm.preferredAddress != null && !state.connected && !state.connecting) vm.scanPreferredBroadcast()
    }

    ModalNavigationDrawer(''',
'''    LaunchedEffect(Unit) {
        if (vm.preferredAddress != null && !state.connected && !state.connecting) vm.scanPreferredBroadcast()
    }

    BackHandler(enabled = drawerPage != DrawerPage.NONE) {
        drawerPage = DrawerPage.NONE
        page = 0
    }

    ModalNavigationDrawer(''')
replace(path,
'''                                when (drawerPage) {
                                    DrawerPage.SETTINGS -> tr("Einstellungen", "Settings")
                                    DrawerPage.LANGUAGE -> tr("Sprache", "Language")
                                    DrawerPage.EXPORT -> tr("Datenexport", "Data export")
                                    else -> vm.preferredDisplayName
                                },''',
'''                                when (drawerPage) {
                                    DrawerPage.SETTINGS -> tr("Einstellungen", "Settings")
                                    DrawerPage.DEVICES -> tr("Bluetooth-Gerät", "Bluetooth device")
                                    DrawerPage.DEVICE_INFO -> tr("Geräteinformationen", "Device information")
                                    DrawerPage.BATTERY -> tr("Batterieparameter", "Battery parameters")
                                    DrawerPage.LANGUAGE -> tr("Sprache", "Language")
                                    DrawerPage.EXPORT -> tr("Datenexport", "Data export")
                                    DrawerPage.NONE -> vm.preferredDisplayName
                                },''')
replace(path,
'''                    navigationIcon = {
                        Text("☰", fontSize = 27.sp, modifier = Modifier.padding(16.dp).clickable { scope.launch { drawer.open() } })
                    },''',
'''                    navigationIcon = {
                        if (drawerPage == DrawerPage.NONE) {
                            Text("☰", fontSize = 27.sp, modifier = Modifier.padding(16.dp).clickable { scope.launch { drawer.open() } })
                        } else {
                            Text("←", fontSize = 27.sp, modifier = Modifier.padding(16.dp).clickable { drawerPage = DrawerPage.NONE; page = 0 })
                        }
                    },''')
replace(path,
'''            when (drawerPage) {
                DrawerPage.SETTINGS -> SettingsScreen(state, vm, pad, ::scanWithPermission, german)
                DrawerPage.LANGUAGE -> LanguageScreen(vm, pad, languageMode, german)
                DrawerPage.EXPORT -> ExportScreen(vm, pad, german)
                DrawerPage.NONE -> when (page) {''',
'''            when (drawerPage) {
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
                DrawerPage.BATTERY -> BatteryParametersScreen(state, vm, pad, german)
                DrawerPage.LANGUAGE -> LanguageScreen(vm, pad, languageMode, german)
                DrawerPage.EXPORT -> ExportScreen(vm, pad, german)
                DrawerPage.NONE -> when (page) {''')

# ViewModel: local connection history and transport handover.
path = "app/src/main/java/de/batterymonitor/app/Bm2ViewModel.kt"
replace(path,
'''    private val client = BatteryMonitorBleClient(application)
    private val prefs = application.getSharedPreferences(PREFS_NAME, Application.MODE_PRIVATE)
    private val crankPrefs = application.getSharedPreferences(CRANK_PREFS, Application.MODE_PRIVATE)

    val state = client.state

    private val _crankHistory = MutableStateFlow(loadCrankHistory())''',
'''    private val client = BatteryMonitorBleClient(application)
    private val prefs = application.getSharedPreferences(PREFS_NAME, Application.MODE_PRIVATE)
    private val crankPrefs = application.getSharedPreferences(CRANK_PREFS, Application.MODE_PRIVATE)
    private val knownStore = KnownDeviceStore(prefs)

    val state = client.state

    private val _knownDevices = MutableStateFlow(knownStore.load())
    val knownDevices = _knownDevices.asStateFlow()

    private val _crankHistory = MutableStateFlow(loadCrankHistory())''')
replace(path,
'''    init {
        BackgroundBleMonitor.startForPreferredDevice(application)
        viewModelScope.launch {
            var lastCrankRaw: String? = null
            var lastLiveAt: Long? = null
            client.state.collect { s ->
                val crank = s.crankTest
                if (crank != null && crank.rawHex.isNotBlank() && crank.rawHex != lastCrankRaw) {
                    saveCrank(crank)
                    lastCrankRaw = crank.rawHex
                }
                if (s.live != null && s.liveReceivedAtMillis != null && s.liveReceivedAtMillis != lastLiveAt) {
                    BackgroundAlertEvaluator.evaluateLive(
                        context = application,
                        voltage = s.live.voltage,
                        status = s.live.status,
                        activityFlag = s.live.activityFlag,
                        now = s.liveReceivedAtMillis,
                    )
                    lastLiveAt = s.liveReceivedAtMillis
                }
            }
        }
    }''',
'''    init {
        BackgroundBleMonitor.startForPreferredDevice(application)
        viewModelScope.launch {
            var lastCrankRaw: String? = null
            var lastLiveAt: Long? = null
            var transportActive = false
            var recordedConnectedAddress: String? = null
            client.state.collect { s ->
                val activeNow = s.connected || s.connecting
                if (activeNow && !transportActive) BackgroundBleMonitor.stop(application)
                if (!activeNow && transportActive) BackgroundBleMonitor.startForPreferredDevice(application)
                transportActive = activeNow

                val address = s.deviceAddress
                if (s.connected && address != null && !address.equals(recordedConnectedAddress, ignoreCase = true)) {
                    val existing = knownStore.load().firstOrNull { it.address.equals(address, ignoreCase = true) }
                    val display = if (preferredAddress.equals(address, ignoreCase = true)) {
                        prefs.getString(KEY_DEVICE_DISPLAY_NAME, null)
                    } else existing?.displayName
                    _knownDevices.value = knownStore.upsertConnected(
                        address = address,
                        bluetoothName = s.deviceName ?: existing?.bluetoothName ?: "BM2",
                        displayName = display,
                        now = System.currentTimeMillis(),
                    )
                    recordedConnectedAddress = address
                } else if (!s.connected) {
                    recordedConnectedAddress = null
                }

                val crank = s.crankTest
                if (crank != null && crank.rawHex.isNotBlank() && crank.rawHex != lastCrankRaw) {
                    saveCrank(crank)
                    lastCrankRaw = crank.rawHex
                }
                if (s.live != null && s.liveReceivedAtMillis != null && s.liveReceivedAtMillis != lastLiveAt) {
                    BackgroundAlertEvaluator.evaluateLive(
                        context = application,
                        voltage = s.live.voltage,
                        status = s.live.status,
                        activityFlag = s.live.activityFlag,
                        now = s.liveReceivedAtMillis,
                    )
                    lastLiveAt = s.liveReceivedAtMillis
                }
            }
        }
    }''')
replace(path,
'''    fun scan() = client.startScan()
    fun scanPreferredBroadcast() = client.startScan(preferredAddress)
    fun stopScan() = client.stopScan()

    fun connect(device: ScanDevice, rememberDevice: Boolean = true) {
        if (rememberDevice) savePreferredDevice(device)
        client.connect(device)
    }

    fun connectPreferred() {
        val address = preferredAddress ?: return
        client.connectAddress(address, preferredBluetoothName ?: preferredDisplayName)
    }''',
'''    fun scan() {
        BackgroundBleMonitor.stop(getApplication())
        if (state.value.connected || state.value.connecting) client.disconnect()
        client.startScan()
    }

    fun scanPreferredBroadcast() = client.startScan(preferredAddress)

    fun stopScan() {
        client.stopScan()
        if (!state.value.connected && !state.value.connecting) BackgroundBleMonitor.startForPreferredDevice(getApplication())
    }

    fun connect(device: ScanDevice, rememberDevice: Boolean = true) {
        BackgroundBleMonitor.stop(getApplication())
        if (rememberDevice) savePreferredDevice(device)
        client.connect(device)
    }

    fun connectPreferred() {
        val address = preferredAddress ?: return
        BackgroundBleMonitor.stop(getApplication())
        client.connectAddress(address, preferredBluetoothName ?: preferredDisplayName)
    }

    fun connectKnownDevice(device: KnownDevice) {
        BackgroundBleMonitor.stop(getApplication())
        val editor = prefs.edit()
            .putString(KEY_DEVICE_ADDRESS, device.address)
            .putString(KEY_DEVICE_BT_NAME, device.bluetoothName)
        if (device.displayName.isNullOrBlank()) editor.remove(KEY_DEVICE_DISPLAY_NAME)
        else editor.putString(KEY_DEVICE_DISPLAY_NAME, device.displayName)
        editor.apply()
        client.connectAddress(device.address, device.bluetoothName.ifBlank { device.title })
    }''')
replace(path,
'''    fun readHistory(maxPoints: Int? = null) = client.readHistory(maxPoints)
    fun readFirmware() = client.readFirmware()
    fun readCrankTest() = client.readCrankTest()''',
'''    fun readHistory(maxPoints: Int? = null) = client.readHistory(maxPoints)
    fun readFirmware() = client.readFirmware()
    fun readBatteryConfig() = client.readBatteryConfig()
    fun setBatteryType(type: Int, customType: Int = 1) = client.setBatteryType(type, customType)
    fun saveSocCurve(values: List<Float>) = client.saveSocCurve(values)
    fun readCrankTest() = client.readCrankTest()''')
replace(path,
'''    fun renamePreferredDevice(name: String) {
        val clean = name.trim().take(40)
        if (clean.isEmpty()) return
        prefs.edit().putString(KEY_DEVICE_DISPLAY_NAME, clean).apply()
    }''',
'''    fun renamePreferredDevice(name: String) {
        val clean = name.trim().take(40)
        if (clean.isEmpty()) return
        prefs.edit().putString(KEY_DEVICE_DISPLAY_NAME, clean).apply()
        preferredAddress?.let { _knownDevices.value = knownStore.updateDisplayName(it, clean) }
    }''')
replace(path,
'''    fun forgetPreferredDevice() {
        BackgroundBleMonitor.stop(getApplication())
        prefs.edit()
            .remove(KEY_DEVICE_ADDRESS)
            .remove(KEY_DEVICE_BT_NAME)
            .remove(KEY_DEVICE_DISPLAY_NAME)
            .apply()
        client.disconnect()
    }''',
'''    fun forgetPreferredDevice() {
        BackgroundBleMonitor.stop(getApplication())
        val oldAddress = preferredAddress
        prefs.edit()
            .remove(KEY_DEVICE_ADDRESS)
            .remove(KEY_DEVICE_BT_NAME)
            .remove(KEY_DEVICE_DISPLAY_NAME)
            .apply()
        if (oldAddress != null) _knownDevices.value = knownStore.remove(oldAddress)
        client.disconnect()
    }

    fun removeKnownDevice(address: String) {
        if (preferredAddress.equals(address, ignoreCase = true)) forgetPreferredDevice()
        else _knownDevices.value = knownStore.remove(address)
    }''')
replace(path,
'''    private fun savePreferredDevice(device: ScanDevice) {
        prefs.edit()
            .putString(KEY_DEVICE_ADDRESS, device.address)
            .putString(KEY_DEVICE_BT_NAME, device.name)
            .apply()
        BackgroundBleMonitor.start(getApplication(), device.address)
    }''',
'''    private fun savePreferredDevice(device: ScanDevice) {
        val oldAddress = preferredAddress
        val editor = prefs.edit()
            .putString(KEY_DEVICE_ADDRESS, device.address)
            .putString(KEY_DEVICE_BT_NAME, device.name)
        if (oldAddress == null || !oldAddress.equals(device.address, ignoreCase = true)) editor.remove(KEY_DEVICE_DISPLAY_NAME)
        editor.apply()
    }''')

# Protocol builders for already-confirmed E8/E9 write formats.
path = "app/src/main/java/de/batterymonitor/app/protocol/Bm2Protocol.kt"
replace(path, "import kotlin.math.max\n", "import kotlin.math.max\nimport kotlin.math.roundToInt\n")
replace(path,
'''    fun batteryTypeLabel(info: BatteryTypeInfo?): String = when (info?.typeNormalized) {
        1 -> "Gewöhnliche 12-V-Blei-Säure-Batterie"
        2 -> "AGM-Batterie"
        3 -> when (info.customTypeNormalized) {
            1 -> "Benutzerdefiniert · intelligenter Batteriealgorithmus"
            2 -> "Benutzerdefiniert · Spannung entspricht Leistung"
            else -> "Benutzerdefinierter Akku"
        }
        else -> "Batterietyp unbekannt"
    }

    fun socCurvePartNumber''',
'''    fun batteryTypeLabel(info: BatteryTypeInfo?): String = when (info?.typeNormalized) {
        1 -> "Gewöhnliche 12-V-Blei-Säure-Batterie"
        2 -> "AGM-Batterie"
        3 -> when (info.customTypeNormalized) {
            1 -> "Benutzerdefiniert · intelligenter Batteriealgorithmus"
            2 -> "Benutzerdefiniert · Spannung entspricht Leistung"
            else -> "Benutzerdefinierter Akku"
        }
        else -> "Batterietyp unbekannt"
    }

    fun batteryTypeWrite(type: Int, customType: Int = 1): ByteArray {
        require(type in 1..3)
        require(customType in 1..2)
        val custom = if (type == 3) customType else 1
        return byteArrayOf(0xE8.toByte(), 0x02, type.toByte(), custom.toByte())
    }

    fun socCurveWritePoint(socPercent: Int, voltage: Float): ByteArray {
        require(socPercent in 0..100 && socPercent % 10 == 0)
        require(voltage in 8.0f..16.0f)
        val index = socPercent / 10
        val raw = (voltage * 100f).roundToInt().coerceIn(0, 0xffff)
        return byteArrayOf(
            0xE9.toByte(), 0x02, index.toByte(),
            ((raw shr 8) and 0xff).toByte(),
            (raw and 0xff).toByte(),
        )
    }

    fun socCurvePartNumber''')

# Active BLE client: battery config, readback, and explicit GATT/advertising separation.
path = "app/src/main/java/de/batterymonitor/app/ble/BatteryMonitorBleClient.kt"
replace(path, "import de.batterymonitor.app.protocol.Bm2Protocol\n", "import de.batterymonitor.app.protocol.BatteryTypeInfo\nimport de.batterymonitor.app.protocol.Bm2Protocol\n")
replace(path, "import de.batterymonitor.app.protocol.ReAdvertising\n", "import de.batterymonitor.app.protocol.ReAdvertising\nimport de.batterymonitor.app.protocol.SocCurveInfo\n")
replace(path,
'''    val firmware: FirmwareInfo? = null,
    val historyCount: Int? = null,''',
'''    val firmware: FirmwareInfo? = null,
    val batteryType: BatteryTypeInfo? = null,
    val socCurve: SocCurveInfo? = null,
    val batteryConfigLoading: Boolean = false,
    val batteryConfigStatus: String = "Noch nicht gelesen",
    val historyCount: Int? = null,''')
replace(path,
'''    private var crankMode = false
    private var crankGeneration = 0
    private val crankBuffer = ByteArrayOutputStream()

    init { loadCachedHistory() }''',
'''    private var crankMode = false
    private var crankGeneration = 0
    private val crankBuffer = ByteArrayOutputStream()
    private var socCurvePart1: ByteArray? = null
    private var socCurvePart2: ByteArray? = null

    init { loadCachedHistory() }''')
replace(path,
'''        val withoutSame = old.devices.filterNot { it.address.equals(device.address, ignoreCase = true) }
        val merged = (if (isBm2) listOf(candidate) + withoutSame else withoutSame + candidate)
            .take(MAX_SCAN_DEVICES)''',
'''        val withoutSame = old.devices.filterNot { it.address.equals(device.address, ignoreCase = true) }
        val merged = if (isBm2) (listOf(candidate) + withoutSame).take(MAX_SCAN_DEVICES) else old.devices''')
replace(path,
'''    fun startScan(preferredAddress: String? = null) {
        if (!hasBlePermissions()) {''',
'''    fun startScan(preferredAddress: String? = null) {
        if (_state.value.connected || _state.value.connecting) {
            _state.value = _state.value.copy(statusText = "GATT aktiv · BM2 sendet währenddessen keinen Broadcast")
            return
        }
        if (!hasBlePermissions()) {''')
replace(path,
'''    fun readFirmware() {
        if (canStartOperation()) send(Bm2Protocol.cmdVersion)
    }

    fun readHistory''',
'''    fun readFirmware() {
        if (canStartOperation()) send(Bm2Protocol.cmdVersion)
    }

    fun readBatteryConfig() {
        if (!canStartOperation()) return
        socCurvePart1 = null
        socCurvePart2 = null
        _state.value = _state.value.copy(
            batteryConfigLoading = true,
            batteryConfigStatus = "Lese E8 Batterietyp …",
            socCurve = null,
        )
        send(Bm2Protocol.cmdBatteryType)
    }

    fun setBatteryType(type: Int, customType: Int = 1) {
        if (!canStartOperation()) return
        val normalizedCustom = customType.coerceIn(1, 2)
        _state.value = _state.value.copy(
            batteryConfigLoading = true,
            batteryConfigStatus = "Schreibe E8 Batterietyp …",
        )
        send(Bm2Protocol.batteryTypeWrite(type.coerceIn(1, 3), normalizedCustom))
        handler.postDelayed({
            if (_state.value.connected) {
                socCurvePart1 = null
                socCurvePart2 = null
                send(Bm2Protocol.cmdBatteryType)
            }
        }, BATTERY_WRITE_READBACK_DELAY_MS)
    }

    fun saveSocCurve(values: List<Float>) {
        if (!canStartOperation() || values.size != 11) return
        _state.value = _state.value.copy(
            batteryConfigLoading = true,
            batteryConfigStatus = "Schreibe 11 E9 Kennlinienpunkte …",
        )
        values.forEachIndexed { displayIndex, voltage ->
            val socPercent = 100 - displayIndex * 10
            handler.postDelayed({
                if (_state.value.connected) send(Bm2Protocol.socCurveWritePoint(socPercent, voltage.coerceIn(8f, 16f)))
            }, displayIndex * SOC_WRITE_SPACING_MS)
        }
        handler.postDelayed({
            if (_state.value.connected) {
                socCurvePart1 = null
                socCurvePart2 = null
                _state.value = _state.value.copy(batteryConfigStatus = "Kennlinie geschrieben · lese E9 zurück …")
                send(Bm2Protocol.cmdSocCurve)
            }
        }, values.size * SOC_WRITE_SPACING_MS + BATTERY_WRITE_READBACK_DELAY_MS)
    }

    fun readHistory''')
replace(path,
'''    fun disconnect() {
        closeGatt()
        _state.value = _state.value.copy(connected = false, connecting = false, historyLoading = false, crankLoading = false, chargePhase = 0, statusText = "Getrennt")
    }''',
'''    fun disconnect() {
        closeGatt()
        _state.value = _state.value.copy(connected = false, connecting = false, historyLoading = false, batteryConfigLoading = false, crankLoading = false, chargePhase = 0, statusText = "Getrennt")
    }''')
replace(path,
'''                BluetoothProfile.STATE_DISCONNECTED -> { resetModes(); writeCharacteristic = null; notifyCharacteristic = null; _state.value = _state.value.copy(connected = false, connecting = false, historyLoading = false, crankLoading = false, chargePhase = 0, statusText = "Verbindung getrennt ($status)") }''',
'''                BluetoothProfile.STATE_DISCONNECTED -> { resetModes(); writeCharacteristic = null; notifyCharacteristic = null; _state.value = _state.value.copy(connected = false, connecting = false, historyLoading = false, batteryConfigLoading = false, crankLoading = false, chargePhase = 0, statusText = "Verbindung getrennt ($status)") }''')
replace(path,
'''                send(Bm2Protocol.cmdVersion)
                handler.postDelayed({ if (_state.value.connected && canStartOperation()) send(Bm2Protocol.cmdHistoryCount) }, 180L)''',
'''                send(Bm2Protocol.cmdVersion)
                handler.postDelayed({ if (_state.value.connected && canStartOperation()) send(Bm2Protocol.cmdHistoryCount) }, 180L)
                handler.postDelayed({ if (_state.value.connected && canStartOperation()) send(Bm2Protocol.cmdBatteryType) }, 360L)''')
replace(path,
'''        Bm2Protocol.parseFirmwareVersion(plain)?.let { _state.value = _state.value.copy(firmware = it); return }
        Bm2Protocol.parseHistoryCount(plain)?.let { count ->''',
'''        Bm2Protocol.parseFirmwareVersion(plain)?.let { _state.value = _state.value.copy(firmware = it); return }
        Bm2Protocol.parseBatteryType(plain)?.let { typeInfo ->
            _state.value = _state.value.copy(
                batteryType = typeInfo,
                batteryConfigStatus = if (_state.value.batteryConfigLoading) "E8 gelesen · lese E9 Kennlinie …" else "E8 Batterietyp gelesen",
            )
            if (_state.value.batteryConfigLoading) {
                socCurvePart1 = null
                socCurvePart2 = null
                send(Bm2Protocol.cmdSocCurve)
            }
            return
        }
        val e9Part = Bm2Protocol.socCurvePartNumber(plain)
        if (e9Part != null) {
            if (e9Part == 1) socCurvePart1 = plain.copyOf() else socCurvePart2 = plain.copyOf()
            val part1 = socCurvePart1
            val part2 = socCurvePart2
            if (part1 != null && part2 != null) {
                val curve = Bm2Protocol.parseSocCurve(part1, part2)
                _state.value = _state.value.copy(
                    socCurve = curve,
                    batteryConfigLoading = false,
                    batteryConfigStatus = if (curve.voltages.size == 11) "E8/E9 vollständig gelesen" else "E9 empfangen · Kennlinie nicht sicher dekodiert",
                )
            } else {
                _state.value = _state.value.copy(batteryConfigStatus = "E9 Teil $e9Part empfangen …")
            }
            return
        }
        Bm2Protocol.parseHistoryCount(plain)?.let { count ->''')
replace(path,
'''        private const val CRANK_QUIET_WINDOW_MS = 250L
        private val ACCEPTED_NAMES''',
'''        private const val CRANK_QUIET_WINDOW_MS = 250L
        private const val BATTERY_WRITE_READBACK_DELAY_MS = 300L
        private const val SOC_WRITE_SPACING_MS = 120L
        private val ACCEPTED_NAMES''')

# Protocol regression tests.
path = "app/src/test/java/de/batterymonitor/app/protocol/Bm2ProtocolTest.kt"
replace(path,
'''    @Test
    fun `recognizes E9 part markers`() {''',
'''    @Test
    fun `builds verified E8 battery type write`() {
        assertArrayEquals(hex("E8 02 02 01"), Bm2Protocol.batteryTypeWrite(2))
        assertArrayEquals(hex("E8 02 03 02"), Bm2Protocol.batteryTypeWrite(3, 2))
    }

    @Test
    fun `builds verified E9 SOC point write`() {
        assertArrayEquals(hex("E9 02 04 04 CD"), Bm2Protocol.socCurveWritePoint(40, 12.29f))
        assertArrayEquals(hex("E9 02 0A 05 0A"), Bm2Protocol.socCurveWritePoint(100, 12.90f))
    }

    @Test
    fun `recognizes E9 part markers`() {''')

print("Device settings refactor applied.")
