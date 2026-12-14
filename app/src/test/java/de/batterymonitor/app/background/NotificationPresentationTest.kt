package de.batterymonitor.app.background

import de.batterymonitor.app.KnownDevice
import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationPresentationTest {
    private val address = "AA:BB:CC:DD:EE:01"
    private val other = "AA:BB:CC:DD:EE:02"
    private val subject = "Spannungsbericht"

    @Test fun currentCustomNameIsUsedForEveryAlertType() {
        for (alert in listOf(subject, "Batteriewarnung", "Batterie kritisch",
            "Ungewöhnlicher Startvorgang", "Spannung zu hoch", "Ladespannung ungenügend")) {
            assertEquals("Mein Auto: $alert",
                batteryNotificationTitle(address, alert, address.lowercase(), "Mein Auto", "Battery Monitor"))
        }
        assertEquals("Neuer Name: $subject",
            batteryNotificationTitle(address, subject, address, "Neuer Name", "Battery Monitor"))
    }

    @Test fun unnamedMonitorUsesSerialInsteadOfAdvertisingName() {
        for (name in listOf(null, "", "  ")) {
            assertEquals("AABBCCDDEE01: $subject",
                batteryNotificationTitle(address, subject, address, name, "Battery Monitor"))
        }
    }

    @Test fun changingSelectionCannotRenameAnAlertFromAnotherMonitor() {
        val known = listOf(KnownDevice(address, "Battery Monitor", "Erstes Auto", 0L))
        assertEquals("Erstes Auto: $subject",
            batteryNotificationTitle(address, subject, other, "Zweites Auto", "Battery Monitor", known))
        assertEquals("AABBCCDDEE01: $subject",
            batteryNotificationTitle(address, subject, other, "Zweites Auto", "Battery Monitor"))
    }
}
