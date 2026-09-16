package de.batterymonitor.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import de.batterymonitor.app.protocol.*
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Foreground RE entry point in the existing Battery Monitor application. Never sends
 * configuration/OTA writes, never auto-connects and never labels activity as engine RPM.
 */
class ReTestActivity : ComponentActivity() {
    private val main = Handler(Looper.getMainLooper())
    private val fields = mutableMapOf<String, TextView>()
    private lateinit var body: LinearLayout
    private lateinit var devices: LinearLayout
    private lateinit var curves: LinearLayout
    private lateinit var marker: EditText
    private lateinit var capture: ReCapture
    private val prefs by lazy { getSharedPreferences("batterymonitor_user", 0) }
    private val adapter get() = getSystemService(BluetoothManager::class.java)?.adapter
    private var target: String? = null
    private var scanner: BluetoothLeScanner? = null
    private var scanning = false
    private var gatt: BluetoothGatt? = null
    private var write: BluetoothGattCharacteristic? = null
    private var ready = false
    private var generation = 0
    private var requestNumber = 0
    private var busy = ""
    private var started = false
    private var revision = 0
    private val buffer = ByteArrayOutputStream()
    private var advCount = 0L
    private var rawCount = 0L
    private var f5Count = 0L
    private var advNanos: Long? = null
    private var f5Nanos: Long? = null
    private val found = linkedSetOf<String>()
    private val recent = mutableListOf<CrankTestInfo>()
    private var pending: (() -> Unit)? = null
    private var alive = true
    private val permissionResult = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val action = pending; pending = null
        if (hasPermissions()) action?.invoke() else message("Bluetooth/Standort-Berechtigung fehlt. Erneut Scan drücken.")
    }
    private val exportResult = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) capture.export(uri) { ok ->
            if (alive) message(if (ok) "Testprotokolle exportiert" else "Export/Log unvollständig. Originale bleiben intern erhalten.")
        }
    }
    private val clock = object : Runnable {
        override fun run() {
            if (!alive) return
            value("clock", SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS z", Locale.GERMANY).format(Date()))
            value("age", "ADV-Alter: ${age(advNanos)}  |  F5-Alter: ${age(f5Nanos)}")
            main.postDelayed(this, 200)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        target = prefs.getString("preferred_device_address", null)
        capture = ReCapture(applicationContext) { if (alive) value("log", it) }
        capture.log("SESSION", "version" to BuildConfig.VERSION_NAME, "device" to target,
            "note" to "Foreground only. No automatic engine diagnosis. No E9 writes.")
        makeScreen()
        recent.addAll(capture.recentCranks().mapNotNull { Bm2Protocol.parseCrankTest(it) })
        showCurves()
    }
    override fun onResume() { super.onResume(); window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); main.removeCallbacks(clock); main.post(clock) }
    override fun onStop() {
        stopScan(); disconnect(); main.removeCallbacks(clock)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (::capture.isInitialized) capture.log("FOREGROUND_STOP")
        super.onStop()
    }
    override fun onDestroy() { alive = false; main.removeCallbacksAndMessages(null); capture.close(); super.onDestroy() }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun text(s: String, size: Float = 15f): TextView = TextView(this).apply {
        text = s; textSize = size; setTextColor(Color.WHITE); setPadding(dp(4), dp(5), dp(4), dp(5))
    }
    private fun row(parent: LinearLayout, label: String, action: () -> Unit) {
        parent.addView(Button(this).apply { text = label; isAllCaps = false; setOnClickListener { action() } },
            LinearLayout.LayoutParams(0, -2, 1f))
    }
    private fun buttons(vararg actions: Pair<String, () -> Unit>) {
        val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.forEach { (s, action) -> row(line, s, action) }; body.addView(line)
    }
    private fun field(key: String, initial: String) {
        val v = text(initial); fields[key] = v; body.addView(v)
    }
    private fun title(s: String) { body.addView(text(s, 20f).apply { setTypeface(null, Typeface.BOLD); setTextColor(0xff74baff.toInt()) }) }
    private fun value(key: String, s: String) { fields[key]?.text = s }
    private fun message(s: String) { value("message", s) }
    private fun age(n: Long?): String = n?.let { "%.1f s".format(Locale.US, (SystemClock.elapsedRealtimeNanos()-it)/1e9) } ?: "kein Empfang"
    private fun stamp(w: Long) = SimpleDateFormat("HH:mm:ss.SSS", Locale.GERMANY).format(Date(w))

    private fun makeScreen() {
        val scroll = ScrollView(this).apply { setBackgroundColor(0xff10151c.toInt()); isFillViewport = true }
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(24)) }
        scroll.addView(body); setContentView(scroll)
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { view, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars()); view.setPadding(b.left,b.top,b.right,b.bottom); insets
        }
        title("Battery Monitor ${BuildConfig.VERSION_NAME} · RE")
        buttons("RE" to { scroll.smoothScrollTo(0,0) }, "Testplan" to { showPlan() }, "Übersicht" to {
            stopScan(); disconnect(); startActivity(Intent(this, MainActivity::class.java))
        })
        field("clock", "Handyzeit")
        fields["clock"]?.typeface = Typeface.MONOSPACE
        field("message", "Nur diese App laufen lassen. Erst Scan starten; keine automatische Verbindung.")
        field("device", "Ziel: ${target ?: "noch auswählen"}")
        buttons("Scan starten" to { authorized { startScan() } }, "Scan stoppen" to { stopScan() })
        devices = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; body.addView(devices)
        buttons("Ziel wechseln" to {
            stopScan(); disconnect(); target = null; found.clear(); devices.removeAllViews()
            advNanos = null; f5Nanos = null; value("device", "Ziel: Scan starten und auswählen")
            value("adv", "Kein Ziel gewählt"); value("f5", "Kein Ziel gewählt")
        }, "GATT verbinden" to { authorized { connect() } }, "Trennen" to { disconnect() })
        field("transport", "GATT getrennt · Scan aus")
        field("age", "Noch kein Empfang")
        title("Broadcast · ohne GATT")
        field("adv", "Noch kein gültiges BM2-Advertising")
        field("advraw", "ADV RAW: –")
        title("F5 · nur bei GATT-Verbindung")
        field("f5", "Noch kein F5. Flag ist KEIN sicherer Motorlaufbeweis.")
        field("f5raw", "F5 RAW: –")
        title("Versuch markieren")
        marker = EditText(this).apply { hint = "z. B. A: 12,5 V ruhig"; setTextColor(Color.WHITE); setHintTextColor(Color.LTGRAY); maxLines = 2 }
        body.addView(marker)
        buttons("Marker speichern" to { mark(marker.text.toString()) })
        buttons("Bewegung AN" to { mark("Bewegung AN") }, "Bewegung AUS" to { mark("Bewegung AUS") })
        buttons("Motor tatsächlich AN" to { mark("Motor tatsächlich AN (Nutzerbeobachtung)") }, "Motor tatsächlich AUS" to { mark("Motor tatsächlich AUS (Nutzerbeobachtung)") })
        field("marker", "Noch kein Marker")
        title("Gespeicherte Daten abfragen")
        buttons("E6 Startkurve" to { request("E6", Bm2Protocol.cmdCrankTest) }, "History 60 Slots" to { request("COUNT", Bm2Protocol.cmdHistoryCount) })
        buttons("E9 nur lesen" to { request("E9", Bm2Protocol.cmdSocCurve) })
        field("operation", "Keine Operation · E9 03 / E9 E3 und Konfigurationswrites gesperrt")
        curves = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; body.addView(curves)
        title("Testprotokoll")
        field("log", "Zeitstempel + Rohdaten werden automatisch lokal gespeichert. Kein Internet.")
        buttons("Alle Testlogs exportieren" to {
            stopScan(); disconnect(); capture.log("EXPORT_REQUEST")
            exportResult.launch("batterymonitor-re-${System.currentTimeMillis()}.zip")
        })
        body.addView(text("Im Vordergrund lassen. Beim Wechsel in eine andere App oder beim Sperren werden Scan und GATT beendet. Danach bewusst neu starten. Alte Werte bleiben mit Empfangsalter sichtbar, nicht als aktuelle Messung.", 13f))
    }
    private fun mark(s: String) {
        val v = s.trim().take(200); if (v.isEmpty()) return
        capture.log("MARK", "device" to target, "text" to v); value("marker", "${stamp(System.currentTimeMillis())} · $v")
    }
    private fun transport() { value("transport", "GATT: ${if(ready) "verbunden" else if(gatt!=null) "Verbindungsaufbau" else "getrennt"} · Scan: ${if(scanning) "AN" else "AUS"}") }
    private fun permissions(): Array<String> = if (Build.VERSION.SDK_INT >= 31)
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    private fun hasPermissions() = permissions().all { ContextCompat.checkSelfPermission(this,it)==PackageManager.PERMISSION_GRANTED }
    private fun authorized(action: () -> Unit) {
        if (hasPermissions()) action() else { pending = action; permissionResult.launch(permissions()) }
    }
    @SuppressLint("MissingPermission") private fun startScan() {
        if (gatt!=null) { message("Für Broadcast-Test zuerst GATT trennen"); return }
        if (scanning) return
        val s = adapter?.bluetoothLeScanner ?: run { message("Bluetooth einschalten"); return }
        val filter = target?.let { listOf(ScanFilter.Builder().setDeviceAddress(it).build()) }.orEmpty()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setReportDelay(0).build()
        runCatching { s.startScan(filter, settings, scanCallback) }.onSuccess {
            scanner=s; scanning=true; transport(); capture.log("SCAN_START", "device" to target)
            message("Scan läuft ohne GATT. Prüfe, ob der Paketzähler zunimmt.")
        }.onFailure { message("Scanfehler: ${it.message}") }
    }
    @SuppressLint("MissingPermission") private fun stopScan() {
        runCatching { scanner?.stopScan(scanCallback) }; scanner=null
        if(scanning && ::capture.isInitialized) capture.log("SCAN_STOP")
        scanning=false; transport()
    }
    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) { receiveScan(result) }
        override fun onBatchScanResults(results: MutableList<ScanResult>) { results.forEach(::receiveScan) }
        override fun onScanFailed(errorCode: Int) { main.post { if(alive) { scanning=false; transport(); message("Scanfehler $errorCode"); capture.log("SCAN_ERROR", "code" to errorCode) } } }
    }
    @SuppressLint("MissingPermission") private fun receiveScan(r: ScanResult) {
        val wall=System.currentTimeMillis(); val raw=r.scanRecord?.bytes?.copyOf() ?: return
        val address=r.device.address; val name=r.scanRecord?.deviceName ?: "BM2"
        main.post {
            if(!alive || !scanning) return@post
            val adv=ReAdvertising.parse(raw,address)
            if(target==null) {
                if((adv!=null || name in setOf("Battery Monitor","ZX-1689","Li Battery Monitor")) && found.add(address)) {
                    devices.addView(Button(this).apply { text="$name · $address"; isAllCaps=false; setOnClickListener {
                        stopScan(); target=address; devices.removeAllViews()
                        prefs.edit().putString("preferred_device_address",address).putString("preferred_device_bt_name",name).apply()
                        value("device","Ziel: $name · $address"); capture.log("SELECT","device" to address); startScan()
                    } })
                }; return@post
            }
            if(!address.equals(target,true)) return@post
            rawCount++
            capture.log("ADV", "device" to address, "callbackEpochMillis" to wall, "sampleElapsedNanos" to r.timestampNanos,
                "rssi" to r.rssi, "rawAdHex" to Bm2Protocol.toHex(raw), "plainHex" to adv?.plainHex)
            value("advraw", "ADV RAW #$rawCount: ${Bm2Protocol.toHex(raw)}")
            if(adv!=null) {
                advCount++; advNanos=r.timestampNanos
                value("adv", "Empfang ${stamp(wall)} · $advCount entschlüsselt · RSSI ${r.rssi}\n"+
                    "Spannung %.2f V · SOC %d %% · Status %d\n".format(Locale.US,adv.voltage,adv.soc,adv.status)+
                    "Batterietyp ${adv.batteryType} · Firmware ${adv.firmware}\n"+
                    "Gespeicherte Startspannung %.2f V · Bewertung %d\n".format(Locale.US,adv.savedCrankVoltage,adv.crankStatus)+
                    "Byte 15 raw: ${adv.unknown15}\nKlartext: ${adv.plainHex}")
            }
        }
    }
    @SuppressLint("MissingPermission") private fun connect() {
        val address=target ?: run { message("Zuerst Ziel im Scan auswählen"); return }
        if(gatt!=null) return
        stopScan(); generation++; val gen=generation
        f5Nanos=null; value("f5","Warte auf neues F5 · alte Daten nicht übernehmen")
        runCatching { gatt=adapter?.getRemoteDevice(address)?.connectGatt(this,false,gattCallback,BluetoothDevice.TRANSPORT_LE) }
            .onFailure { message("Verbindungsfehler: ${it.message}") }
        capture.log("CONNECT_REQUEST","device" to address); transport()
        main.postDelayed({ if(alive && generation==gen && !ready) { disconnect(); message("GATT-Aufbau: Timeout") } },12000)
    }
    @SuppressLint("MissingPermission") private fun disconnect() {
        generation++; requestNumber++
        val old=gatt; gatt=null; write=null; ready=false
        runCatching { old?.disconnect() }; runCatching { old?.close() }
        if(busy.isNotEmpty()) capture.log("TRANSFER_ABORT", "operation" to busy,"plainHex" to Bm2Protocol.toHex(buffer.toByteArray()))
        busy=""; buffer.reset(); started=false; revision++
        if(old!=null) capture.log("DISCONNECT","device" to target)
        value("operation","GATT getrennt · F5-Werte sind letzte Messung, nicht live"); transport()
    }
    private val gattCallback=object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission") override fun onConnectionStateChange(g: BluetoothGatt,s: Int,n: Int) { main.post {
            if(!alive || g!==gatt) return@post
            capture.log("GATT_STATE","status" to s,"state" to n)
            if(s!=0 || n==BluetoothProfile.STATE_DISCONNECTED) { disconnect(); message("GATT getrennt ($s)") }
            else if(n==BluetoothProfile.STATE_CONNECTED && !g.discoverServices()) { disconnect(); message("Service-Abfrage fehlgeschlagen") }
        } }
        @SuppressLint("MissingPermission") override fun onServicesDiscovered(g: BluetoothGatt,s: Int) { main.post {
            if(!alive || g!==gatt) return@post
            val service=g.getService(SERVICE); write=service?.getCharacteristic(WRITE)
            val notify=service?.getCharacteristic(NOTIFY); val descriptor=notify?.getDescriptor(CCCD)
            if(s!=0 || write==null || notify==null || descriptor==null) { disconnect(); message("FFF0/FFF3/FFF4/CCCD fehlen"); return@post }
            if(!g.setCharacteristicNotification(notify,true)) { disconnect(); message("Notification-Anmeldung fehlgeschlagen"); return@post }
            val ok=if(Build.VERSION.SDK_INT>=33) g.writeDescriptor(descriptor,BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)==0
                else { @Suppress("DEPRECATION") descriptor.value=BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; @Suppress("DEPRECATION") g.writeDescriptor(descriptor) }
            if(!ok) { disconnect(); message("CCCD-Auftrag fehlgeschlagen") }
        } }
        override fun onDescriptorWrite(g: BluetoothGatt,d: BluetoothGattDescriptor,s: Int) { main.post {
            if(!alive || g!==gatt || d.uuid!=CCCD) return@post
            if(s!=0) { disconnect(); message("CCCD-Fehler $s"); return@post }
            ready=true; transport(); message("F5 aktiv. History/E6 nur auf Knopfdruck."); capture.log("GATT_READY","device" to target)
        } }
        override fun onCharacteristicChanged(g: BluetoothGatt,c: BluetoothGattCharacteristic,v: ByteArray) { if(c.uuid==NOTIFY) receive(g,v.copyOf()) }
        @Deprecated("Legacy Android callback") override fun onCharacteristicChanged(g: BluetoothGatt,c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION") val bytes=c.value?.copyOf() ?: return
            if(c.uuid==NOTIFY) receive(g,bytes)
        }
    }
    private fun receive(g: BluetoothGatt,encrypted: ByteArray) {
        val wall=System.currentTimeMillis();val nanos=SystemClock.elapsedRealtimeNanos()
        main.post {
            if(!alive || g!==gatt) return@post
            val p=runCatching { Bm2Protocol.decrypt(encrypted) }.getOrNull()
            capture.log("GATT_RX","device" to target,"callbackEpochMillis" to wall,"sampleElapsedNanos" to nanos,
                "operation" to busy,"encryptedHex" to Bm2Protocol.toHex(encrypted),"plainHex" to p?.let(Bm2Protocol::toHex))
            if(p==null) { message("AES-Länge ungültig; Rohpaket gespeichert"); return@post }
            if(p.size==16) Bm2Protocol.parseLive(p)?.let { live ->
                f5Count++;f5Nanos=nanos
                value("f5","Empfang ${stamp(wall)} · #$f5Count\n"+
                    "Spannung %.2f V · SOC %d %% · Status %d\n".format(Locale.US,live.voltage,live.soc,live.status)+
                    "activityFlag raw: ${p[8].toInt() and 255} (kein Motorlaufbeweis)\n"+
                    "timeB ${live.timeB} · timeC ${live.timeC}\n"+
                    "@25 Hz: B %.2f s · C %.2f s (V9-Zeitbasis)".format(Locale.US,live.timeB/25f,live.timeC/25f))
                value("f5raw","F5 RAW: ${Bm2Protocol.toHex(p)}"); return@post
            }
            if(busy=="COUNT") {
                val count=Bm2Protocol.parseHistoryCount(p) ?: return@post
                if(count<=0) finish("Keine History gespeichert") else request("HISTORY",Bm2Protocol.historyRequest(count.coerceAtMost(60)),true)
                return@post
            }
            if(busy=="E9") {
                if(p.size>=4 && p[0]==0xe9.toByte() && p[1]==1.toByte()) {
                    buffer.write(p); value("operation","E9 Rohdaten: ${Bm2Protocol.toHex(buffer.toByteArray())}")
                    if(p[3]==2.toByte()) { capture.log("E9_TABLE","plainHex" to Bm2Protocol.toHex(buffer.toByteArray())); finish("E9 gelesen; Rohdaten im Log") }
                }; return@post
            }
            if(busy!="E6" && busy!="HISTORY") return@post
            if(!started) {
                val marker=if(busy=="E6") byteArrayOf(0xf4.toByte(),0xff.toByte()) else byteArrayOf(0xff.toByte(),0xff.toByte(),0xfe.toByte())
                if(p.size<marker.size || !p.copyOfRange(0,marker.size).contentEquals(marker)) return@post
                started=true
            }
            buffer.write(p); value("operation","$busy: ${buffer.size()} Byte tatsächlich empfangen")
            if(buffer.size()>131072) { finish("Transfer zu groß; Rohdaten bleiben im Log"); return@post }
            val raw=buffer.toByteArray();val rev=++revision
            val end=(6 until raw.size-2).any { raw[it]==0xff.toByte() && raw[it+1]==0xfe.toByte() && raw[it+2]==0xfe.toByte() }
            if(end) main.postDelayed({ if(alive && revision==rev && busy in setOf("E6","HISTORY")) complete() },350)
        }
    }
    private fun request(kind: String,command: ByteArray,fromCount: Boolean=false) {
        if(!ready || (!fromCount && busy.isNotEmpty())) { message("GATT verbinden und laufende Operation abwarten"); return }
        busy=kind;buffer.reset();started=false;revision++;val id=++requestNumber
        value("operation","$kind angefragt")
        if(!send(command)) { finish("Senden fehlgeschlagen"); return }
        main.postDelayed({ if(alive && requestNumber==id && busy.isNotEmpty()) {
            capture.log("TRANSFER_TIMEOUT","operation" to busy,"plainHex" to Bm2Protocol.toHex(buffer.toByteArray()))
            finish("$kind: Timeout; Teilpakete gespeichert, nicht als vollständiges Ergebnis markiert")
        } },15000)
    }
    @SuppressLint("MissingPermission") private fun send(p: ByteArray): Boolean {
        val g=gatt ?: return false;val c=write ?: return false;val enc=Bm2Protocol.encrypt(p)
        capture.log("GATT_TX","device" to target,"plainHex" to Bm2Protocol.toHex(p),"encryptedHex" to Bm2Protocol.toHex(enc))
        return runCatching {
            if(Build.VERSION.SDK_INT>=33) g.writeCharacteristic(c,enc,BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)==0
            else { @Suppress("DEPRECATION") c.writeType=BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE; @Suppress("DEPRECATION") c.value=enc; @Suppress("DEPRECATION") g.writeCharacteristic(c) }
        }.getOrDefault(false)
    }
    private fun complete() {
        val raw=buffer.toByteArray()
        capture.log("TRANSFER_COMPLETE","device" to target,"operation" to busy,"plainHex" to Bm2Protocol.toHex(raw))
        if(busy=="E6") {
            val parsed=Bm2Protocol.parseCrankTest(raw)
            if(parsed==null) { finish("E6 unbekannt; Rohtransfer gespeichert"); return }
            capture.saveCrank(raw);recent.add(0,parsed);while(recent.size>2) recent.removeAt(recent.lastIndex)
            showCurves();finish("E6 gespeichert. Anzeige: letzte zwei Abrufe, nicht automatisch zwei verschiedene Starts.")
        } else {
            val parsed=Bm2Protocol.parseHistoryTransfer(raw)
            finish(if(parsed==null) "History unbekannt; Rohtransfer gespeichert" else "History gespeichert: ${parsed.samples.size} Slots")
        }
    }
    private fun finish(s: String) { busy="";started=false;requestNumber++;revision++;value("operation",s) }
    private fun showCurves() {
        curves.removeAllViews()
        recent.forEachIndexed { i,c ->
            curves.addView(text("E6-Abruf ${i+1}: %.2f V · Status %d · Block %d\n%d Kurvenwerte; Minimum %.2f V".format(Locale.US,c.crankVoltage,c.status,c.block,c.curve.size,c.curveMinimum ?: Float.NaN)))
            curves.addView(CurveView(this,c.curve),LinearLayout.LayoutParams(-1,dp(150)))
        }
    }
    private fun showPlan() {
        AlertDialog.Builder(this).setTitle("Testplan – nächste Messung").setMessage(
            "0. HCI-Snoop einschalten. Andere BM2-Apps schließen. Nur ausgebautes Modul ans strombegrenzte Netzteil; keine Autobatterie parallel.\n\n"+
            "1. Scan ohne GATT: 12,5 V ruhig 60 s; 14,5 V ruhig 60 s; zurück 12,5 V 60 s. Jeden Schritt markieren. Zähler muss steigen.\n\n"+
            "2. GATT/F5: denselben Ablauf wiederholen. Danach 14,5 V -> 12,5 V mit Bewegung 30 s, Bewegung stoppen und 30 s warten.\n\n"+
            "3. Startkurve A: GATT trennen, alle Apps ohne Verbindung. 12,5 -> ca. 9,0 V für 0,5–1 s -> 14,5 V. Danach erst verbinden und E6 lesen.\n\n"+
            "4. Startkurve B: nach Rückkehr zu 12,5 V erneut ohne GATT 12,5 -> ca. 10,5 V -> 14,5 V. Danach E6 lesen. Zwei Abrufe werden getrennt gespeichert.\n\n"+
            "5. Nach dem letzten Schritt 3 min bei 12,5 V warten, GATT verbinden, History 60 Slots und E9 nur lesen. Alle Testlogs exportieren; HCI sichern.\n\n"+
            "Bei fehlenden Paketen nicht fortfahren. Kein Firmwareupdate, kein E9 03/E9 E3, keine künstliche Überspannung. Motorlauf ist bei Tischtests immer physikalisch AUS."
        ).setPositiveButton("OK",null).show()
    }
    private class CurveView(context: android.content.Context,private val points: List<Float>): View(context) {
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas); if(points.size<2) return
            val good=points.filter { it.isFinite() }; if(good.isEmpty()) return
            val low=good.minOrNull()!!-0.3f;val high=good.maxOrNull()!!+0.3f
            val left=48f;val top=20f;val bottom=height-24f;val right=width-12f
            paint.color=Color.LTGRAY;paint.textSize=24f;paint.style=Paint.Style.FILL
            canvas.drawText("%.1f".format(Locale.US,high),0f,24f,paint);canvas.drawText("%.1f".format(Locale.US,low),0f,bottom,paint)
            canvas.drawText("0",left,height-2f,paint);canvas.drawText("${points.lastIndex} Punkte",(width-180).toFloat(),height-2f,paint)
            val path=Path()
            points.forEachIndexed { i,v ->
                val x=left+(right-left)*i/points.lastIndex
                val y=bottom-(v-low)/(high-low)*(bottom-top)
                if(i==0) path.moveTo(x,y) else path.lineTo(x,y)
            }
            paint.color=0xff74baff.toInt();paint.style=Paint.Style.STROKE;paint.strokeWidth=3f;canvas.drawPath(path,paint)
        }
    }
    companion object {
        private val SERVICE=UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb")
        private val WRITE=UUID.fromString("0000fff3-0000-1000-8000-00805f9b34fb")
        private val NOTIFY=UUID.fromString("0000fff4-0000-1000-8000-00805f9b34fb")
        private val CCCD=UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
