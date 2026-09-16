from pathlib import Path

path = Path('app/src/main/java/de/batterymonitor/app/ble/BatteryMonitorBleClient.kt')
text = path.read_text(encoding='utf-8')

def replace(old: str, new: str) -> None:
    global text
    if old not in text:
        raise SystemExit(f'Expected source fragment not found: {old[:120]!r}')
    text = text.replace(old, new, 1)

replace(
'''        stopScan(); closeGatt()
        _state.value = _state.value.copy(connecting = true, connected = false, deviceName = device.name, deviceAddress = device.address, statusText = "Verbinde …")
        gatt = device.device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
''',
'''        stopScan(); closeGatt()
        val historyBelongsToDevice = prefs.getString(KEY_HISTORY_ADDRESS, null)?.equals(device.address, ignoreCase = true) == true
        val old = _state.value
        _state.value = old.copy(
            connecting = true,
            connected = false,
            deviceName = device.name,
            deviceAddress = device.address,
            historyCount = if (historyBelongsToDevice) old.historyCount else null,
            history = if (historyBelongsToDevice) old.history else emptyList(),
            historyRequestedCount = null,
            historyReceivedBytes = if (historyBelongsToDevice) old.historyReceivedBytes else 0,
            historyRawBytes = if (historyBelongsToDevice) old.historyRawBytes else 0,
            historyLastUpdatedMillis = if (historyBelongsToDevice) old.historyLastUpdatedMillis else null,
            historyFromCache = historyBelongsToDevice && old.historyFromCache,
            crankTest = null,
            firmware = null,
            batteryType = null,
            socCurve = null,
            batteryConfigStatus = "Noch nicht gelesen",
            advertisement = null,
            advertisementAddress = null,
            advertisementReceivedAtMillis = null,
            live = null,
            liveReceivedAtMillis = null,
            statusText = "Verbinde …",
        )
        gatt = device.device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
''')

replace(
'''        runCatching { context.openFileOutput(HISTORY_RAW_FILENAME, Context.MODE_PRIVATE).use { it.write(raw) }; prefs.edit().putLong(KEY_HISTORY_UPDATED, now).apply() }
''',
'''        val address = _state.value.deviceAddress
        runCatching {
            context.openFileOutput(HISTORY_RAW_FILENAME, Context.MODE_PRIVATE).use { it.write(raw) }
            val editor = prefs.edit().putLong(KEY_HISTORY_UPDATED, now)
            if (address != null) editor.putString(KEY_HISTORY_ADDRESS, address)
            editor.apply()
        }
''')

replace(
'''    private fun loadCachedHistory() {
        val file = context.getFileStreamPath(HISTORY_RAW_FILENAME); if (!file.exists()) return
        val raw = runCatching { file.readBytes() }.getOrNull() ?: return
        val parsed = Bm2Protocol.parseHistoryTransfer(raw) ?: return
        _state.value = _state.value.copy(history = parsed.samples, historyRawBytes = raw.size, historyLastUpdatedMillis = prefs.getLong(KEY_HISTORY_UPDATED, file.lastModified()).takeIf { it > 0L }, historyFromCache = true, statusText = "Lokale History geladen")
    }
''',
'''    private fun loadCachedHistory() {
        val preferredAddress = context.getSharedPreferences(USER_PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PREFERRED_DEVICE_ADDRESS, null) ?: return
        val cachedAddress = prefs.getString(KEY_HISTORY_ADDRESS, null) ?: return
        if (!cachedAddress.equals(preferredAddress, ignoreCase = true)) return
        val file = context.getFileStreamPath(HISTORY_RAW_FILENAME); if (!file.exists()) return
        val raw = runCatching { file.readBytes() }.getOrNull() ?: return
        val parsed = Bm2Protocol.parseHistoryTransfer(raw) ?: return
        _state.value = _state.value.copy(history = parsed.samples, historyRawBytes = raw.size, historyLastUpdatedMillis = prefs.getLong(KEY_HISTORY_UPDATED, file.lastModified()).takeIf { it > 0L }, historyFromCache = true, statusText = "Lokale History geladen")
    }
''')

replace(
'''        private const val PREFS_NAME = "batterymonitor_ble"
        private const val KEY_HISTORY_UPDATED = "history_updated"
''',
'''        private const val PREFS_NAME = "batterymonitor_ble"
        private const val USER_PREFS_NAME = "batterymonitor_user"
        private const val KEY_PREFERRED_DEVICE_ADDRESS = "preferred_device_address"
        private const val KEY_HISTORY_UPDATED = "history_updated"
        private const val KEY_HISTORY_ADDRESS = "history_address"
''')

path.write_text(text, encoding='utf-8')
print('Multi-device history cache isolation applied.')
