package de.batterymonitor.app

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun BroadcastDebugScreen(address: String?, pad: PaddingValues, german: Boolean) {
    fun tr(de: String, en: String) = if (german) de else en
    val context = LocalContext.current
    val state by BroadcastDebug.session.collectAsState()
    val session = state.takeIf { it.address.equals(address, true) } ?: DebugSession()
    val clock = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT) }
    fun format(p: DebugPacket) = buildString {
        appendLine("${clock.format(Date(p.time))} · ${p.rssi} dBm")
        appendLine("${p.source} · ${p.result}")
        appendLine("RAW  ${p.raw}")
        p.blocks.forEach { appendLine(it) }
    }
    Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = 12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(enabled = address != null, onClick = { address?.let(BroadcastDebug::toggle) }) {
                Text(if (session.recording) tr("Pause", "Pause") else tr("Aufnehmen", "Record"))
            }
            TextButton(enabled = session.packets.isNotEmpty(), onClick = {
                val text = session.packets.joinToString("\n", prefix = "BM2 $address\n") { format(it) }
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("BM2", text))
            }) { Text(tr("Kopieren", "Copy")) }
            TextButton(onClick = { BroadcastDebug.clear() }) { Text(tr("Löschen", "Clear")) }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text(address ?: tr("Bitte ein Gerät auswählen", "Select a device"), color = MaterialTheme.colorScheme.primary)
                Text(tr("Bis zu 100 Pakete im Arbeitsspeicher, auch im Hintergrund. RAW enthält die Gerätekennung. BM2 zeigt den entschlüsselten Block. [13] ist die Startbewertung.",
                    "Up to 100 packets in memory, including background reception. RAW includes device identity. BM2 shows the decrypted block. [13] is the start rating."), fontSize = 12.sp)
                if (session.recording && session.packets.isEmpty()) Text(tr("Warte auf Broadcast …", "Waiting for broadcast …"))
            }
            items(session.packets) { p ->
                Card(Modifier.fillMaxWidth()) {
                    SelectionContainer {
                        Text(format(p).trimEnd(), Modifier.padding(12.dp), fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp, lineHeight = 17.sp, color = Color.White)
                    }
                }
            }
        }
    }
}
