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

    @Test fun connectionFailureLeavesPendingAndRetryIsThrottled() {
        val queued = CrankReadQueue().enqueue()
        val attempt = requireNotNull(queued.reserve(100_000L))
        assertTrue(attempt.pending)
        assertNull(attempt.reserve(100_001L))
        val failed = attempt.release(attempt.leaseId)
        assertTrue(failed.pending)
        assertNull(failed.reserve(100_000L + CRANK_RETRY_MS - 1))
        assertNotNull(failed.reserve(100_000L + CRANK_RETRY_MS))
    }

    @Test fun expiredLeaseCanRecoverAfterProcessDeath() {
        val attempt = requireNotNull(CrankReadQueue().enqueue().reserve(100_000L))
        assertNull(attempt.reserve(100_000L + CRANK_LEASE_MS - 1))
        val replacement = requireNotNull(attempt.reserve(100_000L + CRANK_LEASE_MS))
        assertNotEquals(attempt.leaseId, replacement.leaseId)
        assertEquals(replacement, replacement.release(attempt.leaseId))
    }

    @Test fun completedReadDoesNotConsumeNewerEvidence() {
        val original = requireNotNull(CrankReadQueue().enqueue().reserve(100_000L))
        val newer = original.enqueue()
        assertTrue(newer.acknowledge(original.revision).pending)
        assertFalse(newer.acknowledge(newer.revision).pending)
        val done = original.acknowledge(original.revision).release(original.leaseId)
        assertFalse(done.pending)
        assertNull(done.reserve(100_000L + CRANK_LEASE_MS))
    }
}
