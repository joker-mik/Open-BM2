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
    allowMissingLatestStart: Boolean = false,
): Boolean = runHistoryReads(
    reads = when (scope) {
        HistorySyncScope.HISTORY_ONLY -> listOf(HistorySyncRead.HISTORY)
        HistorySyncScope.LATEST_START_ONLY -> listOf(HistorySyncRead.LATEST_START)
        HistorySyncScope.ALL_DATA -> listOf(HistorySyncRead.DEVICE_INFO, HistorySyncRead.HISTORY, HistorySyncRead.LATEST_START)
    },
    address = address,
    connectionGeneration = connectionGeneration,
    reader = reader,
    timeoutMillis = timeoutMillis,
    allowMissingLatestStart = allowMissingLatestStart,
    allowEmptyLatestStart = scope == HistorySyncScope.LATEST_START_ONLY,
)

/** Run the mode-specific automatic plan on one connection. History success
 * survives an optional empty or failed E6 response, as in the manual reader. */
internal suspend fun runAutomaticHistorySync(
    address: String,
    connectionGeneration: Long,
    reader: HistorySyncReader,
    crankRead: AutomaticCrankRead,
    timeoutMillis: Long = 240_000L,
): Boolean = withTimeoutOrNull(timeoutMillis) {
    if (crankRead == AutomaticCrankRead.BEFORE_HISTORY) {
        runHistoryReads(listOf(HistorySyncRead.LATEST_START), address, connectionGeneration,
            reader, timeoutMillis = 20_000L)
    }
    val reads = if (crankRead == AutomaticCrankRead.AFTER_HISTORY)
        listOf(HistorySyncRead.HISTORY, HistorySyncRead.LATEST_START) else listOf(HistorySyncRead.HISTORY)
    runHistoryReads(reads, address, connectionGeneration, reader,
        allowMissingLatestStart = crankRead == AutomaticCrankRead.AFTER_HISTORY)
} ?: false

/** Also used by the standalone start-curve reader for fresh-result and timeout handling. */
internal suspend fun runHistoryReads(
    reads: List<HistorySyncRead>,
    address: String,
    connectionGeneration: Long,
    reader: HistorySyncReader,
    timeoutMillis: Long = 240_000L,
    allowMissingLatestStart: Boolean = false,
    allowEmptyLatestStart: Boolean = false,
): Boolean = withTimeoutOrNull(timeoutMillis) {
    val expectedGeneration = connectionGeneration
    fun BatteryMonitorState.sameConnection() = connected &&
        deviceAddress.equals(address, ignoreCase = true) && this.connectionGeneration == expectedGeneration

    for (read in reads) {
        val before = reader.state.value
        if (!before.sameConnection() || !reader.startRead(read)) {
            // Device info and history are already committed. Do not lose that
            // success if an optional E6 request cannot start afterwards.
            if (read == HistorySyncRead.LATEST_START && allowMissingLatestStart) break
            return@withTimeoutOrNull false
        }
        val finished = reader.state.first { snapshot ->
            !snapshot.sameConnection() || when (read) {
                HistorySyncRead.DEVICE_INFO -> !snapshot.firmwareLoading
                HistorySyncRead.HISTORY -> !snapshot.historyLoading && !snapshot.batteryConfigLoading
                HistorySyncRead.LATEST_START -> !snapshot.crankLoading
            }
        }
        // A BM2 can close GATT immediately after the final E6 packet.
        // StateFlow may then deliver only the disconnected state to this
        // collector. A tagged fresh result still proves that this read worked;
        // a retained curve or one from a different connection never does.
        val freshCrankFromThisConnection = finished.crankResultRevision > before.crankResultRevision &&
            finished.crankTest != null && finished.deviceAddress.equals(address, ignoreCase = true) &&
            finished.crankResultConnectionGeneration == expectedGeneration
        val freshEmptyCrankFromThisConnection = allowEmptyLatestStart &&
            finished.crankEmptyResultRevision > before.crankEmptyResultRevision &&
            finished.deviceAddress.equals(address, ignoreCase = true) &&
            finished.crankEmptyResultConnectionGeneration == expectedGeneration
        val successful = when (read) {
            HistorySyncRead.DEVICE_INFO -> finished.sameConnection() &&
                finished.firmwareFresh && finished.firmware != null && finished.firmwareError == null
            // A committed history result is still valid if GATT closes before
            // StateFlow resumes the collector. Reject old or other-session data.
            HistorySyncRead.HISTORY -> finished.deviceAddress.equals(address, ignoreCase = true) &&
                finished.historyResultRevision > before.historyResultRevision &&
                finished.historyResultConnectionGeneration == expectedGeneration
            HistorySyncRead.LATEST_START -> (freshCrankFromThisConnection || freshEmptyCrankFromThisConnection) &&
                (!finished.crankLoading || !finished.connected)
        }
        if (!successful) {
            // A completed E3 History read stays successful when E6 returns
            // nothing, a fragment, or the BM2 disconnects after E3.
            // This does not claim that a new curve was received.
            if (read == HistorySyncRead.LATEST_START && allowMissingLatestStart) break
            return@withTimeoutOrNull false
        }
    }
    true
} ?: false
