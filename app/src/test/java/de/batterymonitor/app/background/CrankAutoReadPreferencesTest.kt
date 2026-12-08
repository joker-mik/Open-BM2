package de.batterymonitor.app.background

import de.batterymonitor.app.HistorySyncMode
import org.junit.Assert.*
import org.junit.Test

class CrankAutoReadPreferencesTest {
    @Test fun onlyChargingStartArmsOneReadPerPhase() {
        val idle = CrankReadQueue().observeStatus(1)
        assertFalse(idle.pending)
        val charging = idle.observeStatus(4)
        assertTrue(charging.pending)
        val done = charging.acknowledge(charging.revision)
        assertFalse(done.observeStatus(4).pending)
        val ended = charging.observeStatus(2)
        assertFalse(ended.pending)
        assertFalse(ended.observeStatus(3).pending)
        assertNull(ended.reserve(100_000L, 99_999L))
        val next = ended.observeStatus(4)
        assertTrue(next.pending)
        assertNotEquals(charging.revision, next.revision)
        assertEquals(next, next.observeStatus(0))
    }

    @Test fun neverAndAlwaysCannotArmStandaloneCrankReads() {
        for (mode in listOf(HistorySyncMode.NEVER, HistorySyncMode.ALWAYS)) {
            val oldPending = CrankReadQueue().observeStatus(4)
            val cleared = oldPending.observeStatus(4, mode)
            assertFalse(cleared.pending)
            assertNull(cleared.reserve(100_000L, 99_999L))
            assertFalse(cleared.observeStatus(1, mode).observeStatus(4, mode).pending)
        }
    }

    @Test fun connectionFailureRetriesAtNextFreshSignalWithoutWaitingAMinute() {
        val queued = CrankReadQueue().observeStatus(4)
        val attempt = requireNotNull(queued.reserve(100_000L, 99_999L))
        assertTrue(attempt.pending)
        assertNull(attempt.reserve(100_001L, 100_001L))
        val failed = attempt.release(attempt.leaseId, 102_000L)
        assertTrue(failed.pending)
        // Do not repeatedly reuse the pre-failure advertisement.
        assertNull(failed.reserve(102_001L, 100_001L))
        assertNotNull(failed.reserve(102_002L, 102_001L))
        // Stale or future observations are not proof of range.
        assertNull(failed.reserve(120_000L, 110_000L))
        assertNull(failed.reserve(120_000L, 120_001L))
    }

    @Test fun newEvidenceCannotBypassAnActiveReservation() {
        val original = requireNotNull(CrankReadQueue().observeStatus(4).reserve(100_000L, 99_999L))
        val newer = original.observeStatus(1).observeStatus(4)
        assertNull(newer.reserve(100_001L, 100_001L))
        val released = newer.release(original.leaseId, 102_000L)
        assertNotNull(released.reserve(102_002L, 102_001L))
    }

    @Test fun expiredLeaseCanRecoverAfterProcessDeath() {
        val attempt = requireNotNull(CrankReadQueue().observeStatus(4).reserve(100_000L, 99_999L))
        val expiresAt = 100_000L + CRANK_LEASE_MS
        assertNull(attempt.reserve(expiresAt - 1, expiresAt - 1))
        assertNull(attempt.reserve(expiresAt, 99_999L))
        val replacement = requireNotNull(attempt.reserve(expiresAt, expiresAt))
        assertNotEquals(attempt.leaseId, replacement.leaseId)
        assertEquals(replacement, replacement.release(attempt.leaseId, expiresAt + 1))
    }

    @Test fun completedReadDoesNotConsumeNewerEvidence() {
        val original = requireNotNull(CrankReadQueue().observeStatus(4).reserve(100_000L, 99_999L))
        val newer = original.observeStatus(1).observeStatus(4)
        assertTrue(newer.acknowledge(original.revision).pending)
        assertFalse(newer.acknowledge(newer.revision).pending)
        val done = original.acknowledge(original.revision).release(original.leaseId, 102_000L)
        assertFalse(done.pending)
        assertNull(done.reserve(102_002L, 102_001L))
    }
}
