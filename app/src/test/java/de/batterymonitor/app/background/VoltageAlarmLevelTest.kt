package de.batterymonitor.app.background

import org.junit.Assert.assertEquals
import org.junit.Test

class VoltageAlarmLevelTest {
    @Test fun highestSeverityWinsAcrossDeviceStatusAndSoc() {
        assertEquals(2, voltageAlarmLevel(2, 0, 60, 30))
        assertEquals(2, voltageAlarmLevel(1, 30, 60, 30))
        assertEquals(2, voltageAlarmLevel(3, 80, 60, 30))
        assertEquals(1, voltageAlarmLevel(2, 80, 60, 30))
        assertEquals(1, voltageAlarmLevel(1, 60, 60, 30))
        assertEquals(0, voltageAlarmLevel(1, 61, 60, 30))
    }
}
