package de.batterymonitor.app.background

import org.junit.Assert.*
import org.junit.Test

class NotificationDeliveryPolicyTest {
    @Test fun failedEscalationRemainsEligible() {
        assertEquals(0, notifiedAlarmLevel(0, 1, false))
        assertEquals(1, notifiedAlarmLevel(1, 2, false))
        assertEquals(2, notifiedAlarmLevel(1, 2, true))
        assertEquals(0, notifiedAlarmLevel(2, 0, false))
        assertEquals(1, notifiedAlarmLevel(2, 1, false))
    }

    @Test fun periodicReportUsesOnlyLastSuccessfulPostAndHandlesClockReset() {
        val interval = 9 * 3_600_000L
        val now = 100_000_000L
        assertTrue(periodicNotificationDue(now, 0L, interval))
        assertTrue(periodicNotificationDue(now + 1_000L, 0L, interval))
        assertFalse(periodicNotificationDue(now + 1_000L, now, interval))
        assertTrue(periodicNotificationDue(now + interval, now, interval))
        assertTrue(periodicNotificationDue(now - 1_000L, now, interval))
    }

    @Test fun cachedReadingMustBeFreshAndOrderedButCanBeRetried() {
        val now = 1_000_000L
        assertTrue(freshOrderedAlertReading(now - 1_000, now - 1_000, now))
        assertFalse(freshOrderedAlertReading(now - 31_000, 0, now))
        assertFalse(freshOrderedAlertReading(now - 2_000, now - 1_000, now))
        assertFalse(freshOrderedAlertReading(now + 1_000, 0, now))
        assertTrue(freshOrderedAlertReading(now, now + 3_600_000, now))
    }
}
