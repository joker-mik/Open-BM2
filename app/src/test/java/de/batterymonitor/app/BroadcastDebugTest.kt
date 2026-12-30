package de.batterymonitor.app

import org.junit.Assert.*
import org.junit.Test

class BroadcastDebugTest {
    @Test fun realV9AdvertisementShowsRawCipherAndStartBytes() {
        val raw = "0201060302f0ff11ff348f31e95b8a0db43bd695b8d7ed2287".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val decoded = BroadcastDebug.blocks(raw).joinToString("\n")
        assertTrue(decoded.contains("FF   34 8F 31 E9"))
        assertTrue(decoded.contains("BM2  47 E6 75 7B 54 50"))
        assertTrue(decoded.contains("03 80 = 8.96 V"))
        assertTrue(BroadcastDebug.blocks(raw.dropLast(1).toByteArray()).isEmpty())
    }

    @Test fun recordingIsOptInFilteredBoundedAndPausable() {
        BroadcastDebug.clear()
        fun add(t: Long, address: String = "AA") =
            BroadcastDebug.record(address, byteArrayOf(0), t, t, -60, "Scan", "test")
        try {
            add(1)
            BroadcastDebug.toggle("aa")
            add(2, "BB")
            assertTrue(BroadcastDebug.session.value.packets.isEmpty())
            for (i in 1L..101L) add(i)
            add(101)
            BroadcastDebug.toggle("aa")
            add(102)
            val log = BroadcastDebug.session.value.packets
            assertEquals(100, log.size)
            assertEquals(101L, log.first().time)
            assertEquals(2L, log.last().time)
        } finally { BroadcastDebug.clear() }
    }
}
