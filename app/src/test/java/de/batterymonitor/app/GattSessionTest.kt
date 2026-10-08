package de.batterymonitor.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.TimeoutCancellationException
import org.junit.Assert.*
import org.junit.Test

class GattSessionTest {
    @Test fun successfulTaskReleasesBeforeReturning() = runBlocking {
        val events = mutableListOf<String>()
        val result = withGattSession(1000, { events += "connect" }, { events += "ready" }, { events += "disconnect" }) {
            events += "task"; 42
        }
        assertEquals(42, result)
        assertEquals(listOf("connect", "ready", "task", "disconnect"), events)
    }

    @Test fun connectionFailureStillCleansUpWithoutRunningTask() = runBlocking {
        var cleaned = false
        var ran = false
        try {
            withGattSession(1000, { error("connection failed") }, {}, { cleaned = true }) { ran = true }
            fail("Expected failure")
        } catch (_: IllegalStateException) { }
        assertTrue(cleaned)
        assertFalse(ran)
    }

    @Test fun operationFailureReleasesConnection() = runBlocking {
        var cleaned = false
        try {
            withGattSession(1000, {}, {}, { cleaned = true }) { error("readback mismatch") }
            fail("Expected failure")
        } catch (_: IllegalStateException) { }
        assertTrue(cleaned)
    }

    @Test fun cancellingWhileWaitingForDeviceReleasesConnection() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        var cleaned = false
        val job = launch {
            withGattSession(1000, {}, { entered.complete(Unit); awaitCancellation() }, { cleaned = true }) { fail("Must not run") }
        }
        entered.await()
        job.cancelAndJoin()
        assertTrue(cleaned)
    }

    @Test fun timeoutReleasesConnection() = runBlocking {
        var cleaned = false
        try {
            withGattSession(20, {}, {}, { cleaned = true }) { awaitCancellation() }
            fail("Expected timeout")
        } catch (_: TimeoutCancellationException) { }
        assertTrue(cleaned)
    }
}
