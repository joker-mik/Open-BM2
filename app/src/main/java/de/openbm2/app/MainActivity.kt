package de.openbm2.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import de.openbm2.app.ble.Bm2State
import de.openbm2.app.ble.ScanDevice
import de.openbm2.app.protocol.HistorySample

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                OpenBm2App()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OpenBm2App(vm: Bm2ViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
        onResult = { result ->
            if (result.values.all { it }) vm.scan()
        },
    )

    fun requestPermissionsAndScan() {
        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        permissionLauncher.launch(permissions)
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Open BM2") }) },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                StatusCard(state)
            }

            if (!state.connected) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = ::requestPermissionsAndScan) {
                            Text(if (state.scanning) "Erneut suchen" else "BM2 suchen")
                        }
                        if (state.scanning) {
                            OutlinedButton(onClick = vm::stopScan) { Text("Stop") }
                        }
                    }
                }
                items(state.devices, key = { it.address }) { device ->
                    DeviceCard(device = device, onConnect = { vm.connect(device) })
                }
            } else {
                item {
                    LiveCard(state)
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = vm::readHistory) { Text("History lesen") }
                        OutlinedButton(onClick = vm::disconnect) { Text("Trennen") }
                    }
                }
                if (state.history.isNotEmpty()) {
                    item {
                        Text(
                            text = "History (${state.history.size})",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    items(state.history.takeLast(100).reversed()) { sample ->
                        HistoryRow(sample)
                    }
                }
            }

            if (state.debugLine.isNotBlank()) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text("Letztes Rohdaten-Log", style = MaterialTheme.typography.labelLarge)
                            Spacer(Modifier.height(4.dp))
                            Text(state.debugLine, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusCard(state: Bm2State) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(state.statusText, style = MaterialTheme.typography.titleMedium)
            state.deviceName?.let { Text(it) }
            state.historyCount?.let { Text("Gespeicherte Punkte: $it") }
            Text("Offline: keine INTERNET-Berechtigung", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun DeviceCard(device: ScanDevice, onConnect: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(16.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(device.name, style = MaterialTheme.typography.titleMedium)
                Text(device.address, style = MaterialTheme.typography.bodySmall)
            }
            Button(onClick = onConnect) { Text("Verbinden") }
        }
    }
}

@Composable
private fun LiveCard(state: Bm2State) {
    val live = state.live
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Live", style = MaterialTheme.typography.titleLarge)
            if (live == null) {
                Text("Warte auf F5-Livedaten …")
            } else {
                Text("%.2f V".format(live.voltage), style = MaterialTheme.typography.headlineMedium)
                Text("SOC: ${live.soc} %")
                Text("Status: ${statusName(live.status)} (${live.status})")
                Text("timeB=${live.timeB}, timeC=${live.timeC}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun HistoryRow(sample: HistorySample) {
    Card(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("%.2f V".format(sample.voltage))
            Text(eventName(sample.eventType))
            Text("raw=${sample.unknown16}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun statusName(status: Int): String = when (status) {
    1 -> "Batterie OK"
    2 -> "Batterie niedrig"
    3 -> "Batterie leer"
    4 -> "Wird geladen"
    else -> "Unbekannt"
}

private fun eventName(type: Int): String = when (type) {
    2 -> "Start"
    3 -> "Motor aus"
    else -> "Typ $type"
}
