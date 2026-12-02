package de.batterymonitor.app.background

import org.junit.Assert.*
import org.junit.Test

class CrankAutoReadPreferencesTest {
    @Test fun chargingEdgeIsOneShotUntilChargingEnds() {
        assertTrue(chargingEdge(null, 4))
        assertFalse(chargingEdge(true, 4))
        assertFalse(chargingEdge(true, 1))
        assertFalse(chargingEdge(false, 2))
        assertTrue(chargingEdge(false, 4))
    }
}
