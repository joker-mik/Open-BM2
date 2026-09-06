package de.openbm2.app.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class Bm2ProtocolTest {
    @Test
    fun `AES round trip keeps command prefix`() {
        val plain = byteArrayOf(0xE7.toByte(), 0x01)
        val decrypted = Bm2Protocol.decrypt(Bm2Protocol.encrypt(plain))
        assertEquals(16, decrypted.size)
        assertEquals(0xE7, decrypted[0].toInt() and 0xff)
        assertEquals(0x01, decrypted[1].toInt() and 0xff)
    }

    @Test
    fun `parses F5 live frame`() {
        val data = hex("F5 4F 41 4C 00 10 00 20 00 00 00 00 00 00 00 00")
        val live = requireNotNull(Bm2Protocol.parseLive(data))
        assertEquals(12.68f, live.voltage, 0.001f)
        assertEquals(1, live.status)
        assertEquals(76, live.soc)
        assertEquals(16, live.timeB)
        assertEquals(32, live.timeC)
    }

    @Test
    fun `parses E7 24 bit count`() {
        assertEquals(26, Bm2Protocol.parseHistoryCount(hex("E7 00 00 1A")))
    }

    @Test
    fun `builds E3 request big endian`() {
        assertArrayEquals(
            hex("E3 00 00 00 01 02 03"),
            Bm2Protocol.historyRequest(0x010203),
        )
    }

    private fun hex(value: String): ByteArray = value
        .replace(" ", "")
        .chunked(2)
        .map { it.toInt(16).toByte() }
        .toByteArray()
}
