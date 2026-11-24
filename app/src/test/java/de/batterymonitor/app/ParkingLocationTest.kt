package de.batterymonitor.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParkingLocationTest {
    @Test fun freshChargingExitMarksParking() {
        for (status in 1..3) assertTrue(parkingTransition(4, status, 1000, 2000))
        assertFalse(parkingTransition(4, 4, 1000, 2000))
        assertFalse(parkingTransition(4, 0, 1000, 2000))
        assertFalse(parkingTransition(2, 1, 1000, 2000))
        assertFalse(parkingTransition(4, 1, 1000, 1000))
        assertFalse(parkingTransition(4, 1, 1000, 32000))
    }
}
