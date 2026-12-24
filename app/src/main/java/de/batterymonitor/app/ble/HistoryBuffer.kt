package de.batterymonitor.app.ble

import de.batterymonitor.app.protocol.Bm2Protocol
import java.io.ByteArrayOutputStream

/** Screen only the new bytes (including a split FF FE FE). The protocol
 * parser still verifies the header and trailer before accepting a frame. */
internal class HistoryBuffer : ByteArrayOutputStream() {
    fun append(packet: ByteArray): ByteArray? {
        val first = (count - 2).coerceAtLeast(0)
        write(packet)
        for (i in first until count - 2) {
            if (buf[i] == 0xff.toByte() && buf[i+1] == 0xfe.toByte() && buf[i+2] == 0xfe.toByte()) {
                return toByteArray().takeIf { Bm2Protocol.hasHistoryTerminator(it) }
            }
        }
        return null
    }
}

// E3 has a 16-byte header and four bytes per requested slot. Reserve
// completion for a validated result, even if a duplicate header was sent.
internal fun historyPercent(bytes: Int, slots: Int?): Int? {
    if (slots == null || slots <= 0) return null
    return ((bytes - 16L).coerceAtLeast(0) * 100 / (4L * slots)).coerceAtMost(99).toInt()
}
