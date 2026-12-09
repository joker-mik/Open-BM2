package de.batterymonitor.app.protocol

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class ArchivedHistoryReplayTest {
    @Test fun archivedSeptemberV9TransfersRemainReadable() {
        val relative = "docs/captures/2026-09-08/restored/data"
        val root = listOf(File(relative), File("../$relative"), File("../../$relative"))
            .firstOrNull { it.isDirectory }
        if (System.getenv("CI") == "true") {
            requireNotNull(root) { "CI must restore the verified September BM2 captures before unit tests" }
        }
        // Local developers can run the standard restore_captures.py script
        // before tests; do not require Python for ordinary local builds.
        assumeTrue(root != null)
        val files = requireNotNull(root).walkTopDown().filter { it.isFile }.associateBy { it.name }
        val before = requireNotNull(files["vortest_recovered.bin"]).readBytes()
        val after = requireNotNull(files["nachtest_recovered.bin"]).readBytes()
        for (capture in listOf(before, after)) {
            assertTrue(Bm2Protocol.hasHistoryTerminator(capture))
            val historical = requireNotNull(Bm2Protocol.parseHistoryTransfer(capture, expectedSlotCount = 720))
            assertTrue(historical.samples.isNotEmpty())
            assertTrue(historical.samples.none { (it.rawValue ushr 8) == 0xFFFFFEL })
        }
        val post = requireNotNull(Bm2Protocol.parseHistoryTransfer(after, expectedSlotCount = 720))
        assertEquals(720, post.samples.size)
        assertEquals(listOf(0x50E11113L, 0x5A111111L, 0x5A613802L, 0x4EF11111L),
            post.samples.take(4).map { it.rawValue })
    }
}
