package de.batterymonitor.app

import org.junit.Assert.*
import org.junit.Test

class ParkingPrivacyTest {
    @Test
    fun optOutRejectsPastAndFutureEvents() {
        for (eventAt in listOf(1_000L, 10_000L, 20_000L)) {
            assertFalse(parkingEventAllowed(false, 10_000L, eventAt))
        }
    }

    @Test
    fun optInAllowsFutureEventsWithoutRevivingEarlierStopsOrDelayedSamples() {
        assertTrue(parkingEventAllowed(true, 0L, 1_000L)) // Existing installations keep their default.
        assertFalse(parkingEventAllowed(true, 10_000L, 9_999L))
        assertTrue(parkingEventAllowed(true, 10_000L, 10_000L))
        assertTrue(parkingEventAllowed(true, 10_000L, 10_001L))
    }

    @Test
    fun cleanupIncludesForgottenDevicesBackupsAndPrefsNotWrittenToDiskYet() {
        val names = parkingPreferenceNames(
            listOf("parking_A.xml", "parking_FORGOTTEN.xml", "parking_BACKUP.xml.bak",
                "parking_A.xml.bak", "batterymonitor_parking_settings.xml", "batterymonitor_user.xml",
                "unrelated.xml", "parking_not_a_preference.txt"),
            listOf("parking_A", "parking_NOT_ON_DISK"),
        )
        assertEquals(setOf("parking_A", "parking_FORGOTTEN", "parking_BACKUP", "parking_NOT_ON_DISK"), names)
    }

    @Test
    fun disablingCancelsEveryRequestAndCallsEachCompletionExactlyOnce() {
        val sessions = ParkingCaptureSessions()
        var cleanups = 0
        var completions = 0
        var saves = 0
        val first = sessions.register({ cleanups++ }, { completions++ })
        val second = sessions.register({ cleanups++ }, { completions++ })

        sessions.cancelAll()
        sessions.cancelAll()
        sessions.finish(first) { saves++ } // Delayed GPS callback.
        sessions.finish(second) { saves++ } // Delayed network callback or timeout.

        assertEquals(2, cleanups)
        assertEquals(2, completions)
        assertEquals(0, saves)
    }

    @Test
    fun disablingAndReenablingNeverAcceptsAnOldFixButNewCaptureCanSucceed() {
        val sessions = ParkingCaptureSessions()
        var oldDone = 0
        var newDone = 0
        val saved = mutableListOf<String>()
        val old = sessions.register({}, { oldDone++ })
        sessions.cancelAll()
        val fresh = sessions.register({}, { newDone++ })

        sessions.finish(old) { saved += "old" }
        sessions.finish(fresh) { saved += "new" }
        sessions.finish(fresh) { saved += "duplicate" }
        sessions.cancelAll()

        assertEquals(listOf("new"), saved)
        assertEquals(1, oldDone)
        assertEquals(1, newDone)
    }

    @Test
    fun successfulCaptureCannotFinishAgainWhenItsTimeoutOrSecondProviderFires() {
        val sessions = ParkingCaptureSessions()
        var cleanups = 0
        var completions = 0
        var saves = 0
        val request = sessions.register({ cleanups++ }, { completions++ })
        sessions.finish(request) { saves++ }
        sessions.finish(request) { saves++ }
        sessions.cancelAll()
        assertEquals(1, cleanups)
        assertEquals(1, completions)
        assertEquals(1, saves)
    }

    @Test
    fun generationIsInvalidatedBeforeCleanupCanDeliverAnotherQueuedFix() {
        val sessions = ParkingCaptureSessions()
        var saves = 0
        var completions = 0
        lateinit var second: ParkingCaptureSessions.Request
        sessions.register({ sessions.finish(second) { saves++ } }, { completions++ })
        second = sessions.register({}, { completions++ })
        sessions.cancelAll()
        assertEquals(0, saves)
        assertEquals(2, completions)
    }

    @Test
    fun oneFailingCompletionDoesNotPreventCancellationOfOtherRequests() {
        val sessions = ParkingCaptureSessions()
        var firstDone = 0
        var secondDone = 0
        val first = sessions.register({}, { firstDone++; error("receiver already finished") })
        sessions.register({}, { secondDone++ })
        sessions.cancelAll()
        sessions.finish(first) { fail("Cancelled capture must not save") }
        assertEquals(1, firstDone)
        assertEquals(1, secondDone)
    }

    @Test
    fun cleanupFailureStillFinishesReceiverAndDoesNotLeaveOtherRequestsRunning() {
        val sessions = ParkingCaptureSessions()
        var cleanups = 0
        var completions = 0
        val first = sessions.register({ cleanups++; error("provider stopped") }, { completions++ })
        val second = sessions.register({ cleanups++ }, { completions++ })
        sessions.cancelAll()
        sessions.finish(first) { fail("Failed cleanup must not revive capture") }
        sessions.finish(second) { fail("Cancelled capture must not save") }
        assertEquals(2, cleanups)
        assertEquals(2, completions)
    }
}
