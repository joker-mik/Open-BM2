package de.batterymonitor.app

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun ParkingButton(address: String?, german: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val enabled by remember(context) { ParkingLocation.enabled(context) }
        .collectAsState(initial = ParkingLocation.isEnabled(context))
    if (!enabled) return

    val label = if (german) "Parkplatz anzeigen" else "Show parking location"
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(modifier = Modifier.semantics { contentDescription = label }, onClick = {
            val coordinates = ParkingLocation.coordinates(context, address)
            val message = if (coordinates == null) {
                if (german) "Kein aktueller Parkplatz gespeichert." else "No current parking location saved."
            } else {
                val name = if (german) "Parkplatz" else "Parking location"
                val point = Uri.encode("$coordinates($name)")
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$coordinates?q=$point")))
                    null
                } catch (_: ActivityNotFoundException) {
                    if (german) "Keine Karten-App verfügbar." else "No map app available."
                }
            }
            if (message != null) Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }) {
            Box(Modifier.size(32.dp).background(Color(0xFF1565C0), RoundedCornerShape(4.dp)),
                contentAlignment = Alignment.Center) {
                Text("P", modifier = Modifier.clearAndSetSemantics {}, color = Color.White,
                    fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (address != null) key(address) {
            val savedAt by remember(context, address) { ParkingLocation.savedAt(context, address) }
                .collectAsState(initial = null)
            savedAt?.let { at ->
                val locale = if (german) Locale.GERMANY else Locale.US
                val date = Date(at)
                Text(DateFormat.getDateInstance(DateFormat.SHORT, locale).format(date),
                    fontSize = 11.sp, lineHeight = 14.sp, color = Color.LightGray)
                Text(DateFormat.getTimeInstance(DateFormat.SHORT, locale).format(date),
                    fontSize = 11.sp, lineHeight = 14.sp, color = Color.LightGray)
            }
        }
    }
}
