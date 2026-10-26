package de.batterymonitor.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.batterymonitor.app.ble.BatteryMonitorState
import de.batterymonitor.app.protocol.ChargeTestInfo
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

private val ChargeBg = Color(0xFF07090C)
private val ChargePanel = Color(0xFF15191F)
private val ChargePanel2 = Color(0xFF20262E)
private val ChargeGood = Color(0xFF6BCB77)
private val ChargeWarn = Color(0xFFFFB14A)
private val ChargeBad = Color(0xFFFF625A)
private val ChargeAccent = Color(0xFF4AA8FF)

@Composable
internal fun ChargeTestScreen(
    state: BatteryMonitorState,
    vm: Bm2ViewModel,
    pad: PaddingValues,
    german: Boolean,
) {
    fun tr(de: String, en: String) = if (german) de else en
    var introAccepted by rememberSaveable(vm.preferredAddress) { mutableStateOf(false) }
    var showPrecheckWarning by remember { mutableStateOf(false) }
    var showHelp by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .padding(pad)
            .background(ChargeBg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                tr("Ladetest", "Charging test"),
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { showHelp = true }) {
                Text("?", fontSize = 24.sp, color = ChargeWarn)
            }
        }

        if (!state.connected) {
            ChargeInfoCard(
                title = tr("Verbindung erforderlich", "Connection required"),
                text = tr(
                    "Für den zweistufigen Ladetest wird eine aktive Verbindung zum BM2 benötigt.",
                    "The two-stage charging test requires an active connection to the BM2.",
                ),
            )
            Button(onClick = vm::connectPreferred, modifier = Modifier.fillMaxWidth()) {
                Text(tr("Verbinden", "Connect"))
            }
            return@Column
        }

        when {
            state.chargeTest != null && state.chargePhase == 0 -> {
                ChargeResult(
                    result = requireNotNull(state.chargeTest),
                    german = german,
                    onRepeat = {
                        vm.resetChargeTest()
                        introAccepted = false
                    },
                    onHelp = { showHelp = true },
                )
            }

            state.chargePhase == 1 -> {
                ChargeStageHeader(1, tr("Leerlaufmessung", "Idle measurement"))
                ChargeInfoCard(
                    title = tr("Messung läuft", "Measurement in progress"),
                    text = tr(
                        "Bitte den Motor im Leerlauf laufen lassen und die Drehzahl nicht verändern. Das BM2 speichert jetzt den Leerlaufwert.",
                        "Keep the engine idling and do not change engine speed. The BM2 is storing the idle value now.",
                    ),
                )
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }

            state.chargePhase == 2 -> {
                ChargeStageHeader(2, tr("Messung bei erhöhter Drehzahl", "High-RPM measurement"))
                ChargeInfoCard(
                    title = tr("Drehzahl erhöhen", "Increase engine speed"),
                    text = tr(
                        "Erhöhen Sie die Motordrehzahl auf etwa 2500 U/min und halten Sie sie stabil. Nach dem Start von Schritt 2 läuft das BM2-Messfenster etwa 8 Sekunden.",
                        "Increase engine speed to about 2500 rpm and keep it steady. After starting step 2, the BM2 measurement window runs for about 8 seconds.",
                    ),
                )
                RpmGauge(targetRpm = 2500, german = german)
                Button(onClick = vm::continueChargeTest, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Schritt 2 starten", "Start step 2"))
                }
                if (state.chargeStatusText.contains("Keine E2-Antwort")) {
                    Text(
                        tr(
                            "Das Modul hat nicht geantwortet. Schritt 2 kann erneut gestartet werden.",
                            "The module did not respond. You can start step 2 again.",
                        ),
                        color = ChargeWarn,
                        fontSize = 13.sp,
                    )
                }
            }

            state.chargePhase == 3 -> {
                ChargeStage2Running(
                    startedAtMillis = state.chargeStage2StartedAtMillis,
                    german = german,
                )
            }

            !introAccepted -> {
                ChargeIntro(
                    german = german,
                    onStart = {
                        vm.resetChargeTest()
                        introAccepted = true
                    },
                )
            }

            else -> {
                ChargeStageHeader(1, tr("Leerlaufmessung", "Idle measurement"))
                ChargeInfoCard(
                    title = tr("Motor im Leerlauf", "Engine idling"),
                    text = tr(
                        "Starten Sie den Motor. Lassen Sie ihn im Leerlauf laufen und schalten Sie größere Verbraucher wie Klimaanlage, Sitzheizung und Heckscheibenheizung möglichst aus.",
                        "Start the engine. Let it idle and, where possible, switch off large electrical loads such as air conditioning, seat heating and rear-window heating.",
                    ),
                )
                Button(
                    onClick = {
                        val warn = chargePrecheckNeedsWarning(
                            liveStatus = state.live?.status,
                            liveReceivedAtMillis = state.liveReceivedAtMillis,
                            nowMillis = System.currentTimeMillis(),
                        )
                        if (warn) showPrecheckWarning = true else vm.startChargeTest()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(tr("Leerlaufmessung starten", "Start idle measurement"))
                }
                Text(
                    tr(
                        "Die Original-App nutzt den frischen BM2-Ladestatus als Vorprüfung. Die Messung kann nach einer Warnung trotzdem fortgesetzt werden.",
                        "The original app uses the current BM2 charging status as a pre-check. The measurement can still be continued after a warning.",
                    ),
                    color = Color.Gray,
                    fontSize = 11.sp,
                )
            }
        }
    }

    if (showPrecheckWarning) {
        AlertDialog(
            onDismissRequest = { showPrecheckWarning = false },
            title = { Text(tr("Kein stabiler Ladezustand erkannt", "No stable charging state detected")) },
            text = {
                Text(
                    tr(
                        "Die Messergebnisse sind zuverlässiger, wenn das BM2 bereits einen Ladezustand meldet. Aktuell liegt keine frische Ladebestätigung vor. Möchten Sie den Test trotzdem fortsetzen?",
                        "The measurements are more reliable when the BM2 already reports a charging state. No recent charging confirmation is currently available. Do you want to continue anyway?",
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showPrecheckWarning = false
                        vm.startChargeTest()
                    },
                ) { Text(tr("Trotzdem fortsetzen", "Continue anyway")) }
            },
            dismissButton = {
                TextButton(onClick = { showPrecheckWarning = false }) {
                    Text(tr("Abbrechen", "Cancel"))
                }
            },
        )
    }

    if (showHelp) {
        ChargeHelpDialog(german = german, onDismiss = { showHelp = false })
    }
}

@Composable
private fun ChargeIntro(german: Boolean, onStart: () -> Unit) {
    fun tr(de: String, en: String) = if (german) de else en
    ChargeInfoCard(
        title = tr("Zweistufiger Test", "Two-stage test"),
        text = tr(
            "Der Ladetest besteht aus zwei Messungen. Zuerst wird die Ladespannung im Leerlauf erfasst. Danach erhöhen Sie die Drehzahl auf etwa 2500 U/min; das BM2 misst den zweiten Wert in einem etwa 8 Sekunden langen Messfenster.",
            "The charging test uses two measurements. First, charging voltage is recorded at idle. Then increase engine speed to about 2500 rpm; the BM2 records the second value during an approximately 8-second measurement window.",
        ),
    )
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ChargeStepCard(
            number = 1,
            title = tr("Leerlauf", "Idle"),
            subtitle = tr("Motor stabil im Leerlauf", "Engine idling steadily"),
            modifier = Modifier.weight(1f),
        )
        ChargeStepCard(
            number = 2,
            title = tr("≈ 2500 U/min", "≈ 2500 rpm"),
            subtitle = tr("Drehzahl 8 s stabil halten", "Hold speed steady for 8 s"),
            modifier = Modifier.weight(1f),
        )
    }
    Text(
        tr(
            "Der Test bewertet nur die gemessenen Ladespannungen. Er ersetzt keine Prüfung von Ladestrom, Ripple, Verkabelung oder Herstellervorgaben.",
            "The test evaluates the measured charging voltages only. It does not replace checks of charging current, ripple, wiring or manufacturer specifications.",
        ),
        color = Color.Gray,
        fontSize = 12.sp,
    )
    Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) {
        Text(tr("Test vorbereiten", "Prepare test"))
    }
}

@Composable
private fun ChargeStepCard(number: Int, title: String, subtitle: String, modifier: Modifier = Modifier) {
    Card(colors = CardDefaults.cardColors(containerColor = ChargePanel), modifier = modifier) {
        Column(
            Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(shape = RoundedCornerShape(50), color = ChargeAccent) {
                Text(
                    number.toString(),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    color = Color.Black,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(title, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(subtitle, color = Color.LightGray, fontSize = 12.sp, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun ChargeStageHeader(number: Int, title: String) {
    Text(
        "\$number · \$title",
        color = ChargeAccent,
        fontSize = 21.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.fillMaxWidth(),
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun ChargeInfoCard(title: String, text: String) {
    Card(colors = CardDefaults.cardColors(containerColor = ChargePanel), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text(text, color = Color.LightGray)
        }
    }
}

@Composable
private fun ChargeStage2Running(startedAtMillis: Long?, german: Boolean) {
    fun tr(de: String, en: String) = if (german) de else en
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startedAtMillis) {
        while (true) {
            now = System.currentTimeMillis()
            delay(250L)
        }
    }
    val end = (startedAtMillis ?: now) + CHARGE_STAGE2_SECONDS * 1000L
    val remaining = ceil(((end - now).coerceAtLeast(0L)) / 1000.0).toInt()

    ChargeStageHeader(2, tr("Messung bei erhöhter Drehzahl", "High-RPM measurement"))
    RpmGauge(targetRpm = 2500, german = german)
    Text(
        if (remaining > 0) {
            tr(
                "Drehzahl bei etwa 2500 U/min stabil halten · Messung in \$remaining s",
                "Hold about 2500 rpm steady · measurement in \$remaining s",
            )
        } else {
            tr(
                "Messfenster abgeschlossen · warte auf das Ergebnis des BM2 …",
                "Measurement window complete · waiting for the BM2 result …",
            )
        },
        modifier = Modifier.fillMaxWidth(),
        textAlign = TextAlign.Center,
        fontSize = 17.sp,
        fontWeight = FontWeight.SemiBold,
    )
    LinearProgressIndicator(
        progress = {
            (CHARGE_STAGE2_SECONDS - remaining).coerceIn(0, CHARGE_STAGE2_SECONDS) /
                CHARGE_STAGE2_SECONDS.toFloat()
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun RpmGauge(targetRpm: Int, german: Boolean) {
    Canvas(Modifier.fillMaxWidth().height(190.dp).padding(horizontal = 22.dp, vertical = 8.dp)) {
        val center = Offset(size.width / 2f, size.height * 0.84f)
        val radius = minOf(size.width * 0.40f, size.height * 0.72f)
        val arcTopLeft = Offset(center.x - radius, center.y - radius)
        val arcSize = Size(radius * 2f, radius * 2f)

        drawArc(
            color = ChargePanel2,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = arcTopLeft,
            size = arcSize,
            style = Stroke(width = 18.dp.toPx(), cap = StrokeCap.Round),
        )
        val targetFraction = (targetRpm / 8000f).coerceIn(0f, 1f)
        drawArc(
            color = ChargeAccent,
            startAngle = 180f,
            sweepAngle = 180f * targetFraction,
            useCenter = false,
            topLeft = arcTopLeft,
            size = arcSize,
            style = Stroke(width = 12.dp.toPx(), cap = StrokeCap.Round),
        )

        for (rpm in 0..8000 step 1000) {
            val fraction = rpm / 8000f
            val angle = PI + PI * fraction
            val outer = Offset(
                center.x + cos(angle).toFloat() * radius,
                center.y + sin(angle).toFloat() * radius,
            )
            val inner = Offset(
                center.x + cos(angle).toFloat() * (radius - 18.dp.toPx()),
                center.y + sin(angle).toFloat() * (radius - 18.dp.toPx()),
            )
            drawLine(Color.LightGray, inner, outer, 2.dp.toPx())
        }

        val needleAngle = PI + PI * targetFraction
        val needleEnd = Offset(
            center.x + cos(needleAngle).toFloat() * (radius - 28.dp.toPx()),
            center.y + sin(needleAngle).toFloat() * (radius - 28.dp.toPx()),
        )
        drawLine(ChargeWarn, center, needleEnd, 5.dp.toPx(), cap = StrokeCap.Round)
        drawCircle(ChargeWarn, 7.dp.toPx(), center)
    }
    Text(
        if (german) "≈ 2500 U/min" else "≈ 2500 rpm",
        modifier = Modifier.fillMaxWidth(),
        textAlign = TextAlign.Center,
        fontWeight = FontWeight.Bold,
        fontSize = 18.sp,
    )
}

@Composable
private fun ChargeResult(
    result: ChargeTestInfo,
    german: Boolean,
    onRepeat: () -> Unit,
    onHelp: () -> Unit,
) {
    fun tr(de: String, en: String) = if (german) de else en
    val evaluation = evaluateChargeVoltages(result.idleVoltage, result.highVoltage)
    val color = when (evaluation.overall) {
        ChargeVoltageRating.NORMAL -> ChargeGood
        ChargeVoltageRating.LOW -> ChargeWarn
        ChargeVoltageRating.HIGH -> ChargeBad
    }
    val headline = when (evaluation.overall) {
        ChargeVoltageRating.NORMAL -> tr("Ladespannungen im erwarteten Bereich", "Charging voltages within the expected range")
        ChargeVoltageRating.LOW -> tr("Ladespannung zu niedrig", "Charging voltage too low")
        ChargeVoltageRating.HIGH -> tr("Ladespannung zu hoch", "Charging voltage too high")
    }

    Text(
        headline,
        color = color,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
    ChargeResultCard(
        title = tr("Ladespannung im Leerlauf", "Charging voltage at idle"),
        voltage = result.idleVoltage,
        rating = evaluation.idle,
        lowLimit = CHARGE_IDLE_LOW_LIMIT_V,
        german = german,
    )
    ChargeResultCard(
        title = tr("Ladespannung bei erhöhter Drehzahl", "Charging voltage at higher engine speed"),
        voltage = result.highVoltage,
        rating = evaluation.highRpm,
        lowLimit = CHARGE_HIGH_RPM_LOW_LIMIT_V,
        german = german,
    )
    Text(
        tr(
            "Einordnung anhand der in der Original-App beobachteten UI-Bereiche. BM2-Ergebnisstatus: \${result.status}. Für eine Fahrzeugdiagnose gelten die Herstellervorgaben.",
            "Classification based on UI ranges observed in the original app. BM2 result status: \${result.status}. Vehicle diagnosis must follow manufacturer specifications.",
        ),
        color = Color.Gray,
        fontSize = 11.sp,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onHelp, modifier = Modifier.weight(1f)) {
            Text(tr("Hilfe", "Help"))
        }
        Button(onClick = onRepeat, modifier = Modifier.weight(1f)) {
            Text(tr("Erneut testen", "Test again"))
        }
    }
}

@Composable
private fun ChargeResultCard(
    title: String,
    voltage: Float,
    rating: ChargeVoltageRating,
    lowLimit: Float,
    german: Boolean,
) {
    fun tr(de: String, en: String) = if (german) de else en
    val ratingText = when (rating) {
        ChargeVoltageRating.NORMAL -> tr("im erwarteten Bereich", "within expected range")
        ChargeVoltageRating.LOW -> tr("zu niedrig", "too low")
        ChargeVoltageRating.HIGH -> tr("zu hoch", "too high")
    }
    val color = when (rating) {
        ChargeVoltageRating.NORMAL -> ChargeGood
        ChargeVoltageRating.LOW -> ChargeWarn
        ChargeVoltageRating.HIGH -> ChargeBad
    }
    Card(colors = CardDefaults.cardColors(containerColor = ChargePanel), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("%.2f V".format(Locale.US, voltage), color = color, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            ChargeVoltageBar(voltage, lowLimit)
            Text(ratingText, color = color, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun ChargeVoltageBar(voltage: Float, lowLimit: Float) {
    Canvas(Modifier.fillMaxWidth().height(34.dp)) {
        val min = 11f
        val max = 16f
        val y = size.height / 2f
        drawLine(ChargePanel2, Offset(0f, y), Offset(size.width, y), 18.dp.toPx(), cap = StrokeCap.Round)

        fun xFor(value: Float): Float = ((value - min) / (max - min)).coerceIn(0f, 1f) * size.width
        drawLine(
            ChargeGood,
            Offset(xFor(lowLimit), y),
            Offset(xFor(CHARGE_HIGH_LIMIT_V), y),
            14.dp.toPx(),
            cap = StrokeCap.Round,
        )
        val x = xFor(voltage)
        drawLine(Color.White, Offset(x, 3.dp.toPx()), Offset(x, size.height - 3.dp.toPx()), 3.dp.toPx())
    }
}

@Composable
private fun ChargeHelpDialog(german: Boolean, onDismiss: () -> Unit) {
    fun tr(de: String, en: String) = if (german) de else en
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Ladetest – Hinweise", "Charging test – notes")) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    tr(
                        "Normal: Die gemessenen Ladespannungen liegen im erwarteten Bereich.",
                        "Normal: The measured charging voltages are within the expected range.",
                    ),
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    tr(
                        "Niedrig: Eine zu geringe Ladespannung kann unter anderem durch Riemen-, Leitungs-, Kontakt- oder Lichtmaschinenprobleme entstehen. Die Messung allein bestimmt die Ursache nicht.",
                        "Low: Low charging voltage can be caused by belt, wiring, connection or alternator problems. This measurement alone does not identify the cause.",
                    ),
                )
                Text(
                    tr(
                        "Hoch: Eine zu hohe Ladespannung kann auf ein Problem der Spannungsregelung hinweisen und die Batterie belasten.",
                        "High: Excessive charging voltage can indicate a voltage-regulation problem and can stress the battery.",
                    ),
                )
                Text(
                    tr(
                        "Keine Ladeaktivität: Prüfen Sie zunächst, ob der Motor läuft und ob das BM2 aktuelle Messwerte liefert. Danach können Verkabelung, Sicherungen, Riemen und Lichtmaschine geprüft werden.",
                        "No charging activity: First verify that the engine is running and that the BM2 is providing current measurements. Then check wiring, fuses, belt and alternator as appropriate.",
                    ),
                )
                Text(
                    tr(
                        "Stark wechselnde Ladebedingungen können die Auswertung verfälschen. Wiederholen Sie den Test bei möglichst stabiler Drehzahl und stabilen Verbrauchern.",
                        "Rapidly changing charging conditions can affect the result. Repeat the test with engine speed and electrical loads as stable as possible.",
                    ),
                )
                Text(
                    tr(
                        "Die angezeigten Spannungsbänder orientieren sich an der untersuchten Original-App. Fahrzeug- und batteriespezifische Herstellervorgaben haben Vorrang.",
                        "The displayed voltage bands follow the examined original app. Vehicle- and battery-specific manufacturer specifications take precedence.",
                    ),
                    color = Color.Gray,
                    fontSize = 11.sp,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(tr("Schließen", "Close")) }
        },
    )
}
