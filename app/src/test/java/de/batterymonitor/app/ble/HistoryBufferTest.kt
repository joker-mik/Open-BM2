package de.batterymonitor.app.ble

import org.junit.Assert.*
import org.junit.Test

class HistoryBufferTest {
    @Test fun splitTrailerAndReset() {
        val buffer = HistoryBuffer()
        val frame = byteArrayOf(-1,-1,-2) + ByteArray(13) + byteArrayOf(0x50,0,0,0,-1,-2,-2)
        for (split in 1 until frame.size) {
            buffer.reset()
            assertNull(buffer.append(frame.copyOfRange(0, split)))
            assertArrayEquals(frame, buffer.append(frame.copyOfRange(split, frame.size)))
        }
    }

    @Test fun rejectsTrailerInsideHeader() {
        val buffer = HistoryBuffer()
        assertNull(buffer.append(byteArrayOf(-1,-1,-2,-1,-2,-2) + ByteArray(10)))
        assertNull(buffer.append(ByteArray(16)))
    }

    @Test fun progressExcludesHeaderAndDoesNotClaimSuccess() {
        assertNull(historyPercent(0, null))
        assertNull(historyPercent(16, 0))
        assertEquals(0, historyPercent(0, 100))
        assertEquals(0, historyPercent(16, 100))
        assertEquals(50, historyPercent(216, 100))
        assertEquals(99, historyPercent(432, 100))
    }
}
