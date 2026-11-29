package de.batterymonitor.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.produceState
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.batterymonitor.app.ble.BatteryMonitorState
import de.batterymonitor.app.protocol.Bm2Protocol
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlin.math.max

private val HistoryBackground = Color(0xFF07090C)
private val HistoryPanel = Color(0xFF15191F)
private val HistoryPanel2 = Color(0xFF20262E)
private val HistoryAccent = Color(0xFF4AA8FF)
private val HistoryVoltage = Color(0xFF6BCB77)
private val HistorySoc = Color(0xFF4AA8FF)
private val HistoryCursor = Color(0xFFFF6A00)
private val HistoryGrid = Color(0xFF414141)
private val HistoryText = Color(0xFFD8D8D8)
private val HistoryRanges = listOf(1, 7, 15, 30)

@Composable
internal fun HistoryChartScreen(
    state: BatteryMonitorState,
    vm: Bm2ViewModel,
    pad: PaddingValues,
    german: Boolean,
) {
    fun tr(de: String, en: String) = if (german) de else en
    val context = LocalContext.current
    val address = vm.preferredAddress
    val zone = ZoneId.systemDefault()
    val curve = state.socCurve?.voltages?.takeIf {
        state.deviceAddress.equals(address, ignoreCase = true) && it.size == 11
    }
    val points = remember(state.storedHistory, curve, state.deviceAddress, address) {
        if (address != null && state.deviceAddress.equals(address, ignoreCase = true)) {
            storedHistoryChartPoints(state.storedHistory, curve)
        } else {
            emptyList()
        }
    }
    val manualPhase by vm.historyManualSync.collectAsState()
    val sessionActive by vm.historySyncSessionActive.collectAsState()
    var missingConnection by rememberSaveable(address) { mutableStateOf(false) }
    var requested by rememberSaveable(address) { mutableStateOf(false) }
    val lastSync = remember(address, state.historyLastUpdatedMillis, manualPhase, sessionActive) {
        listOfNotNull(vm.lastHistorySyncMillis(), state.historyLastUpdatedMillis.takeIf { state.deviceAddress.equals(address, true) }).maxOrNull()
    }
    val syncLabel = lastSync?.let {
        val locale = if (german) Locale.GERMANY else Locale.US
        java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.MEDIUM, locale).format(Date(it))
    } ?: tr("Noch kein erfolgreicher Abruf", "No completed sync yet")
    val recordedDays = remember(points, zone) { historyRecordedDays(points, zone) }
    val weakStartDays = remember(state.storedHistory, zone) {
        historyWeakStartDays(state.storedHistory, zone)
    }

    var days by rememberSaveable(address) { mutableIntStateOf(1) }
    var showVoltage by rememberSaveable(address) { mutableStateOf(true) }
    var showSoc by rememberSaveable(address) { mutableStateOf(false) }
    var startEpochDay by rememberSaveable(address) { mutableLongStateOf(Long.MIN_VALUE) }
    var showCalendar by rememberSaveable(address) { mutableStateOf(false) }

    LaunchedEffect(address, points.lastOrNull()?.timeMillis) {
        if (startEpochDay == Long.MIN_VALUE && points.isNotEmpty()) {
            startEpochDay = initialHistoryStartDay(points, days, zone, LocalDate.now(zone)).toEpochDay()
        }
    }

    val startDay = if (startEpochDay == Long.MIN_VALUE) {
        initialHistoryStartDay(points, days, zone, LocalDate.now(zone))
    } else {
        LocalDate.ofEpochDay(startEpochDay)
    }
    val visible = remember(points, startDay, days, zone) {
        historyPointsInRange(points, startDay, days, zone)
    }

    val controls: @Composable () -> Unit = {
        HistoryToolbar(startDay, days, german, { startEpochDay = it.toEpochDay() }, { days = it }, { showCalendar = true }, syncLabel = syncLabel)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HistoryCurveChips(german, showVoltage, showSoc, { showVoltage = !showVoltage }, { showSoc = !showSoc })
            Text(
                visible.size.toString() + " " + tr("Messwerte", "samples"),
                modifier = Modifier.weight(1f),
                color = Color.Gray,
                fontSize = 12.sp,
                textAlign = TextAlign.End,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            HistoryFullscreenButton(german) {
                openHistory(context, address, german, startDay, days, showVoltage, showSoc, curve)
            }
        }
    }
    val sync: @Composable () -> Unit = {
        Button(
            onClick = {
                val current = vm.state.value
                if (current.historySyncConnectionAction(address, System.currentTimeMillis()) == HistorySyncConnectionAction.UNAVAILABLE) {
                    missingConnection = true
                    requested = false
                } else {
                    requested = true
                    vm.syncAllHistoryNow()
                }
            },
            enabled = !sessionActive && !state.historyLoading,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(when {
                (sessionActive || state.historyLoading) && manualPhase == HistoryManualSyncPhase.CONNECTING ->
                    tr("Verbinde …", "Connecting …")
                sessionActive || state.historyLoading -> tr("Synchronisiere …", "Syncing …")
                else -> tr("Synchronisieren", "Sync")
            })
        }
        if (requested && manualPhase == HistoryManualSyncPhase.ERROR) {
            Text(tr("Abruf fehlgeschlagen. Bitte Verbindung und Gerätestatus prüfen.",
                "Sync failed. Check the connection and device status."), color = MaterialTheme.colorScheme.error)
        }
    }
    val chart: @Composable (Modifier) -> Unit = { modifier ->
        Card(colors = CardDefaults.cardColors(containerColor = Color.Black), modifier = modifier) {
            HistoryPlot(visible, startDay, days, showVoltage, showSoc, german, zone, Modifier.fillMaxSize().padding(4.dp))
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().padding(pad).background(HistoryBackground).padding(horizontal = 10.dp, vertical = 4.dp)) {
        if (maxWidth > maxHeight && maxWidth >= 540.dp) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) { controls() }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    chart(Modifier.fillMaxWidth().weight(1f))
                    if (state.historyLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    sync()
                }
            }
        } else {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                controls()
                chart(Modifier.fillMaxWidth().weight(1f))
                if (state.historyLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                sync()
            }
        }
    }

    if (missingConnection) {
        AlertDialog(onDismissRequest = { missingConnection = false },
            title = { Text(tr("BM2 nicht in Reichweite", "BM2 out of range")) },
            text = { Text(tr("Vom ausgewählten Gerät wurde kein aktuelles Bluetooth-Signal empfangen.",
                "No recent Bluetooth signal has been received from the selected device.")) },
            confirmButton = { TextButton(onClick = { missingConnection = false }) { Text("OK") } })
    }

    if (showCalendar) {
        HistoryStartDateDialog(
            recordedDays = recordedDays,
            weakStartDays = weakStartDays,
            selectedDay = startDay,
            german = german,
            onSelect = {
                startEpochDay = it.toEpochDay()
                showCalendar = false
            },
            onDismiss = { showCalendar = false },
        )
    }
}

@Composable
private fun HistoryPlot(
    points: List<HistoryChartPoint>,
    startDay: LocalDate,
    days: Int,
    showVoltage: Boolean,
    showSoc: Boolean,
    german: Boolean,
    zone: ZoneId,
    modifier: Modifier = Modifier,
) {
    val startMillis = remember(startDay, zone) {
        startDay.atStartOfDay(zone).toInstant().toEpochMilli()
    }
    val endMillis = remember(startDay, days, zone) {
        startDay.plusDays(days.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
    }
    val touchFormat = remember(german) {
        SimpleDateFormat(if (german) "dd.MM.yyyy HH:mm" else "yyyy-MM-dd HH:mm", Locale.getDefault())
    }
    var selectedPoint by remember(points, startDay, days) { mutableStateOf<HistoryChartPoint?>(null) }

    Box(modifier.background(Color.Black)) {
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(points, startMillis, endMillis, showSoc) {
                    fun choose(x: Float) {
                        val left = 48.dp.toPx()
                        val right = size.width - if (showSoc) 48.dp.toPx() else 10.dp.toPx()
                        if (right <= left || points.isEmpty()) return
                        val fraction = ((x - left) / (right - left)).coerceIn(0f, 1f)
                        val target = startMillis + ((endMillis - startMillis) * fraction).toLong()
                        selectedPoint = nearestHistoryPoint(points, target)
                    }
                    detectTapGestures { choose(it.x) }
                }
                .pointerInput(points, startMillis, endMillis, showSoc) {
                    fun choose(x: Float) {
                        val left = 48.dp.toPx()
                        val right = size.width - if (showSoc) 48.dp.toPx() else 10.dp.toPx()
                        if (right <= left || points.isEmpty()) return
                        val fraction = ((x - left) / (right - left)).coerceIn(0f, 1f)
                        val target = startMillis + ((endMillis - startMillis) * fraction).toLong()
                        selectedPoint = nearestHistoryPoint(points, target)
                    }
                    detectDragGestures(
                        onDragStart = { choose(it.x) },
                        onDrag = { change, _ -> choose(change.position.x) },
                    )
                },
        ) {
            val left = 48.dp.toPx()
            // The value tooltip overlays the plot instead of moving its upper edge.
            val top = 8.dp.toPx()
            val right = size.width - if (showSoc) 48.dp.toPx() else 10.dp.toPx()
            val bottom = size.height - 34.dp.toPx()
            if (right <= left || bottom <= top) return@Canvas

            val observedMax = points.maxOfOrNull { it.voltage } ?: 15f
            val minV = 9f
            val maxV = if (observedMax <= 15f) 15f else 18f
            val labelPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.LTGRAY
                textSize = 10.sp.toPx()
            }

            if (showVoltage) {
                val voltageTicks = if (maxV <= 15f) listOf(9f, 11f, 13f, 15f) else listOf(9f, 12f, 15f, 18f)
                voltageTicks.forEach { level ->
                    val y = bottom - ((level - minV) / (maxV - minV)) * (bottom - top)
                    drawLine(HistoryGrid, Offset(left, y), Offset(right, y), 1.dp.toPx())
                    drawContext.canvas.nativeCanvas.drawText(
                        level.toInt().toString() + "V",
                        3.dp.toPx(),
                        y + 4.dp.toPx(),
                        labelPaint,
                    )
                }
            } else {
                listOf(0f, 0.25f, 0.5f, 0.75f, 1f).forEach { fraction ->
                    val y = bottom - fraction * (bottom - top)
                    drawLine(HistoryGrid, Offset(left, y), Offset(right, y), 1.dp.toPx())
                }
            }

            if (showSoc) {
                listOf(0, 25, 50, 75, 100).forEach { soc ->
                    val y = bottom - (soc / 100f) * (bottom - top)
                    val label = soc.toString() + "%"
                    drawContext.canvas.nativeCanvas.drawText(
                        label,
                        size.width - labelPaint.measureText(label) - 3.dp.toPx(),
                        y + 4.dp.toPx(),
                        labelPaint,
                    )
                }
            }

            if (days == 1) {
                for (hour in 0..24 step 4) {
                    val fraction = hour / 24f
                    val x = left + fraction * (right - left)
                    drawLine(HistoryGrid, Offset(x, top), Offset(x, bottom), 1.dp.toPx())
                    val label = "%02d:00".format(Locale.ROOT, hour)
                    drawContext.canvas.nativeCanvas.drawText(
                        label,
                        (x - labelPaint.measureText(label) / 2f).coerceIn(left, right - labelPaint.measureText(label)),
                        size.height - 6.dp.toPx(),
                        labelPaint,
                    )
                }
            } else {
                val step = when {
                    days <= 7 -> 1
                    days <= 15 -> 3
                    else -> 5
                }
                var offset = 0
                while (offset <= days) {
                    val fraction = offset / days.toFloat()
                    val x = left + fraction * (right - left)
                    drawLine(HistoryGrid, Offset(x, top), Offset(x, bottom), 1.dp.toPx())
                    val day = startDay.plusDays(offset.toLong())
                    val label = if (german) {
                        "%02d.%02d.".format(Locale.ROOT, day.dayOfMonth, day.monthValue)
                    } else {
                        "%02d/%02d".format(Locale.ROOT, day.monthValue, day.dayOfMonth)
                    }
                    drawContext.canvas.nativeCanvas.drawText(
                        label,
                        (x - labelPaint.measureText(label) / 2f).coerceIn(left, right - labelPaint.measureText(label)),
                        size.height - 6.dp.toPx(),
                        labelPaint,
                    )
                    offset += step
                }
            }

            fun xFor(time: Long): Float {
                val fraction = ((time - startMillis).toDouble() / max(1L, endMillis - startMillis).toDouble())
                    .toFloat()
                    .coerceIn(0f, 1f)
                return left + fraction * (right - left)
            }
            fun voltageY(value: Float): Float =
                bottom - ((value.coerceIn(minV, maxV) - minV) / (maxV - minV)) * (bottom - top)
            fun socY(value: Float): Float =
                bottom - (value.coerceIn(0f, 100f) / 100f) * (bottom - top)

            if (showVoltage && points.isNotEmpty()) {
                val path = Path()
                var previous: HistoryChartPoint? = null
                points.forEach { point ->
                    val x = xFor(point.timeMillis)
                    val y = voltageY(point.voltage)
                    if (
                        previous == null ||
                        point.generation != requireNotNull(previous).generation ||
                        point.timeMillis - requireNotNull(previous).timeMillis > HISTORY_SLOT_MILLIS * 2
                    ) {
                        path.moveTo(x, y)
                    } else {
                        path.lineTo(x, y)
                    }
                    previous = point
                }
                drawPath(path, HistoryVoltage, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
            }

            if (showSoc && points.isNotEmpty()) {
                val path = Path()
                var previous: HistoryChartPoint? = null
                points.forEach { point ->
                    val x = xFor(point.timeMillis)
                    val y = socY(point.soc)
                    if (
                        previous == null ||
                        point.generation != requireNotNull(previous).generation ||
                        point.timeMillis - requireNotNull(previous).timeMillis > HISTORY_SLOT_MILLIS * 2
                    ) {
                        path.moveTo(x, y)
                    } else {
                        path.lineTo(x, y)
                    }
                    previous = point
                }
                drawPath(path, HistorySoc, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
            }

            selectedPoint?.let { point ->
                val x = xFor(point.timeMillis)
                drawLine(HistoryCursor, Offset(x, top), Offset(x, bottom), 1.5.dp.toPx())
                if (showVoltage) drawCircle(HistoryCursor, 4.5.dp.toPx(), Offset(x, voltageY(point.voltage)))
                if (showSoc) drawCircle(HistoryCursor, 4.5.dp.toPx(), Offset(x, socY(point.soc)))
            }
        }

        selectedPoint?.let { point ->
            val parts = mutableListOf("≈ " + touchFormat.format(Date(point.timeMillis)))
            if (showVoltage) parts += "%.2f V".format(Locale.US, point.voltage)
            if (showSoc) parts += "%.0f %% SOC".format(Locale.US, point.soc)
            if (point.eventType == 2 || point.eventType == 3) parts += Bm2Protocol.eventName(point.eventType)
            Surface(
                color = HistoryPanel2.copy(alpha = 0.94f),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 4.dp),
            ) {
                Text(
                    parts.joinToString("  ·  "),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    fontSize = 11.sp,
                    color = Color.White,
                )
            }
        }

        if (points.isEmpty()) {
            Text(
                if (german) "Keine Messwerte im gewählten Zeitraum" else "No samples in selected range",
                color = Color.Gray,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        Row(
            Modifier.align(Alignment.BottomStart).padding(start = 52.dp, bottom = 23.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (showVoltage) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).background(HistoryVoltage, CircleShape))
                    Spacer(Modifier.width(4.dp))
                    Text(if (german) "Spannung" else "Voltage", color = HistoryText, fontSize = 9.sp)
                }
            }
            if (showSoc) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).background(HistorySoc, CircleShape))
                    Spacer(Modifier.width(4.dp))
                    Text("SOC*", color = HistoryText, fontSize = 9.sp)
                }
            }
        }
    }
}

@Composable
private fun HistoryStartDateDialog(
    recordedDays: Set<LocalDate>,
    weakStartDays: Set<LocalDate>,
    selectedDay: LocalDate,
    german: Boolean,
    onSelect: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    fun tr(de: String, en: String) = if (german) de else en
    val today = LocalDate.now()
    val initialMonth = YearMonth.from(selectedDay)
    var monthText by rememberSaveable { mutableStateOf(initialMonth.toString()) }
    val month = YearMonth.parse(monthText)
    val earliest = recordedDays.minOrNull() ?: selectedDay
    val latest = maxOf(recordedDays.maxOrNull() ?: selectedDay, today, selectedDay)
    val firstMonth = minOf(YearMonth.from(earliest), initialMonth)
    val lastMonth = maxOf(YearMonth.from(latest), initialMonth)
    val cells = remember(month) { tripCalendarCells(month) }
    val monthFormat = remember(german) {
        DateTimeFormatter.ofPattern("MMMM uuuu", if (german) Locale.GERMAN else Locale.ENGLISH)
    }
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.88f).dp

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = HistoryPanel,
            modifier = Modifier
                .padding(horizontal = 12.dp)
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .heightIn(max = maxHeight),
        ) {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        tr("Starttag auswählen", "Select start day"),
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f).padding(start = 4.dp).semantics { heading() },
                    )
                    TextButton(onClick = onDismiss) {
                        Text(tr("Schließen", "Close"), fontSize = 13.sp)
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { monthText = month.minusMonths(1).toString() },
                        enabled = month > firstMonth,
                        modifier = Modifier.semantics {
                            contentDescription = tr("Vorheriger Monat", "Previous month")
                        },
                    ) {
                        Text("‹", fontSize = 30.sp, color = if (month > firstMonth) HistoryAccent else Color.DarkGray)
                    }
                    Text(
                        month.format(monthFormat),
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    IconButton(
                        onClick = { monthText = month.plusMonths(1).toString() },
                        enabled = month < lastMonth,
                        modifier = Modifier.semantics {
                            contentDescription = tr("Nächster Monat", "Next month")
                        },
                    ) {
                        Text("›", fontSize = 30.sp, color = if (month < lastMonth) HistoryAccent else Color.DarkGray)
                    }
                }

                val weekdays = if (german) listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")
                else listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    weekdays.forEach {
                        Text(
                            it,
                            Modifier.weight(1f),
                            textAlign = TextAlign.Center,
                            fontSize = 12.sp,
                            color = Color.Gray,
                        )
                    }
                }

                cells.chunked(7).forEach { week ->
                    Row(Modifier.fillMaxWidth()) {
                        week.forEach { day ->
                            if (day == null) {
                                Spacer(Modifier.weight(1f).height(48.dp))
                            } else {
                                val hasRecords = day in recordedDays
                                val hasWeakStart = day in weakStartDays
                                val isSelected = day == selectedDay
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .padding(2.dp)
                                        .background(
                                            if (isSelected) HistoryAccent else Color.Transparent,
                                            RoundedCornerShape(10.dp),
                                        )
                                        .then(
                                            if (day == today) Modifier.border(
                                                1.dp,
                                                HistoryAccent.copy(alpha = 0.65f),
                                                RoundedCornerShape(10.dp),
                                            ) else Modifier,
                                        )
                                        .clickable(role = Role.Button, onClick = { onSelect(day) })
                                        .semantics(mergeDescendants = true) {
                                            contentDescription = buildString {
                                                append(formatTripDay(day))
                                                append(", ")
                                                append(
                                                    when {
                                                        hasWeakStart -> tr("auffälliger Start unter 9,60 Volt", "weak start below 9.60 volts")
                                                        hasRecords -> tr("Messwerte vorhanden", "samples available")
                                                        else -> tr("keine Messwerte", "no samples")
                                                    },
                                                )
                                            }
                                            selected = isSelected
                                        }
                                        .padding(vertical = 5.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Text(
                                        day.dayOfMonth.toString(),
                                        fontSize = 15.sp,
                                        fontWeight = if (hasRecords) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (isSelected) Color.Black else Color.White,
                                    )
                                    Spacer(Modifier.height(3.dp))
                                    Box(
                                        Modifier.size(6.dp).background(
                                            when {
                                                hasWeakStart -> Color(0xFFFF3B30)
                                                !hasRecords -> Color.Transparent
                                                isSelected -> Color.Black
                                                else -> HistoryAccent
                                            },
                                            CircleShape,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }

                Column(
                    Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).background(HistoryAccent, CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Text(tr("Tage mit Messwerten", "Days with samples"), color = Color.LightGray, fontSize = 12.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).background(Color(0xFFFF3B30), CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Text(tr("Startspannung unter 9,60 V", "Cranking voltage below 9.60 V"), color = Color.LightGray, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

class HistoryFullscreenActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.BLACK
        window.navigationBarColor = android.graphics.Color.BLACK

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = HistoryAccent,
                    background = HistoryBackground,
                    surface = HistoryPanel,
                ),
            ) {
                val address = intent.getStringExtra(EXTRA_ADDRESS)
                val stored by produceState<List<StoredHistoryPoint>>(emptyList(), address) {
                    if (address != null) value = withContext(Dispatchers.IO) {
                        HistoryStore(applicationContext).use { it.loadPoints(address) }
                    }
                }
                val all = remember(stored) { storedHistoryChartPoints(stored, intent.getFloatArrayExtra(EXTRA_CURVE)?.toList()) }
                val zone = ZoneId.systemDefault()
                val recorded = remember(all) { historyRecordedDays(all, zone) }
                val weak = remember(stored) { historyWeakStartDays(stored, zone) }
                var days by rememberSaveable { mutableIntStateOf(intent.getIntExtra(EXTRA_DAYS, 1)) }
                var epoch by rememberSaveable { mutableLongStateOf(intent.getLongExtra(EXTRA_START_DAY, Long.MIN_VALUE)) }
                val day = if (epoch == Long.MIN_VALUE) initialHistoryStartDay(all, days, zone, LocalDate.now(zone)) else LocalDate.ofEpochDay(epoch)
                val visible = remember(all, day, days) { historyPointsInRange(all, day, days, zone) }
                val german = intent.getBooleanExtra(EXTRA_GERMAN, true)
                var showVoltage by rememberSaveable { mutableStateOf(intent.getBooleanExtra(EXTRA_VOLTAGE, true)) }
                var showSoc by rememberSaveable { mutableStateOf(intent.getBooleanExtra(EXTRA_SOC, false)) }
                var calendar by rememberSaveable { mutableStateOf(false) }
                Column(Modifier.fillMaxSize().background(HistoryBackground).safeDrawingPadding().padding(horizontal = 8.dp)) {
                    HistoryToolbar(day, days, german, { epoch = it.toEpochDay() }, { days = it }, { calendar = true }, back = { finish() },
                        curves = {
                            var expanded by remember { mutableStateOf(false) }
                            Box {
                                TextButton(onClick = { expanded = true }) { Text(if (german) "Kurven ▾" else "Curves ▾") }
                                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                    DropdownMenuItem(text = { Text(if (german) "Spannung" else "Voltage") },
                                        leadingIcon = { androidx.compose.material3.Checkbox(showVoltage, null) },
                                        enabled = !showVoltage || showSoc, onClick = { showVoltage = !showVoltage })
                                    DropdownMenuItem(text = { Text("SOC") },
                                        leadingIcon = { androidx.compose.material3.Checkbox(showSoc, null) },
                                        enabled = !showSoc || showVoltage, onClick = { showSoc = !showSoc })
                                }
                            }
                        })
                    HistoryPlot(visible, day, days, showVoltage, showSoc, german, zone, Modifier.fillMaxWidth().weight(1f))
                }
                if (calendar) HistoryStartDateDialog(recorded, weak, day, german, {
                    epoch = it.toEpochDay()
                    calendar = false
                }, { calendar = false })
            }
        }
    }

    companion object {
        const val EXTRA_ADDRESS = "address"
        const val EXTRA_CURVE = "curve"
        const val EXTRA_START_DAY = "start_day"
        const val EXTRA_DAYS = "days"
        const val EXTRA_VOLTAGE = "voltage"
        const val EXTRA_SOC = "soc"
        const val EXTRA_GERMAN = "german"
    }
}

private fun openHistory(context: android.content.Context, address: String?, german: Boolean, day: LocalDate? = null,
    days: Int = 1, voltage: Boolean = true, soc: Boolean = false, curve: List<Float>? = null) {
    context.startActivity(Intent(context, HistoryFullscreenActivity::class.java).apply {
        putExtra(HistoryFullscreenActivity.EXTRA_ADDRESS, address)
        putExtra(HistoryFullscreenActivity.EXTRA_GERMAN, german)
        putExtra(HistoryFullscreenActivity.EXTRA_DAYS, days)
        putExtra(HistoryFullscreenActivity.EXTRA_VOLTAGE, voltage)
        putExtra(HistoryFullscreenActivity.EXTRA_SOC, soc)
        day?.let { putExtra(HistoryFullscreenActivity.EXTRA_START_DAY, it.toEpochDay()) }
        curve?.let { putExtra(HistoryFullscreenActivity.EXTRA_CURVE, it.toFloatArray()) }
    })
}

@Composable
private fun HistoryFullscreenButton(german: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = modifier) {
        Icon(painterResource(R.drawable.ic_fullscreen), if (german) "History im Vollbild öffnen" else "Open history in fullscreen", tint = HistoryAccent)
    }
}

@Composable
private fun HistoryToolbar(day: LocalDate, days: Int, german: Boolean, selectDay: (LocalDate) -> Unit,
    selectDays: (Int) -> Unit, calendar: () -> Unit, back: (() -> Unit)? = null, syncLabel: String? = null,
    curves: (@Composable () -> Unit)? = null) {
    fun tr(de: String, en: String) = if (german) de else en
    fun range(n: Int) = if (n == 1) tr("1 Tag", "1 day") else "$n " + tr("Tage", "days")
    var menu by remember { mutableStateOf(false) }
    var help by rememberSaveable { mutableStateOf(false) }
    val dateControls: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            IconButton(onClick = { selectDay(day.minusDays(days.toLong())) }, modifier = Modifier.semantics { contentDescription = tr("Vorheriger Zeitraum", "Previous period") }) { Text("‹", fontSize = 26.sp, color = HistoryText) }
            TextButton(onClick = calendar) { Text(formatHistoryRange(day, days, german), fontSize = 14.sp) }
            IconButton(onClick = { selectDay(day.plusDays(days.toLong())) }, modifier = Modifier.semantics { contentDescription = tr("Nächster Zeitraum", "Next period") }) { Text("›", fontSize = 26.sp, color = HistoryText) }
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (back == null) 4.dp else 0.dp)) {
        if (back == null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Spannungsverlauf", "Voltage history"), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                TestHelpButton(tr("Hilfe zum Spannungsverlauf", "Voltage history help")) { help = true }
            }
        }
        if (syncLabel != null) Text(tr("Letzter Abruf: ", "Last sync: ") + syncLabel, color = Color.LightGray, fontSize = 13.sp)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (back != null) TextButton(onClick = back) {
                Icon(painterResource(R.drawable.ic_arrow_back), null, tint = HistoryText)
                Text(tr("Zurück", "Back"), color = HistoryText)
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { dateControls() }
            curves?.invoke()
            Box {
                TextButton(onClick = { menu = true }) { Text(range(days) + " ▾") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    HistoryRanges.forEach { n -> DropdownMenuItem(text = { Text(range(n)) }, onClick = { selectDays(n); menu = false }) }
                }
            }
        }
    }
    if (help) AlertDialog(onDismissRequest = { help = false }, title = { Text(tr("Spannungsverlauf", "Voltage history")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("Aufzeichnung", "Recording"), fontWeight = FontWeight.Bold)
                Text(tr("Der BM2 speichert etwa alle zwei Minuten einen Spannungswert. Tippe auf das Datum, um einen Tag mit Messwerten auszuwählen. Durch Antippen der Kurve liest du einzelne Werte ab.",
                    "The BM2 stores a voltage reading about every two minutes. Tap the date to choose a recorded day. Tap the curve to inspect a reading."))
                Text(tr("Kurzer Einbruch", "Brief dip"), fontWeight = FontWeight.Bold)
                Text(tr("Ein einzelner tiefer Wert kann beim Motorstart entstehen. Die Startkurve zeigt den kurzen Spannungseinbruch genauer.",
                    "A single low reading may coincide with engine start. The cranking curve shows the brief dip in more detail."))
                Text(tr("Mehrere Werte unter 12 V", "Several readings below 12 V"), fontWeight = FontWeight.Bold)
                Text(tr("Achte bei einer 12-V-Bleibatterie darauf, ob Verbraucher wie Licht oder Lüftung eingeschaltet waren. Bleibt die Ruhespannung auch nach mehreren Stunden niedrig, lass den Batteriezustand prüfen.",
                    "For a 12 V lead-acid battery, check whether lights or ventilation were running. If resting voltage stays low after several hours, have the battery checked."))
                Text(tr("Der angezeigte SOC wird aus Spannung und Kennlinie geschätzt.", "The displayed SOC is estimated from voltage and the battery curve."))
            }
        }, confirmButton = { TextButton(onClick = { help = false }) { Text(tr("Schließen", "Close")) } })
}

@Composable
private fun HistoryCurveChips(german: Boolean, voltage: Boolean, soc: Boolean, toggleVoltage: () -> Unit, toggleSoc: () -> Unit) {
    FilterChip(selected = voltage, onClick = { if (!voltage || soc) toggleVoltage() },
        label = { Text(if (german) "Spannung" else "Voltage") })
    FilterChip(selected = soc, onClick = { if (!soc || voltage) toggleSoc() }, label = { Text("SOC") })
}
