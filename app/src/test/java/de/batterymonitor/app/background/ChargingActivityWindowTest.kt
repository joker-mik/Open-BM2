package de.batterymonitor.app.background

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargingActivityWindowTest {
    @Test fun requiresThirtySecondsOfObservedActivity() {
        val window = ChargingActivityWindow()
        assertFalse(window.observe(true, 1000))
        assertFalse(window.observe(true, 30999))
        assertTrue(window.observe(true, 31000))
        assertFalse(window.observe(false, 31001))
        assertFalse(window.observe(true, 31002))
    }

    @Test fun disconnectAndMissingSamplesRestartTheWindow() {
        val window = ChargingActivityWindow()
        assertFalse(window.observe(true, 1000))
        window.reset()
        assertFalse(window.observe(true, 31000))
        assertFalse(window.observe(true, 65000))
    }
}
