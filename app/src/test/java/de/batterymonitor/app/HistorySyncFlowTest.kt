package de.batterymonitor.app

import de.batterymonitor.app.ble.BatteryMonitorState
import de.batterymonitor.app.protocol.CrankTestInfo
import de.batterymonitor.app.protocol.FirmwareInfo
import de.batterymonitor.app.protocol.HistorySample
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class HistorySyncFlowTest {
    private val address = "AA:BB:CC:DD:EE:01"
    private val generation = 7L
    private val lastStart = CrankTestInfo(1, 10.1f, 0, listOf(10.1f, 12.5f), 10.1f, "E601ABCD")
    private val startEvent = HistorySample(0, 12.5f, 0, 1010, 10.1f, 2, 1L)

    private inner class FakeReader : HistorySyncReader {
        override val state = MutableStateFlow(BatteryMonitorState(
            connected = true, deviceAddress = address, connectionGeneration = generation,
            history = listOf(startEvent), historyLastUpdatedMillis = 1_000L, historyResultRevision = 3L,
            crankTest = lastStart, crankResultRevision = 4L,
            crankResultConnectionGeneration = generation,
        ))
        val started = mutableListOf<HistorySyncRead>()
        var reject: HistorySyncRead? = null
        var onStart: ((HistorySyncRead) -> Unit)? = null

        override fun startRead(read: HistorySyncRead): Boolean {
            started += read
            if (read == reject) return false
            state.value = when (read) {
                HistorySyncRead.DEVICE_INFO -> state.value.copy(firmwareLoading = true, firmwareFresh = false, firmwareError = null)
                HistorySyncRead.HISTORY -> state.value.copy(historyLoading = true, batteryConfigLoading = true)
                HistorySyncRead.LATEST_START -> state.value.copy(crankLoading = true, crankTest = null)
            }
            onStart?.invoke(read)
            return true
        }

        fun completeInfo() {
            state.value = state.value.copy(firmwareLoading = false, firmwareFresh = true,
                firmware = FirmwareInfo(9L, "00000009", "E50200000009"))
        }

        fun completeHistory(empty: Boolean = false) {
            state.value = state.value.copy(historyLoading = false, batteryConfigLoading = false,
                history = if (empty) emptyList() else listOf(startEvent),
                historyLastUpdatedMillis = 2_000L, historyResultRevision = state.value.historyResultRevision + 1,
                historyResultConnectionGeneration = generation)
        }

        fun completeStart() {
            state.value = state.value.copy(crankLoading = false, crankTest = lastStart,
                crankResultRevision = state.value.crankResultRevision + 1,
                crankResultConnectionGeneration = generation)
        }
    }

    @Test
    fun automaticChargingSyncReadsE6BeforeHistoryEvenWhenE6IsEmpty() = runBlocking {
        val reader = FakeReader()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            runAutomaticHistorySync(address, generation, reader, crankRead = AutomaticCrankRead.BEFORE_HISTORY)
        }
        assertEquals(listOf(HistorySyncRead.LATEST_START), reader.started)
        reader.state.value = reader.state.value.copy(crankLoading = false, crankStageText = "Keine neue Startkurve")
        yield()
        assertEquals(listOf(HistorySyncRead.LATEST_START, HistorySyncRead.HISTORY), reader.started)
        reader.completeHistory()
        assertTrue(result.await())
    }

    @Test
    fun automaticHistoryAtChargingEndNeverReadsE6() = runBlocking {
        val reader = FakeReader()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            runAutomaticHistorySync(address, generation, reader, crankRead = AutomaticCrankRead.NONE)
        }
        assertEquals(listOf(HistorySyncRead.HISTORY), reader.started)
        reader.completeHistory()
        assertTrue(result.await())
    }

    @Test
    fun automaticAlwaysAndBufferSyncReadHistoryThenOptionalE6() = runBlocking {
        val reader = FakeReader()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            runAutomaticHistorySync(address, generation, reader, crankRead = AutomaticCrankRead.AFTER_HISTORY)
        }
        assertEquals(listOf(HistorySyncRead.HISTORY), reader.started)
        reader.completeHistory()
        yield()
        assertEquals(listOf(HistorySyncRead.HISTORY, HistorySyncRead.LATEST_START), reader.started)
        reader.state.value = reader.state.value.copy(crankLoading = false)
        assertTrue(result.await())
    }

    @Test
    fun automaticAlwaysDoesNotRequestE6IfHistoryFailed() = runBlocking {
        val reader = FakeReader()
        reader.reject = HistorySyncRead.HISTORY
        assertFalse(runAutomaticHistorySync(address, generation, reader, crankRead = AutomaticCrankRead.AFTER_HISTORY))
        assertEquals(listOf(HistorySyncRead.HISTORY), reader.started)
    }

    @Test
    fun historyOnlyFinishesWithoutReadingStartDetailsEvenWhenHistoryContainsAStart() = runBlocking {
        val reader = FakeReader()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            runHistorySync(HistorySyncScope.HISTORY_ONLY, address, generation, reader)
        }
        assertEquals(listOf(HistorySyncRead.HISTORY), reader.started)
        assertFalse(result.isCompleted)
        reader.completeHistory()
        assertTrue(result.await())
        assertEquals(listOf(HistorySyncRead.HISTORY), reader.started)
    }

    @Test
    fun latestStartOnlyReadsOnlyE6AndAcceptsFreshCurve() = runBlocking {
        val reader = FakeReader()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            runHistorySync(HistorySyncScope.LATEST_START_ONLY, address, generation, reader)
        }
        assertEquals(listOf(HistorySyncRead.LATEST_START), reader.started)
        reader.completeStart()
        assertTrue(result.await())
        assertEquals(3L, reader.state.value.historyResultRevision)
    }

    @Test
    fun latestStartOnlyAcceptsConfirmedEmptyButNotStaleOrFailedResult() = runBlocking {
        for (case in 0..3) {
            val reader = FakeReader()
            val result = async(start = CoroutineStart.UNDISPATCHED) {
                runHistorySync(HistorySyncScope.LATEST_START_ONLY, address, generation, reader)
            }
            reader.state.value = reader.state.value.copy(
                crankLoading = false,
                crankTest = lastStart,
                crankEmptyResultRevision = if (case == 0 || case == 2) 1L else 0L,
                crankEmptyResultConnectionGeneration = if (case == 2) generation + 1 else generation,
                crankFailureDetail = if (case == 3) "Transport failure" else null,
            )
            assertEquals(case == 0, result.await())
            assertEquals(listOf(HistorySyncRead.LATEST_START), reader.started)
            assertEquals(lastStart, reader.state.value.crankTest)
        }
    }

    @Test
    fun latestStartOnlyRejectsAnUnacceptedRequest() = runBlocking {
        val reader = FakeReader().apply { reject = HistorySyncRead.LATEST_START }
        assertFalse(runHistorySync(HistorySyncScope.LATEST_START_ONLY, address, generation, reader))
        assertEquals(listOf(HistorySyncRead.LATEST_START), reader.started)
    }

    @Test
    fun allDataReadsInfoHistoryAndLastStartAndWaitsForFinalSuccessEvenWithEmptyHistory() = runBlocking {
        val reader = FakeReader()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            runHistorySync(HistorySyncScope.ALL_DATA, address, generation, reader)
        }
        assertEquals(listOf(HistorySyncRead.DEVICE_INFO), reader.started)
        reader.completeInfo()
        yield()
        assertEquals(listOf(HistorySyncRead.DEVICE_INFO, HistorySyncRead.HISTORY), reader.started)
        reader.completeHistory(empty = true)
        yield()
        assertFalse(result.isCompleted)
        assertEquals(listOf(HistorySyncRead.DEVICE_INFO, HistorySyncRead.HISTORY, HistorySyncRead.LATEST_START), reader.started)
        reader.completeStart() // A fresh completion may contain exactly the old E6 payload.
        assertTrue(result.await())
        assertEquals(lastStart, reader.state.value.crankTest)
    }

    @Test
    fun failedStartReadCannotBecomeSuccessFromAnOlderSavedResult() = runBlocking {
        val reader = FakeReader()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            runHistorySync(HistorySyncScope.ALL_DATA, address, generation, reader)
        }
        reader.completeInfo()
        yield()
        reader.completeHistory()
        yield()
        val committedHistoryRevision = reader.state.value.historyResultRevision
        reader.state.value = reader.state.value.copy(crankLoading = false, crankTest = lastStart)
        assertFalse(result.await())
        assertEquals(committedHistoryRevision, reader.state.value.historyResultRevision)
        assertEquals(listOf(startEvent), reader.state.value.history)
    }

    @Test
    fun alreadyDeliveredE6IsNormalWhenInfoAndHistorySucceededButNeverClaimsFreshCurve() = runBlocking {
        val reader = FakeReader()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            runHistorySync(
                HistorySyncScope.ALL_DATA, address, generation, reader,
                allowMissingLatestStart = true,
            )
        }
        reader.completeInfo()
        yield()
        reader.completeHistory()
        yield()
        assertEquals(listOf(HistorySyncRead.DEVICE_INFO, HistorySyncRead.HISTORY, HistorySyncRead.LATEST_START), reader.started)
        reader.state.value = reader.state.value.copy(
            crankLoading = false,
            crankFailureDetail = null,
            crankReceivedBytes = 0,
            crankStageText = "Keine neue Startkurve",
            crankTest = lastStart,
        )
        assertTrue(result.await())
        assertEquals(4L, reader.state.value.crankResultRevision)
    }

    @Test
    fun lossOfGattDuringOptionalE6PreservesSuccessfulHistorySync() = runBlocking {
        val reader = FakeReader()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            runHistorySync(
                HistorySyncScope.ALL_DATA, address, generation, reader,
                allowMissingLatestStart = true,
            )
        }
        reader.completeInfo()
        yield()
        reader.completeHistory()
        yield()
        reader.state.value = reader.state.value.copy(connected = false,
            crankLoading = false, crankFailureDetail = "connection lost",
            connectionGeneration = generation + 1)
        assertTrue(result.await()) // Previously committed E3 remains valid.
    }

    @Test
    fun disconnectImmediatelyAfterCommittedHistoryStillCompletesFullSync() = runBlocking {
        val reader = FakeReader()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            runHistorySync(HistorySyncScope.ALL_DATA, address, generation, reader,
                allowMissingLatestStart = true)
        }
        reader.completeInfo()
        yield()
        reader.completeHistory()
        // StateFlow may conflate the committed and disconnected states.
        reader.state.value = reader.state.value.copy(connected = false,
            connectionGeneration = generation + 1)
        assertTrue(result.await())
        assertEquals(listOf(HistorySyncRead.DEVICE_INFO, HistorySyncRead.HISTORY), reader.started)
        assertEquals(4L, reader.state.value.crankResultRevision)
    }

    @Test
    fun disconnectBeforeHistoryCommitOrWithWrongGenerationStillFails() = runBlocking {
        for (committedOnWrongConnection in listOf(false, true)) {
            val reader = FakeReader()
            val result = async(start = CoroutineStart.UNDISPATCHED) {
                runHistorySync(HistorySyncScope.ALL_DATA, address, generation, reader,
                    allowMissingLatestStart = true)
            }
            reader.completeInfo()
            yield()
            if (committedOnWrongConnection) reader.completeHistory()
            reader.state.value = reader.state.value.copy(connected = false, historyLoading = false,
                batteryConfigLoading = false, connectionGeneration = generation + 1,
                historyResultConnectionGeneration = generation + 1)
            assertFalse(result.await())
            assertEquals(listOf(HistorySyncRead.DEVICE_INFO, HistorySyncRead.HISTORY), reader.started)
        }
    }

    @Test
    fun historyFailureOrCacheRefreshDoesNotAdvanceToStartRead() = runBlocking {
        val reader = FakeReader()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            runHistorySync(HistorySyncScope.ALL_DATA, address, generation, reader)
        }
        reader.completeInfo()
        yield()
        reader.state.value = reader.state.value.copy(historyLoading = false, batteryConfigLoading = false,
            historyLastUpdatedMillis = 99_000L)
        assertFalse(result.await())
        assertEquals(listOf(HistorySyncRead.DEVICE_INFO, HistorySyncRead.HISTORY), reader.started)
    }

    @Test
    fun disconnectDeviceChangeAndReconnectNeverAdvanceTheOldSession() = runBlocking {
        for (replacement in listOf(
            FakeReader().state.value.copy(connected = false),
            FakeReader().state.value.copy(deviceAddress = "AA:BB:CC:DD:EE:02"),
            FakeReader().state.value.copy(connectionGeneration = generation + 1),
        )) {
            val reader = FakeReader()
            val result = async(start = CoroutineStart.UNDISPATCHED) {
                runHistorySync(HistorySyncScope.ALL_DATA, address, generation, reader)
            }
            reader.state.value = replacement.copy(firmwareFresh = true, firmware = FirmwareInfo(9L, "09", "E5"))
            assertFalse(result.await())
            assertEquals(listOf(HistorySyncRead.DEVICE_INFO), reader.started)
        }
    }

    @Test
    fun rejectedReadEndsTheSequenceImmediately() = runBlocking {
        val reader = FakeReader().apply { reject = HistorySyncRead.HISTORY }
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            runHistorySync(HistorySyncScope.ALL_DATA, address, generation, reader)
        }
        reader.completeInfo()
        assertFalse(result.await())
        assertEquals(listOf(HistorySyncRead.DEVICE_INFO, HistorySyncRead.HISTORY), reader.started)
    }

    @Test
    fun timeoutDoesNotReportSuccessOrIssueTheNextRead() = runBlocking {
        val reader = FakeReader()
        assertFalse(runHistorySync(HistorySyncScope.ALL_DATA, address, generation, reader, timeoutMillis = 100L))
        assertEquals(listOf(HistorySyncRead.DEVICE_INFO), reader.started)
    }

    @Test
    fun cancellationIgnoresLaterCompletionAndNeverStartsAnotherRead() = runBlocking {
        val reader = FakeReader()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            runHistorySync(HistorySyncScope.ALL_DATA, address, generation, reader)
        }
        result.cancelAndJoin()
        reader.completeInfo()
        yield()
        assertTrue(result.isCancelled)
        assertEquals(listOf(HistorySyncRead.DEVICE_INFO), reader.started)
    }

    @Test
    fun synchronousCompletionsAndTheNextHistoryOnlySessionDoNotLeakScope() = runBlocking {
        val reader = FakeReader()
        reader.onStart = { read ->
            when (read) {
                HistorySyncRead.DEVICE_INFO -> reader.completeInfo()
                HistorySyncRead.HISTORY -> reader.completeHistory()
                HistorySyncRead.LATEST_START -> reader.completeStart()
            }
        }
        assertTrue(runHistorySync(HistorySyncScope.ALL_DATA, address, generation, reader))
        val fullReads = reader.started.toList()
        assertTrue(runHistorySync(HistorySyncScope.HISTORY_ONLY, address, generation, reader))
        assertEquals(fullReads + HistorySyncRead.HISTORY, reader.started)
        assertEquals(1, reader.started.count { it == HistorySyncRead.LATEST_START })
    }

    @Test
    fun standaloneCrankReadWaitsForANewCompleteResultEvenWhenAnOlderCurveStaysVisible() = runBlocking {
        val reader = FakeReader()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            runHistoryReads(listOf(HistorySyncRead.LATEST_START), address, generation, reader)
        }
        reader.state.value = reader.state.value.copy(crankTest = lastStart)
        yield()
        assertFalse(result.isCompleted)
        assertEquals(listOf(HistorySyncRead.LATEST_START), reader.started)
        reader.completeStart()
        assertTrue(result.await())
    }

    @Test
    fun freshE6ReplyStillCountsWhenConnectionDropsBeforeCollectorResumes() = runBlocking {
        val reader = FakeReader()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            runHistoryReads(listOf(HistorySyncRead.LATEST_START), address, generation, reader)
        }
        reader.completeStart()
        reader.state.value = reader.state.value.copy(connected = false, connectionGeneration = generation + 1)
        assertTrue("The E6 result belongs to the original connection", result.await())
    }

    @Test
    fun oldOrOtherSessionCrankMustNotTurnAConnectionLossIntoSuccess() = runBlocking {
        val reader = FakeReader()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            runHistoryReads(listOf(HistorySyncRead.LATEST_START), address, generation, reader)
        }
        reader.state.value = reader.state.value.copy(
            crankLoading = false, connected = false, connectionGeneration = generation + 1,
            crankResultRevision = reader.state.value.crankResultRevision + 1,
            crankResultConnectionGeneration = generation + 99,
        )
        assertFalse(result.await())
    }

    @Test
    fun standaloneCrankTimeoutCannotPromoteTheRetainedOldCurveToSuccess() = runBlocking {
        val reader = FakeReader()
        reader.onStart = { reader.state.value = reader.state.value.copy(crankTest = lastStart) }
        assertFalse(runHistoryReads(listOf(HistorySyncRead.LATEST_START), address, generation, reader, timeoutMillis = 100L))
        assertEquals(lastStart, reader.state.value.crankTest)
        assertEquals(listOf(HistorySyncRead.LATEST_START), reader.started)
    }
}
