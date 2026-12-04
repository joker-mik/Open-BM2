package de.batterymonitor.app.background

import org.junit.Assert.*
import org.junit.Test

class CrankAutoReadPreferencesTest {
    @Test fun onlySavedStartRegisterChangesAreEvidence() {
        val baseline = crankSignature(10.21f, 1)
        assertTrue(isNewCrankEvidence(null, baseline))
        assertFalse(isNewCrankEvidence(baseline, crankSignature(10.21f, 1)))
        assertTrue(isNewCrankEvidence(baseline, crankSignature(10.22f, 1)))
        assertTrue(isNewCrankEvidence(baseline, crankSignature(10.21f, 2)))
        assertFalse(isNewCrankEvidence(baseline, crankSignature(0f, 0)))
        assertNull(crankSignature(Float.NaN, 1))
    }

    @Test fun connectionFailureRetriesAtNextFreshSignalWithoutWaitingAMinute() {
        val queued = CrankReadQueue().enqueue()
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
        val original = requireNotNull(CrankReadQueue().enqueue().reserve(100_000L, 99_999L))
        val newer = original.enqueue()
        assertNull(newer.reserve(100_001L, 100_001L))
        val released = newer.release(original.leaseId, 102_000L)
        assertNotNull(released.reserve(102_002L, 102_001L))
    }

    @Test fun expiredLeaseCanRecoverAfterProcessDeath() {
        val attempt = requireNotNull(CrankReadQueue().enqueue().reserve(100_000L, 99_999L))
        val expiresAt = 100_000L + CRANK_LEASE_MS
        assertNull(attempt.reserve(expiresAt - 1, expiresAt - 1))
        assertNull(attempt.reserve(expiresAt, 99_999L))
        val replacement = requireNotNull(attempt.reserve(expiresAt, expiresAt))
        assertNotEquals(attempt.leaseId, replacement.leaseId)
        assertEquals(replacement, replacement.release(attempt.leaseId, expiresAt + 1))
    }

    @Test fun completedReadDoesNotConsumeNewerEvidence() {
        val original = requireNotNull(CrankReadQueue().enqueue().reserve(100_000L, 99_999L))
        val newer = original.enqueue()
        assertTrue(newer.acknowledge(original.revision).pending)
        assertFalse(newer.acknowledge(newer.revision).pending)
        val done = original.acknowledge(original.revision).release(original.leaseId, 102_000L)
        assertFalse(done.pending)
        assertNull(done.reserve(102_002L, 102_001L))
    }
}
