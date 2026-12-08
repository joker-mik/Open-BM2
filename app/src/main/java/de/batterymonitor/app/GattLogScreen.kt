package de.batterymonitor.app

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
internal fun GattLogScreen(pad: PaddingValues, german: Boolean) {
    val context = LocalContext.current
    val entries by produceState(GattOpenLog.snapshot()) {
        while (true) {
            value = GattOpenLog.snapshot()
            delay(1_000L)
        }
    }
    Column(
        Modifier.fillMaxSize().padding(pad).background(Color(0xFF07090C)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(if (german) "Letzte 3 Minuten · nur neue GATT-Verbindungen" else "Last 3 minutes · new GATT connections only",
            fontSize = 14.sp, color = Color.LightGray)
        OutlinedButton(
            onClick = {
                val text = GattOpenLog.snapshot().joinToString("\n") { it.line(german) }
                if (text.isNotEmpty()) {
                    context.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText("GATT-Log", text))
                }
            },
            enabled = entries.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (german) "Log kopieren" else "Copy log")
        }
        if (entries.isEmpty()) {
            Text(if (german) "Keine neue GATT-Verbindung in den letzten 3 Minuten."
                else "No new GATT connection in the last 3 minutes.", color = Color.LightGray)
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(entries) { event ->
                Text(event.line(german), fontFamily = FontFamily.Monospace, fontSize = 13.sp)
            }
        }
    }
}
