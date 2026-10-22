package de.batterymonitor.app

import android.graphics.Paint as AndroidPaint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.batterymonitor.app.ble.crankStatusLabel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

private val CrankPanel = Color(0xFF15191F)
private val CrankTrack = Color(0xFF2A323D)
private val CrankGood = Color(0xFF6BCB77)
private val CrankWarn = Color(0xFFFFB14A)
private val CrankMuted = Color(0xFFA9B3C1)
private const val NORMAL_CRANK_VOLTAGE = 9.60f

/** The BM2 result value and status are independent of the sampled curve minimum. */
@Composable
internal fun CrankResultPage(item: StoredCrankTest, german: Boolean, modifier: Modifier = Modifier) {
    val locale = if (german) Locale.GERMANY else Locale.UK
    val density = LocalDensity.current
    val resultColor = when (item.status) {
        1 -> CrankGood
        2 -> CrankWarn
        else -> CrankMuted
    }
    val fetchedAt = remember(item.fetchedAtMillis, german) {
        if (item.fetchedAtMillis > 0L) {
            SimpleDateFormat(if (german) "dd.MM.yyyy · HH:mm:ss" else "dd MMM yyyy · HH:mm:ss", locale)
                .format(Date(item.fetchedAtMillis))
        } else "–"
    }
    var headerHeight by remember(item.fetchedAtMillis, german) { mutableStateOf(0.dp) }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val availableHeight = if (constraints.hasBoundedHeight) maxHeight else 600.dp
        val chartHeight = (availableHeight - headerHeight - 16.dp)
            .coerceAtLeast(240.dp * density.fontScale.coerceIn(1f, 2f))
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().onSizeChanged { headerHeight = with(density) { it.height.toDp() } },
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        if (german) "Zeitpunkt des Abrufs" else "Retrieved at",
                        color = CrankMuted,
                        fontSize = 12.sp,
                    )
                    Text(fetchedAt, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    if (!item.isCompleteE6) {
                        Text(
                            if (german) "Frühere Teilaufzeichnung · erneut abrufen" else "Earlier partial recording · read again",
                            color = CrankWarn,
                            fontSize = 12.sp,
                        )
                    }
                }
                CrankVoltageCard(item.crankVoltage, item.status, german, resultColor)
            }
            CrankCurveChart(item.curve, german, resultColor, Modifier.fillMaxWidth().height(chartHeight))
        }
    }
}

@Composable
private fun CrankVoltageCard(voltage: Float, status: Int, german: Boolean, resultColor: Color) {
    val locale = if (german) Locale.GERMANY else Locale.UK
    val measured = voltage.takeIf { it.isFinite() && it >= 0f }
    val rangeMax = maxOf(16f, measured?.let { ceil(it.toDouble()).toFloat() } ?: 16f)
    val fraction = measured?.div(rangeMax)?.coerceIn(0f, 1f)
    val normalStart = NORMAL_CRANK_VOLTAGE / rangeMax
    val valueLabel = measured?.let { "%.2f V".format(locale, it) } ?: "–"

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = CrankPanel),
        shape = RoundedCornerShape(22.dp),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (german) "Startspannung" else "Cranking voltage", color = CrankMuted, fontSize = 14.sp)
            Text(crankStatusLabel(status, german), color = resultColor, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                CrankValueMarker(valueLabel, fraction ?: 0f, resultColor)
                Canvas(Modifier.fillMaxWidth().height(45.dp)) {
                    val trackTop = 14.dp.toPx()
                    val trackHeight = 15.dp.toPx()
                    val radius = CornerRadius(trackHeight / 2f)
                    drawRoundRect(CrankTrack, Offset(0f, trackTop), Size(size.width, trackHeight), radius)
                    if (fraction != null) {
                        val markerX = size.width * fraction
                        val fillWidth = markerX.coerceAtLeast(0f)
                        if (fillWidth > 0f) {
                            drawRoundRect(
                                Brush.horizontalGradient(listOf(resultColor.copy(alpha = 0.65f), resultColor)),
                                Offset(0f, trackTop), Size(fillWidth, trackHeight), radius,
                            )
                        }
                        val triangleHalfWidth = 5.dp.toPx()
                        val arrowX = markerX.coerceIn(triangleHalfWidth, (size.width - triangleHalfWidth).coerceAtLeast(triangleHalfWidth))
                        drawPath(Path().apply {
                            moveTo(arrowX - triangleHalfWidth, 0f)
                            lineTo(arrowX + triangleHalfWidth, 0f)
                            lineTo(arrowX, 8.dp.toPx())
                            close()
                        }, resultColor)
                    }
                    val normalX = size.width * normalStart
                    val bracketY = 38.dp.toPx()
                    val bracketEnd = size.width - 1.dp.toPx()
                    val lineColor = CrankMuted.copy(alpha = 0.65f)
                    drawLine(lineColor, Offset(normalX, bracketY), Offset(bracketEnd, bracketY), 1.dp.toPx())
                    drawLine(lineColor, Offset(normalX, bracketY - 4.dp.toPx()), Offset(normalX, bracketY + 4.dp.toPx()), 1.dp.toPx())
                    drawLine(lineColor, Offset(bracketEnd, bracketY - 4.dp.toPx()), Offset(bracketEnd, bracketY + 4.dp.toPx()), 1.dp.toPx())
                }
                Text(
                    if (german) "Normalbereich ab 9,60 V" else "Normal range from 9.60 V",
                    modifier = Modifier.fillMaxWidth(),
                    color = CrankMuted,
                    fontSize = 12.sp,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

/** Keep the label centred over its marker, including near both ends of the bar. */
@Composable
private fun CrankValueMarker(label: String, fraction: Float, color: Color) {
    Layout(
        modifier = Modifier.fillMaxWidth(),
        content = {
            Text(label, color = color, fontSize = 30.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        },
    ) { measurables, constraints ->
        val labelPlaceable = measurables.single().measure(constraints.copy(minWidth = 0, minHeight = 0))
        val width = constraints.maxWidth
        val x = (width * fraction - labelPlaceable.width / 2f).roundToInt()
            .coerceIn(0, (width - labelPlaceable.width).coerceAtLeast(0))
        layout(width, labelPlaceable.height) { labelPlaceable.placeRelative(x, 0) }
    }
}

@Composable
private fun CrankCurveChart(values: List<Float>, german: Boolean, resultColor: Color, modifier: Modifier) {
    val locale = if (german) Locale.GERMANY else Locale.UK
    val valid = remember(values) { values.mapIndexedNotNull { index, voltage -> voltage.takeIf { it.isFinite() }?.let { index to it } } }
    val minimum = valid.minByOrNull { it.second }
    val maximum = valid.maxOfOrNull { it.second }
    val segments = remember(values) {
        buildList<List<Pair<Int, Float>>> {
            var current = mutableListOf<Pair<Int, Float>>()
            values.forEachIndexed { index, voltage ->
                if (voltage.isFinite()) current.add(index to voltage)
                else if (current.isNotEmpty()) { add(current); current = mutableListOf() }
            }
            if (current.isNotEmpty()) add(current)
        }
    }
    val minimumLabel = minimum?.second?.let { "%.2f V".format(locale, it) }
    val description = if (minimumLabel == null) {
        if (german) "Keine Kurvendaten empfangen" else "No curve data received"
    } else {
        if (german) "Spannungsverlauf, ${valid.size} Messpunkte, Kurvenminimum $minimumLabel"
        else "Voltage curve, ${valid.size} samples, curve minimum $minimumLabel"
    }

    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = CrankPanel),
        shape = RoundedCornerShape(22.dp),
    ) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (german) "Spannungsverlauf" else "Voltage curve", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            if (minimumLabel != null) {
                Text(
                    "${if (german) "Kurvenminimum" else "Curve minimum"} $minimumLabel",
                    color = CrankMuted,
                    fontSize = 12.sp,
                )
            }
            if (valid.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(description, color = CrankMuted, textAlign = TextAlign.Center)
                }
            } else {
                Canvas(Modifier.fillMaxWidth().weight(1f).semantics { contentDescription = description }) {
                    val minimumPoint = minimum ?: return@Canvas
                    val rawMinimum = minimumPoint.second
                    val rawMaximum = maximum ?: rawMinimum
                    val span = (rawMaximum - rawMinimum).coerceAtLeast(1f)
                    val step = chartStep(span / 4f)
                    val lowerBound = floor((rawMinimum - span * 0.08f) / step) * step
                    val minV = if (rawMinimum >= 0f) lowerBound.coerceAtLeast(0f) else lowerBound
                    val maxV = (ceil((rawMaximum + span * 0.10f) / step) * step).coerceAtLeast(minV + step)
                    val tickCount = ((maxV - minV) / step).roundToInt().coerceIn(1, 12)
                    val ticks = (0..tickCount).map { minV + it * step }
                    val tickLabels = ticks.map { if (step >= 1f) "%.0f".format(locale, it) else "%.1f".format(locale, it) }
                    val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                        color = CrankMuted.toArgb()
                        textSize = 11.sp.toPx()
                    }
                    val labelHeight = paint.fontMetrics.descent - paint.fontMetrics.ascent
                    val left = (tickLabels.maxOfOrNull { paint.measureText(it) } ?: 0f) + 9.dp.toPx()
                    val right = size.width - 6.dp.toPx()
                    val top = labelHeight + 5.dp.toPx()
                    val bottom = size.height - labelHeight - 10.dp.toPx()
                    if (right <= left || bottom <= top) return@Canvas
                    fun x(index: Int) = left + (right - left) * index / (values.size - 1).coerceAtLeast(1).toFloat()
                    fun y(value: Float) = bottom - (bottom - top) * (value - minV) / (maxV - minV)

                    drawContext.canvas.nativeCanvas.drawText("V", 0f, -paint.fontMetrics.ascent, paint)
                    ticks.forEachIndexed { index, tick ->
                        val tickY = y(tick)
                        drawLine(Color.White.copy(alpha = 0.08f), Offset(left, tickY), Offset(right, tickY), 1.dp.toPx())
                        drawContext.canvas.nativeCanvas.drawText(
                            tickLabels[index],
                            left - 7.dp.toPx() - paint.measureText(tickLabels[index]),
                            tickY - (paint.fontMetrics.ascent + paint.fontMetrics.descent) / 2f,
                            paint,
                        )
                    }
                    listOf(0, (values.lastIndex / 2).coerceAtLeast(0), values.lastIndex).distinct().forEach { index ->
                        val label = (index + 1).toString()
                        val labelX = (x(index) - paint.measureText(label) / 2f)
                            .coerceIn(0f, (size.width - paint.measureText(label)).coerceAtLeast(0f))
                        drawContext.canvas.nativeCanvas.drawText(label, labelX, bottom + 7.dp.toPx() - paint.fontMetrics.ascent, paint)
                    }
                    segments.forEach { segment ->
                        val curve = Path().apply {
                            segment.forEachIndexed { position, point ->
                                if (position == 0) moveTo(x(point.first), y(point.second))
                                else lineTo(x(point.first), y(point.second))
                            }
                        }
                        if (segment.size > 1) {
                            val area = Path().apply {
                                addPath(curve)
                                lineTo(x(segment.last().first), bottom)
                                lineTo(x(segment.first().first), bottom)
                                close()
                            }
                            drawPath(area, Brush.verticalGradient(listOf(resultColor.copy(alpha = 0.22f), resultColor.copy(alpha = 0.02f)), startY = top, endY = bottom))
                            drawPath(curve, resultColor, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                        } else {
                            drawCircle(resultColor, 3.dp.toPx(), Offset(x(segment.first().first), y(segment.first().second)))
                        }
                    }
                    val minPoint = Offset(x(minimumPoint.first), y(minimumPoint.second))
                    drawCircle(resultColor.copy(alpha = 0.18f), 7.dp.toPx(), minPoint)
                    drawCircle(resultColor, 3.5.dp.toPx(), minPoint)
                }
                Text(
                    if (german) "Messpunkt" else "Sample",
                    modifier = Modifier.fillMaxWidth(),
                    color = CrankMuted,
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private fun chartStep(target: Float): Float = when {
    target <= 0.5f -> 0.5f
    target <= 1f -> 1f
    target <= 2f -> 2f
    target <= 5f -> 5f
    else -> ceil(target / 10f) * 10f
}
