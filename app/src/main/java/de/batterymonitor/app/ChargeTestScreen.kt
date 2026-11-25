package de.batterymonitor.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import java.text.DateFormat
import java.util.Date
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
internal fun TestHelpButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = modifier.semantics { contentDescription = label }) {
        Box(Modifier.size(32.dp).border(1.5.dp, ChargeWarn, CircleShape), contentAlignment = Alignment.Center) {
            Text("?", fontSize = 24.sp, color = ChargeWarn)
        }
    }
}

@Composable
internal fun ChargeTestScreen(
    state: BatteryMonitorState,
    vm: Bm2ViewModel,
    pad: PaddingValues,
    german: Boolean,
) {
    fun tr(de: String, en: String) = if (german) de else en
    var showPreparation by rememberSaveable(vm.preferredAddress) { mutableStateOf(false) }
    var showPrecheckWarning by rememberSaveable { mutableStateOf(false) }
    var showHelp by rememberSaveable { mutableStateOf(false) }

    // Leave preparation when the test starts. On completion the result then appears
    // automatically, and rotating during preparation retains that screen.
    LaunchedEffect(state.chargeSessionActive) {
        if (state.chargeSessionActive) showPreparation = false
    }

    val showingResult = !showPreparation && !state.chargeSessionActive && state.chargePhase == 0 && state.chargeTest != null
    Column(
        Modifier.fillMaxSize().padding(pad).background(ChargeBg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = if (showingResult) Arrangement.SpaceBetween else Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End) {
            if (showingResult) {
                state.chargeTestRecordedAtMillis?.let { timestamp ->
                    val formatted = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM,
                        if (german) Locale.GERMANY else Locale.US).format(Date(timestamp))
                    Text(tr("Letzte Messung: ", "Last measurement: ") + formatted, Modifier.weight(1f), color = Color.LightGray, fontSize = 14.sp)
                }
            }
            TestHelpButton(tr("Hilfe zum Ladetest", "Charging test help")) { showHelp = true }
        }

        if (!showPreparation && !state.chargeSessionActive && state.chargePhase == 0 && state.chargeError != null) {
            ChargeInfoCard(
                title = tr("Test nicht abgeschlossen", "Test not completed"),
                text = state.chargeError,
            )
        }

        when {
            state.chargePhase == 1 -> {
                ChargeStageHeader(1, tr("Leerlaufmessung", "Idle measurement"))
                ChargeInfoCard(
                    title = tr("Messung läuft", "Measurement in progress"),
                    text = tr(
                        "• Motor im Leerlauf laufen lassen.\n• Drehzahl möglichst konstant halten.\n• Der Leerlaufwert wird gerade gespeichert.",
                        "• Keep the engine idling.\n• Keep engine speed as steady as possible.\n• The idle reading is being stored.",
                    ),
                )
                LinearProgressIndicator(Modifier.fillMaxWidth())
                OutlinedButton(onClick = {
                    vm.cancelChargeTest()
                    showPreparation = false
                }, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Abbrechen", "Cancel"))
                }
            }

            state.chargePhase == 2 -> {
                ChargeStageHeader(2, tr("Messung bei erhöhter Drehzahl", "High-RPM measurement"))
                ChargeInfoCard(
                    title = tr("Drehzahl erhöhen", "Increase engine speed"),
                    text = tr(
                        "• Motordrehzahl auf etwa 2500 U/min erhöhen.\n• Drehzahl stabil halten.\n• Mit „Schritt 2 starten“ beginnt das etwa 8 Sekunden lange Messfenster.",
                        "• Increase engine speed to about 2500 rpm.\n• Keep the speed steady.\n• Select “Start step 2” for the approximately 8-second measurement window.",
                    ),
                )
                RpmGauge(targetRpm = 2500, german = german)
                state.chargeError?.let { Text(it, color = ChargeWarn, fontSize = 13.sp) }
                Button(onClick = vm::continueChargeTest, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Schritt 2 starten", "Start step 2"))
                }
                OutlinedButton(onClick = {
                    vm.cancelChargeTest()
                    showPreparation = false
                }, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Abbrechen", "Cancel"))
                }
            }

            state.chargePhase == 3 -> {
                ChargeStage2Running(
                    startedAtMillis = state.chargeStage2StartedAtMillis,
                    german = german,
                )
                OutlinedButton(onClick = {
                    vm.cancelChargeTest()
                    showPreparation = false
                }, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Abbrechen", "Cancel"))
                }
            }

            state.chargeSessionActive -> {
                if (!state.connected) {
                    ChargeInfoCard(
                        title = tr("Verbindung wird aufgebaut", "Connecting to device"),
                        text = tr(
                            "Die Verbindung für den Ladetest wird automatisch hergestellt. Bitte kurz warten.",
                            "The connection for the charging test is established automatically. Please wait.",
                        ),
                    )
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    ChargeStageHeader(1, tr("Leerlaufmessung", "Idle measurement"))
                    ChargeInfoCard(
                        title = tr("Motor im Leerlauf", "Engine idling"),
                        text = tr(
                            "• Motor starten und im Leerlauf laufen lassen.\n• Größere Verbraucher wie Klimaanlage, Sitzheizung und Heckscheibenheizung möglichst ausschalten.\n• Danach die Leerlaufmessung starten.",
                            "• Start the engine and let it idle.\n• Switch off major electrical loads such as air conditioning, seat heating and rear-window heating where possible.\n• Then start the idle measurement.",
                        ),
                    )
                    state.chargeError?.let { Text(it, color = ChargeWarn, fontSize = 13.sp) }
                    Button(
                        onClick = {
                            val freshLiveAt = state.liveReceivedAtMillis?.takeIf {
                                it >= (state.chargeSessionConnectedAtMillis ?: Long.MAX_VALUE)
                            }
                            val warn = chargePrecheckNeedsWarning(
                                liveStatus = state.live?.status,
                                liveReceivedAtMillis = freshLiveAt,
                                nowMillis = System.currentTimeMillis(),
                            )
                            if (warn) showPrecheckWarning = true else vm.startChargeTest()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(tr("Leerlaufmessung starten", "Start idle measurement"))
                    }
                }
                OutlinedButton(onClick = {
                    vm.cancelChargeTest()
                    showPreparation = false
                }, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Abbrechen", "Cancel"))
                }
            }

            showPreparation -> {
                ChargeIntro(
                    german = german,
                    onCancel = { showPreparation = false },
                    onStart = { showPreparation = false; vm.prepareChargeTest() },
                )
            }

            state.chargeTest != null -> {
                ChargeResult(
                    result = requireNotNull(state.chargeTest),
                    german = german,
                    onRepeat = { showPreparation = true },
                )
            }

            else -> {
                ChargeInfoCard(
                    title = tr("Noch kein Ladetest vorhanden", "No charging test yet"),
                    text = tr(
                        "Nach dem ersten vollständigen Ladetest werden die Ergebnisse hier gespeichert und auch nach einem Neustart angezeigt.",
                        "After the first completed charging test, the results are saved here and remain available after restarting the app.",
                    ),
                )
                Button(onClick = { showPreparation = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Test vorbereiten", "Prepare test"))
                }
            }
        }
    }

    if (showPrecheckWarning) {
        AlertDialog(
            onDismissRequest = { showPrecheckWarning = false },
            title = { Text(tr("Keine stabile Ladeaktivität erkannt", "No stable charging activity detected")) },
            text = {
                Text(
                    tr(
                        "Die Messergebnisse sind zuverlässiger, wenn das Gerät bereits einen Ladevorgang meldet. Eine aktuelle Ladebestätigung liegt nicht vor. Möchten Sie den Test trotzdem fortsetzen?",
                        "The measurements are more reliable when the device already reports charging activity. No recent charging confirmation is available. Do you want to continue anyway?",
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
private fun ChargeIntro(german: Boolean, onCancel: () -> Unit, onStart: () -> Unit) {
    fun tr(de: String, en: String) = if (german) de else en
    ChargeInfoCard(
        title = tr("So läuft der Ladetest ab", "How the charging test works"),
        text = tr(
            "Der Ladetest besteht aus zwei Messungen: Zuerst wird die Ladespannung im Leerlauf erfasst. Anschließend erhöhen Sie die Drehzahl auf etwa 2500 U/min. Die zweite Messung dauert ungefähr 8 Sekunden.",
            "The charging test has two stages: first, charging voltage is measured at idle. Then increase engine speed to about 2500 rpm. The second measurement takes approximately 8 seconds.",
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
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
            Text(tr("Abbrechen", "Cancel"))
        }
        Button(onClick = onStart, modifier = Modifier.weight(1f)) {
            Text(tr("Test starten", "Start test"))
        }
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
        "$number – $title",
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
                "Drehzahl bei etwa 2500 U/min stabil halten · Messung in $remaining s",
                "Hold about 2500 rpm steady · measurement in $remaining s",
            )
        } else {
            tr(
                "Messfenster abgeschlossen · warte auf das Ergebnis …",
                "Measurement window complete · waiting for the result …",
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
) {
    fun tr(de: String, en: String) = if (german) de else en
    val evaluation = evaluateChargeVoltages(result.idleVoltage, result.highVoltage)
    val color = when (evaluation.overall) {
        ChargeVoltageRating.NORMAL -> ChargeGood
        ChargeVoltageRating.LOW -> ChargeWarn
        ChargeVoltageRating.HIGH -> ChargeBad
    }
    val headline = when (evaluation.overall) {
        ChargeVoltageRating.NORMAL -> tr("Ladespannung in Ordnung", "Charging voltage OK")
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
        title = tr("Leerlauf", "Idle"),
        voltage = result.idleVoltage,
        rating = evaluation.idle,
        lowLimit = CHARGE_IDLE_LOW_LIMIT_V,
        german = german,
    )
    ChargeResultCard(
        title = tr("Erhöhte Drehzahl", "Higher engine speed"),
        voltage = result.highVoltage,
        rating = evaluation.highRpm,
        lowLimit = CHARGE_HIGH_RPM_LOW_LIMIT_V,
        german = german,
    )
    Button(onClick = onRepeat, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Text(tr("Erneut testen", "Test again"))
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
        ChargeVoltageRating.NORMAL -> tr("Ergebnis: Spannung in Ordnung", "Result: Voltage OK")
        ChargeVoltageRating.LOW -> tr("Ergebnis: Spannung zu niedrig", "Result: Voltage too low")
        ChargeVoltageRating.HIGH -> tr("Ergebnis: Spannung zu hoch", "Result: Voltage too high")
    }
    val color = when (rating) {
        ChargeVoltageRating.NORMAL -> ChargeGood
        ChargeVoltageRating.LOW -> ChargeWarn
        ChargeVoltageRating.HIGH -> ChargeBad
    }
    Card(colors = CardDefaults.cardColors(containerColor = ChargePanel), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val locale = if (german) Locale.GERMANY else Locale.US
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text("%.2f V".format(locale, voltage), color = color, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
            ChargeVoltageBar(voltage, lowLimit)
            Text(tr("Normalbereich", "Normal range") + " %.1f–%.1f V".format(locale, lowLimit, CHARGE_HIGH_LIMIT_V),
                color = Color.LightGray, fontSize = 13.sp)
            Text(ratingText, color = color, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun ChargeVoltageBar(voltage: Float, lowLimit: Float) {
    Canvas(Modifier.fillMaxWidth().height(30.dp)) {
        val inset = 6.dp.toPx()
        val width = size.width - 2 * inset
        if (width <= 0f) return@Canvas
        fun x(value: Float) = inset + ((value - 11f) / 5f).coerceIn(0f, 1f) * width
        val y = size.height * 0.65f
        val stroke = 10.dp.toPx()
        drawLine(ChargeWarn, Offset(inset, y), Offset(x(lowLimit), y), stroke, cap = StrokeCap.Round)
        drawLine(ChargeBad, Offset(x(CHARGE_HIGH_LIMIT_V), y), Offset(size.width - inset, y), stroke, cap = StrokeCap.Round)
        drawLine(ChargeGood, Offset(x(lowLimit), y), Offset(x(CHARGE_HIGH_LIMIT_V), y), stroke)
        for (limit in listOf(lowLimit, CHARGE_HIGH_LIMIT_V)) {
            drawLine(Color.White, Offset(x(limit), y - 7.dp.toPx()), Offset(x(limit), y + 7.dp.toPx()), 1.dp.toPx())
        }
        val marker = x(voltage)
        drawLine(ChargeAccent, Offset(marker, 2.dp.toPx()), Offset(marker, y), 2.dp.toPx())
        drawCircle(ChargeAccent, 4.dp.toPx(), Offset(marker, y))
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
                        "Keine Ladeaktivität: Prüfen Sie zunächst, ob der Motor läuft und ob das Messgerät aktuelle Werte liefert. Danach können Verkabelung, Sicherungen, Riemen und Lichtmaschine geprüft werden.",
                        "No charging activity: First verify that the engine is running and that the monitor is providing current measurements. Then check wiring, fuses, belt and alternator as appropriate.",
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
                        "Der Test bewertet ausschließlich die gemessenen Ladespannungen. Er ersetzt keine Prüfung von Ladestrom, Wechselspannungsanteil, Verkabelung oder Herstellervorgaben.",
                        "The test evaluates measured charging voltages only. It does not replace checks of charging current, voltage ripple, wiring or manufacturer specifications.",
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
