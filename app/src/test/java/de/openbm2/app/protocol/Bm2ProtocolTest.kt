package de.openbm2.app.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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

    @Test
    fun `parses history samples 16 bytes from marker start`() {
        val transfer = hex(
            "FF FF FE " +
                "01 02 03 04 05 06 07 08 09 0A 0B 0C 0D " +
                "4F 71 23 42 " +
                "4F 45 67 83 " +
                "FF FE FE",
        )

        val parsed = Bm2Protocol.parseHistoryTransfer(transfer)
        assertNotNull(parsed)
        parsed!!
        assertEquals(2, parsed.samples.size)
        assertEquals(16 * 2, parsed.headerHex.length)
        assertEquals(8, parsed.rawPayloadBytes)
        assertEquals(0, parsed.zeroBlocks)
        assertEquals(0, parsed.trailingBytes)

        assertEquals(12.71f, parsed.samples[0].voltage, 0.001f)
        assertEquals(0x1234, parsed.samples[0].unknown16)
        assertEquals(2, parsed.samples[0].eventType)
        assertEquals(0L, parsed.samples[0].slotIndex.toLong())

        assertEquals(12.68f, parsed.samples[1].voltage, 0.001f)
        assertEquals(0x5678, parsed.samples[1].unknown16)
        assertEquals(3, parsed.samples[1].eventType)
    }

    @Test
    fun `keeps zero block as diagnostic but omits it from interpreted samples`() {
        val transfer = hex(
            "FF FF FE " +
                "00 00 00 00 00 00 00 00 00 00 00 00 00 " +
                "4F 71 23 42 " +
                "00 00 00 00 " +
                "4F 45 67 83 " +
                "FF FE FE",
        )

        val parsed = requireNotNull(Bm2Protocol.parseHistoryTransfer(transfer))
        assertEquals(2, parsed.samples.size)
        assertEquals(1, parsed.zeroBlocks)
        assertEquals(0, parsed.samples[0].slotIndex)
        assertEquals(2, parsed.samples[1].slotIndex)
    }

    private fun hex(value: String): ByteArray = value
        .replace(" ", "")
        .replace("\n", "")
        .chunked(2)
        .map { it.toInt(16).toByte() }
        .toByteArray()
}
