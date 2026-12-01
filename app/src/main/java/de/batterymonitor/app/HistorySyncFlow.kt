package de.batterymonitor.app

import de.batterymonitor.app.ble.BatteryMonitorState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal enum class HistorySyncRead { DEVICE_INFO, HISTORY, LATEST_START }

/** The production reader and the test executor obey the same accepted-read contract. */
internal interface HistorySyncReader {
    val state: StateFlow<BatteryMonitorState>
    fun startRead(read: HistorySyncRead): Boolean
}

/** Run passive reads serially on one device and one GATT connection. */
internal suspend fun runHistorySync(
    scope: HistorySyncScope,
    address: String,
    connectionGeneration: Long,
    reader: HistorySyncReader,
    timeoutMillis: Long = 240_000L,
): Boolean = runHistoryReads(
    reads = when (scope) {
        HistorySyncScope.HISTORY_ONLY -> listOf(HistorySyncRead.HISTORY)
        HistorySyncScope.ALL_DATA -> listOf(HistorySyncRead.DEVICE_INFO, HistorySyncRead.HISTORY, HistorySyncRead.LATEST_START)
    },
    address = address,
    connectionGeneration = connectionGeneration,
    reader = reader,
    timeoutMillis = timeoutMillis,
)

/** Also used by the start-curve tab so a retry has the same fresh-result and timeout contract. */
internal suspend fun runHistoryReads(
    reads: List<HistorySyncRead>,
    address: String,
    connectionGeneration: Long,
    reader: HistorySyncReader,
    timeoutMillis: Long = 240_000L,
): Boolean = withTimeoutOrNull(timeoutMillis) {
    val expectedGeneration = connectionGeneration
    fun BatteryMonitorState.sameConnection() = connected &&
        deviceAddress.equals(address, ignoreCase = true) && this.connectionGeneration == expectedGeneration

    for (read in reads) {
        val before = reader.state.value
        if (!before.sameConnection() || !reader.startRead(read)) return@withTimeoutOrNull false
        val finished = reader.state.first { snapshot ->
            !snapshot.sameConnection() || when (read) {
                HistorySyncRead.DEVICE_INFO -> !snapshot.firmwareLoading
                HistorySyncRead.HISTORY -> !snapshot.historyLoading && !snapshot.batteryConfigLoading
                HistorySyncRead.LATEST_START -> !snapshot.crankLoading
            }
        }
        if (!finished.sameConnection()) return@withTimeoutOrNull false
        val successful = when (read) {
            HistorySyncRead.DEVICE_INFO -> finished.firmwareFresh && finished.firmware != null && finished.firmwareError == null
            HistorySyncRead.HISTORY -> finished.historyResultRevision > before.historyResultRevision
            HistorySyncRead.LATEST_START -> finished.crankResultRevision > before.crankResultRevision && finished.crankTest != null
        }
        if (!successful) return@withTimeoutOrNull false
    }
    true
} ?: false
