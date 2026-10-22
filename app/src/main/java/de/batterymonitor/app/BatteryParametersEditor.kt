package de.batterymonitor.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.batterymonitor.app.ble.BatteryMonitorState
import de.batterymonitor.app.ble.latestBatteryType
import java.util.Locale
import kotlin.math.roundToInt

private val SettingsBackground = Color(0xFF07090C)
private val SettingsPanel2 = Color(0xFF20262E)
private val SettingsAccent = Color(0xFF4AA8FF)
private val SettingsGood = Color(0xFF6BCB77)
private val SettingsWarn = Color(0xFFFFB14A)
private val DefaultSocCurve = listOf(12.90f, 12.80f, 12.70f, 12.60f, 12.50f, 12.40f, 12.30f, 12.20f, 12.10f, 12.00f, 11.90f)

@Composable
internal fun BatteryParametersScreen(
    state: BatteryMonitorState,
    vm: Bm2ViewModel,
    pad: PaddingValues,
    german: Boolean,
    onCancel: () -> Unit,
) {
    fun tr(de: String, en: String) = if (german) de else en
    val preferred = vm.preferredAddress
    val saving by vm.batterySaveInProgress.collectAsState()
    val saveError by vm.batterySaveError.collectAsState()
    val saveCompleted by vm.batterySaveCompleted.collectAsState()

    DisposableEffect(vm, preferred) {
        vm.onBatteryParametersOpened()
        onDispose { vm.onBatteryParametersClosed() }
    }

    val deviceType = state.latestBatteryType(preferred) ?: vm.preferredBatteryType
    val sameDevice = preferred != null && state.deviceAddress.equals(preferred, true)
    val deviceCustom = state.batteryType?.customTypeNormalized?.takeIf { sameDevice && it in 1..2 } ?: 2
    val confirmedCurve = state.socCurve?.voltages?.takeIf { sameDevice && it.size == 11 }
    var selectedType by remember(preferred) { mutableStateOf(deviceType) }
    var customMode by remember(preferred) { mutableIntStateOf(deviceCustom) }
    var curve by remember(preferred) { mutableStateOf(confirmedCurve ?: DefaultSocCurve) }
    var edited by remember(preferred) { mutableStateOf(false) }
    var saveRequested by remember(preferred) { mutableStateOf(false) }
    var savedFeedback by remember(preferred) { mutableStateOf(false) }
    var observedSave by remember(preferred) { mutableLongStateOf(saveCompleted) }

    // Late readbacks and disconnects must not overwrite an unsaved draft.
    LaunchedEffect(deviceType, deviceCustom, confirmedCurve) {
        if (!edited && !saving) {
            selectedType = deviceType
            customMode = deviceCustom
            curve = confirmedCurve ?: DefaultSocCurve
        }
    }
    LaunchedEffect(saveCompleted) {
        if (saveRequested && saveCompleted != observedSave) {
            edited = false
            saveRequested = false
            savedFeedback = true
            selectedType = deviceType
            customMode = deviceCustom
            curve = confirmedCurve ?: DefaultSocCurve
        }
        observedSave = saveCompleted
    }

    val usesCurve = selectedType == 3 && customMode == 2
    val curveChanged = usesCurve && !sameSocCurve(curve, confirmedCurve)
    val hasChanges = selectedType != null && (
        selectedType != deviceType || (selectedType == 3 && customMode != deviceCustom) || curveChanged
    )
    val editable = sameDevice && state.connected && state.batteryConfigFresh && !state.batteryConfigLoading && !saving &&
        !state.firmwareLoading && !state.historyLoading && !state.crankLoading && state.chargePhase == 0
    val validCurve = !usesCurve || (curve.size == 11 && curve.all { it.isFinite() && it in 8f..16f })

    fun markEdited() { edited = true; savedFeedback = false }
    fun chooseType(type: Int) { selectedType = type; markEdited() }

    LazyColumn(
        Modifier.fillMaxSize().padding(pad).background(SettingsBackground),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text(
                when {
                    saving -> tr("Einstellungen werden gespeichert …", "Saving settings …")
                    state.connecting -> tr("Verbindung wird aufgebaut …", "Connecting …")
                    sameDevice && state.connected && state.batteryConfigLoading -> tr("Batterieparameter werden geladen …", "Loading battery parameters …")
                    editable -> tr("Änderungen werden erst mit Speichern übernommen.", "Changes are applied when you save.")
                    else -> tr("Letzte Einstellungen. Zum Ändern muss das Gerät verbunden und ausgelesen sein.", "Last settings. Connect and read the device before editing.")
                },
                color = if (editable) SettingsGood else Color.LightGray,
                fontSize = 13.sp,
            )
        }
        if (state.batteryConfigLoading || saving) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (!editable && !state.connecting && !state.batteryConfigLoading && !saving && preferred != null) item {
            OutlinedButton(onClick = vm::onBatteryParametersOpened, modifier = Modifier.fillMaxWidth()) {
                Text(tr("Erneut verbinden / auslesen", "Reconnect / read again"))
            }
        }
        item {
            Text("${tr("Aktueller Batterietyp", "Current battery type")}: ${deviceBatteryTypeName(deviceType, german)}",
                color = Color.LightGray, fontSize = 14.sp)
        }
        val error = saveError ?: state.batteryConfigError
        if (error != null) item {
            Text(if (saveError != null || german) error else "Battery settings could not be refreshed. Your changes have been kept.",
                color = SettingsWarn, fontSize = 13.sp)
        }
        item { Text(tr("Batterietyp", "Battery type"), fontWeight = FontWeight.Bold, fontSize = 20.sp) }
        item { BatteryTypeButton(deviceBatteryTypeName(1, german), selectedType == 1, editable) { chooseType(1) } }
        item { BatteryTypeButton(deviceBatteryTypeName(2, german), selectedType == 2, editable) { chooseType(2) } }
        item { BatteryTypeButton(deviceBatteryTypeName(3, german), selectedType == 3, editable) { chooseType(3) } }

        if (selectedType == 3) {
            item { Text(tr("Benutzerdefinierter Modus", "Custom mode"), fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.padding(top = 4.dp)) }
            item {
                CustomModeCard(
                    title = tr("Intelligenter Batteriealgorithmus", "Intelligent battery algorithm"),
                    description = tr("Das BM2 berechnet den Batteriestand mit seinem internen Algorithmus.", "The BM2 calculates state of charge with its internal algorithm."),
                    selected = customMode == 1, enabled = editable,
                ) { customMode = 1; markEdited() }
            }
            item {
                CustomModeCard(
                    title = tr("Spannung entspricht Ladezustand", "Voltage corresponds to charge"),
                    description = tr("SOC wird anhand der unten definierten Spannungskennlinie zugeordnet.", "SOC follows the voltage table defined below."),
                    selected = customMode == 2, enabled = editable,
                ) { customMode = 2; markEdited() }
            }
        }
        if (selectedType == 3 && customMode == 2) {
            item { Text(tr("Entsprechungstabelle für SOC und Spannung", "SOC / voltage table"), fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.padding(top = 8.dp)) }
            if (confirmedCurve == null && !edited) item {
                Text(tr("Die gespeicherte Kennlinie wurde noch nicht geladen.", "The saved voltage table has not been loaded yet."), color = Color.LightGray, fontSize = 13.sp)
            }
            if (confirmedCurve != null || edited) items((0..10).toList(), key = { "soc-$it" }) { index ->
                val soc = 100 - index * 10
                val value = curve.getOrElse(index) { DefaultSocCurve[index] }
                SocVoltageRow(soc, value, editable,
                    onMinus = { curve = curve.toMutableList().also { it[index] = (value - 0.01f).coerceIn(8f, 16f) }; markEdited() },
                    onPlus = { curve = curve.toMutableList().also { it[index] = (value + 0.01f).coerceIn(8f, 16f) }; markEdited() },
                )
            }
            item {
                OutlinedButton(onClick = { curve = DefaultSocCurve; markEdited() }, enabled = editable, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Standardwerte einsetzen", "Use default values"))
                }
            }
        }
        item {
            Button(
                onClick = {
                    val type = selectedType ?: return@Button
                    saveRequested = true
                    savedFeedback = false
                    vm.saveBatteryParameters(type, if (type == 3) customMode else 1, curve.takeIf { curveChanged })
                },
                enabled = editable && hasChanges && validCurve,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(when {
                    saving -> tr("Wird gespeichert …", "Saving …")
                    savedFeedback -> tr("Gespeichert", "Saved")
                    else -> tr("Einstellungen speichern", "Save settings")
                })
            }
        }
        item {
            OutlinedButton(onClick = onCancel, enabled = !saving, modifier = Modifier.fillMaxWidth()) { Text(tr("Abbrechen", "Cancel")) }
        }
    }
}

private fun sameSocCurve(first: List<Float>, second: List<Float>?): Boolean =
    second != null && first.size == second.size && first.zip(second).all { (a, b) ->
        (a * 100f).roundToInt() == (b * 100f).roundToInt()
    }

@Composable
private fun BatteryTypeButton(text: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    if (selected) Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().height(58.dp)) { Text(text, fontSize = 17.sp) }
    else OutlinedButton(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().height(58.dp)) { Text(text, fontSize = 17.sp) }
}

@Composable
private fun CustomModeCard(title: String, description: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = if (selected) Color(0xFF18334C) else SettingsPanel2),
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = if (selected) SettingsAccent else Color.White, fontWeight = FontWeight.Bold)
                Text(description, color = Color.LightGray, fontSize = 13.sp)
            }
            Text(if (selected) "●" else "○", color = if (selected) SettingsAccent else Color.Gray, fontSize = 24.sp)
        }
    }
}

@Composable
private fun SocVoltageRow(soc: Int, voltage: Float, enabled: Boolean, onMinus: () -> Unit, onPlus: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = SettingsPanel2), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("$soc%", fontSize = 19.sp, modifier = Modifier.weight(0.8f))
            TextButton(onClick = onMinus, enabled = enabled) { Text("−", fontSize = 24.sp) }
            Text("≥ %.2f V".format(Locale.US, voltage), fontSize = 19.sp, modifier = Modifier.weight(1.3f))
            TextButton(onClick = onPlus, enabled = enabled) { Text("+", fontSize = 24.sp) }
        }
    }
}
