package de.batterymonitor.app.background

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundScanTimestampsTest {
    @Test fun delayedBatchKeepsObservationTimeInsteadOfDeliveryTime() {
        assertEquals(
            1_700_000_000_000L,
            BackgroundScanTimestamps.receivedAtMillis(
                timestampNanos = 60_000_000_000L,
                nowElapsedNanos = 90_000_000_000L,
                nowMillis = 1_700_000_030_000L,
            ),
        )
    }

    @Test fun missingOrFutureScanTimestampsCannotClaimFreshness() {
        assertNull(BackgroundScanTimestamps.receivedAtMillis(0L, 100L, 1_700_000_000_000L))
        assertNull(BackgroundScanTimestamps.receivedAtMillis(-1L, 100L, 1_700_000_000_000L))
        assertNull(BackgroundScanTimestamps.receivedAtMillis(101L, 100L, 1_700_000_000_000L))
    }

    @Test fun olderQueuedPacketCannotReplaceNewerReadingAfterWallClockChange() {
        assertFalse(BackgroundScanTimestamps.isNewer(90L, 2_000L, 4, 100L, 1_000L, 4))
    }

    @Test fun samePacketDoesNotRefreshItsTimestampOnSecondDelivery() {
        assertFalse(BackgroundScanTimestamps.isNewer(100L, 2_000L, 4, 100L, 1_000L, 4))
    }

    @Test fun freshPacketStillUpdatesAfterClockMovesBackwards() {
        assertTrue(BackgroundScanTimestamps.isNewer(110L, 900L, 4, 100L, 1_000L, 4))
    }

    @Test fun rebootDoesNotFreezeCacheUntilPreviousUptimeIsReached() {
        assertTrue(BackgroundScanTimestamps.isNewer(10L, 900L, 5, 100L, 1_000L, 4))
        assertFalse(BackgroundScanTimestamps.isNewer(1_000L, 2_000L, 4, 10L, 900L, 5))
    }

    @Test fun legacyCacheUsesStoredObservationTimeWhenBootIsUnknown() {
        assertTrue(BackgroundScanTimestamps.isNewer(10L, 1_100L, 5, 0L, 1_000L, -1))
        assertFalse(BackgroundScanTimestamps.isNewer(10L, 900L, 5, 0L, 1_000L, -1))
    }
}
