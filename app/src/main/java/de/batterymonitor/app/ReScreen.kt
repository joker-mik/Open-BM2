package de.batterymonitor.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.batterymonitor.app.ble.BatteryMonitorState
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val ReBackground = Color(0xFF07090C)
private val RePanel = Color(0xFF15191F)
private val RePanel2 = Color(0xFF20262E)
private val ReGood = Color(0xFF6BCB77)
private val ReWarn = Color(0xFFFFB14A)
private val ReAccent = Color(0xFF4AA8FF)

@Composable
internal fun ReScreen(state: BatteryMonitorState, innerPadding: PaddingValues) {
    var nowMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMillis = System.currentTimeMillis()
            delay(100L)
        }
    }

    val live = state.live

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding).background(ReBackground),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = RePanel), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("RE · Testmonitor", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(formatReClock(nowMillis), style = MaterialTheme.typography.headlineMedium, fontFamily = FontFamily.Monospace, color = ReAccent, fontWeight = FontWeight.Bold)
                    Text("Verborgener Diagnosebereich · nicht die normale Startansicht", style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
                }
            }
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = RePanel), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("F5 · Rohzustand", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (live == null) {
                        Text("Noch kein F5 empfangen", color = ReWarn)
                    } else {
                        ReValueRow("Spannung", String.format(Locale.US, "%.2f V", live.voltage))
                        ReValueRow("Status raw", "${live.status} · ${reStatusLabel(live.status)}")
                        ReValueRow("SOC", "${live.soc} %")
                        ReValueRow("activityFlag", "${live.activityFlag} · ${reActivityLabel(live.activityFlag)}", highlight = true)
                        ReValueRow("timeB", "${live.timeB} · ${String.format(Locale.US, "%.2f", live.timeB / 25f)} s @25 Hz")
                        ReValueRow("timeC", "${live.timeC} · ${String.format(Locale.US, "%.2f", live.timeC / 25f)} s @25 Hz")
                    }
                }
            }
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = RePanel2), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Verbindung", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    ReValueRow("GATT", if (state.connected) "verbunden" else "getrennt")
                    ReValueRow("Gerät", state.deviceAddress ?: "-")
                    ReValueRow("Status", state.statusText)
                }
            }
        }

        item {
            Text("activityFlag bleibt bewusst ein BM2-Rohzustand. Es ist weder ein direktes Bewegungsbit noch ein sicherer Motorlaufnachweis.", style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
        }
    }
}

@Composable
private fun ReValueRow(label: String, value: String, highlight: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Color.LightGray)
        Text(value, fontFamily = FontFamily.Monospace, fontWeight = if (highlight) FontWeight.Bold else FontWeight.Normal, color = if (highlight) ReGood else Color.White)
    }
}

private fun reStatusLabel(status: Int): String = when (status) {
    1 -> "normal / nicht ladend"
    2 -> "Batterie niedrig"
    3 -> "Batterie leer"
    4 -> "Ladung erkannt"
    else -> "unbekannt"
}

private fun reActivityLabel(flag: Int): String = when (flag) {
    0 -> "inaktiv"
    1 -> "aktiv"
    else -> "unbekannt"
}

private fun formatReClock(timeMillis: Long): String = SimpleDateFormat("HH:mm:ss.SSS", Locale.GERMANY).format(Date(timeMillis))
