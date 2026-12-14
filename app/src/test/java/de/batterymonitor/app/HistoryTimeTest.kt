package de.batterymonitor.app

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class HistoryTimeTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private fun time(value: String) = Instant.parse(value).toEpochMilli()
    @Test fun oddLocalMinuteAtE7NotE3Completion() {
        assertEquals(time("2026-12-09T15:49:00Z"), historyOemAnchorMillis(time("2026-12-09T15:50:35Z"), zone))
        assertEquals(time("2026-12-09T15:51:00Z"), historyOemAnchorMillis(time("2026-12-09T15:51:42Z"), zone))
        assertEquals(time("2026-12-09T15:59:00Z"), historyOemAnchorMillis(time("2026-12-09T16:00:00Z"), zone))
        assertEquals(time("2026-12-09T15:59:00Z"), historyOemAnchorMillis(time("2026-12-09T16:00:00Z"), ZoneId.of("UTC")))
        assertEquals(time("2026-12-09T15:50:00Z"), historyOemAnchorMillis(time("2026-12-09T15:50:35Z"), ZoneId.of("Asia/Kathmandu")))
    }
}
