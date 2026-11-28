package de.batterymonitor.app.background

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundChargingProbeTest {
    @Test fun eligibleWithoutChargingAndEnabled() {
        assertTrue(shouldProbeInBackground(true, 1, 0L, 200_000L))
        assertFalse(shouldProbeInBackground(false, 1, 0L, 200_000L))
        assertFalse(shouldProbeInBackground(true, 4, 0L, 200_000L))
    }

    @Test fun retriesAfterCooldownOrClockReset() {
        assertFalse(shouldProbeInBackground(true, 2, 100_000L, 219_999L))
        assertTrue(shouldProbeInBackground(true, 2, 100_000L, 220_000L))
        assertTrue(shouldProbeInBackground(true, 2, 100_000L, 90_000L))
    }
}
