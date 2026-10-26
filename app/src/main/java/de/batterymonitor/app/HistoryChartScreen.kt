package de.batterymonitor.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
        if (startEpochDay == Long.MIN_VALUE) {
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

    Column(
        Modifier
            .fillMaxSize()
            .padding(pad)
            .background(HistoryBackground)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedButton(
            onClick = { showCalendar = true },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(formatHistoryRange(startDay, days, german), maxLines = 1, fontSize = 12.sp)
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HistoryRanges.forEach { range ->
                FilterChip(
                    selected = days == range,
                    onClick = {
                        if (startEpochDay == Long.MIN_VALUE) {
                            startEpochDay = initialHistoryStartDay(points, range, zone, LocalDate.now(zone)).toEpochDay()
                        }
                        days = range
                    },
                    label = {
                        val label = if (range == 1) tr("1 Tag", "1 day") else tr(range.toString() + " Tage", range.toString() + " days")
                        Text(label, fontSize = 11.sp)
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = showVoltage,
                onClick = { if (!showVoltage || showSoc) showVoltage = !showVoltage },
                label = { Text(tr("Spannung", "Voltage")) },
            )
            FilterChip(
                selected = showSoc,
                onClick = { if (!showSoc || showVoltage) showSoc = !showSoc },
                label = { Text("SOC") },
            )
            Spacer(Modifier.weight(1f))
            Text(
                visible.size.toString() + " " + tr("Messwerte", "samples"),
                color = Color.Gray,
                fontSize = 12.sp,
            )
        }

        if (state.historyLoading) LinearProgressIndicator(Modifier.fillMaxWidth())

        Card(
            colors = CardDefaults.cardColors(containerColor = Color.Black),
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
        ) {
            Box(Modifier.fillMaxSize()) {
                HistoryPlot(
                    points = visible,
                    startDay = startDay,
                    days = days,
                    showVoltage = showVoltage,
                    showSoc = showSoc,
                    german = german,
                    zone = zone,
                    modifier = Modifier.fillMaxSize().padding(4.dp),
                )
                TextButton(
                    onClick = {
                        context.startActivity(
                            Intent(context, HistoryFullscreenActivity::class.java)
                                .putExtra(HistoryFullscreenActivity.EXTRA_START_DAY, startDay.toEpochDay())
                                .putExtra(HistoryFullscreenActivity.EXTRA_DAYS, days)
                                .putExtra(HistoryFullscreenActivity.EXTRA_VOLTAGE, showVoltage)
                                .putExtra(HistoryFullscreenActivity.EXTRA_SOC, showSoc)
                                .putExtra(HistoryFullscreenActivity.EXTRA_GERMAN, german),
                        )
                    },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .semantics { contentDescription = tr("Diagramm im Vollbild öffnen", "Open chart fullscreen") },
                ) {
                    Text("🔍", fontSize = 20.sp, color = Color.White)
                }
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = { vm.readHistory(null) },
                enabled = state.connected && !state.historyLoading,
                modifier = Modifier.weight(1f),
            ) {
                Text(tr("Synchronisieren", "Sync"))
            }
            if (!state.connected) {
                OutlinedButton(onClick = vm::connectPreferred, modifier = Modifier.weight(1f)) {
                    Text(tr("Verbinden", "Connect"))
                }
            }
        }

        Text(
            if (german) {
                "History: 2-Minuten-Raster. SOC* wird beim Sync aus der frisch gelesenen E9-Kennlinie berechnet und gespeichert."
            } else {
                "History uses a 2-minute raster. SOC* is calculated and stored at sync time from the freshly read E9 curve."
            },
            color = Color.Gray,
            fontSize = 10.sp,
        )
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
            val top = 34.dp.toPx()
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
    private val vm: Bm2ViewModel by viewModels()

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
                val state by vm.state.collectAsState()
                val startDay = LocalDate.ofEpochDay(
                    intent.getLongExtra(EXTRA_START_DAY, LocalDate.now().toEpochDay()),
                )
                val days = intent.getIntExtra(EXTRA_DAYS, 1).coerceIn(1, 30)
                val showVoltage = intent.getBooleanExtra(EXTRA_VOLTAGE, true)
                val showSoc = intent.getBooleanExtra(EXTRA_SOC, false)
                val german = intent.getBooleanExtra(
                    EXTRA_GERMAN,
                    Locale.getDefault().language.equals("de", true),
                )
                val address = vm.preferredAddress
                val curve = state.socCurve?.voltages?.takeIf {
                    state.deviceAddress.equals(address, ignoreCase = true) && it.size == 11
                }
                val all = remember(
                    state.storedHistory,
                    curve,
                    state.deviceAddress,
                    address,
                ) {
                    if (address != null && state.deviceAddress.equals(address, true)) {
                        storedHistoryChartPoints(state.storedHistory, curve)
                    } else {
                        emptyList()
                    }
                }
                val visible = remember(all, startDay, days) {
                    historyPointsInRange(all, startDay, days, ZoneId.systemDefault())
                }

                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    HistoryPlot(
                        points = visible,
                        startDay = startDay,
                        days = days,
                        showVoltage = showVoltage,
                        showSoc = showSoc,
                        german = german,
                        zone = ZoneId.systemDefault(),
                        modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                    TextButton(onClick = { finish() }, modifier = Modifier.align(Alignment.TopEnd)) {
                        Text("✕", color = Color.White, fontSize = 22.sp)
                    }
                    Text(
                        formatHistoryRange(startDay, days, german),
                        modifier = Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 8.dp),
                        color = Color.LightGray,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }

    companion object {
        const val EXTRA_START_DAY = "start_day"
        const val EXTRA_DAYS = "days"
        const val EXTRA_VOLTAGE = "voltage"
        const val EXTRA_SOC = "soc"
        const val EXTRA_GERMAN = "german"
    }
}
