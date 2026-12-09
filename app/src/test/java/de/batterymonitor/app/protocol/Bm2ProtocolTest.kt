package de.batterymonitor.app.protocol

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
    fun `decrypts concatenated independently encrypted blocks`() {
        val a = hex("F5 4F 41 4C 00 10 00 20 00 00 00 00 00 00 00 00")
        val b = hex("E7 00 00 1A 00 00 00 00 00 00 00 00 00 00 00 00")
        val encrypted = Bm2Protocol.encrypt(a) + Bm2Protocol.encrypt(b)
        assertArrayEquals(a + b, Bm2Protocol.decrypt(encrypted))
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
        assertArrayEquals(hex("E3 00 00 00 01 02 03"), Bm2Protocol.historyRequest(0x010203))
    }

    @Test
    fun `maps verified E8 battery types`() {
        val lead = requireNotNull(Bm2Protocol.parseBatteryType(hex("E8 01 01 02 00 00")))
        val agm = requireNotNull(Bm2Protocol.parseBatteryType(hex("E8 01 02 01 00 00")))
        val custom = requireNotNull(Bm2Protocol.parseBatteryType(hex("E8 01 03 02 00 00")))
        assertEquals("Gewöhnliche 12-V-Blei-Säure-Batterie", Bm2Protocol.batteryTypeLabel(lead))
        assertEquals("AGM-Batterie", Bm2Protocol.batteryTypeLabel(agm))
        assertEquals("Benutzerdefiniert · Spannung entspricht Leistung", Bm2Protocol.batteryTypeLabel(custom))
    }

    @Test
    fun `builds verified E8 battery type write`() {
        assertArrayEquals(hex("E8 02 02 01"), Bm2Protocol.batteryTypeWrite(2))
        assertArrayEquals(hex("E8 02 03 02"), Bm2Protocol.batteryTypeWrite(3, 2))
    }

    @Test
    fun `builds verified E9 SOC point write`() {
        assertArrayEquals(hex("E9 02 04 04 CD"), Bm2Protocol.socCurveWritePoint(40, 12.29f))
        assertArrayEquals(hex("E9 02 0A 05 0A"), Bm2Protocol.socCurveWritePoint(100, 12.90f))
    }

    @Test
    fun `recognizes E9 part markers`() {
        assertEquals(1, Bm2Protocol.socCurvePartNumber(hex("E9 01 00 01 00 00")))
        assertEquals(2, Bm2Protocol.socCurvePartNumber(hex("E9 01 00 02 00 00")))
    }

    @Test
    fun `heuristically parses 11 E9 curve values`() {
        val packed = "50A5004F64EC4E24D84CE4C44BA4B04A6"
        val part1Payload = packed.substring(0, 24)
        val part2Payload = packed.substring(24)
        val part1 = hex("E9 01 00 01 $part1Payload 00 00")
        val part2 = hex("E9 01 00 02 $part2Payload 00 00 00")
        val curve = Bm2Protocol.parseSocCurve(part1, part2)
        assertEquals(11, curve.voltages.size)
        assertEquals(12.90f, curve.voltages.first(), 0.001f)
        assertEquals(11.90f, curve.voltages.last(), 0.001f)
    }

    @Test
    fun `parses V9 history after total 16 byte header`() {
        val transfer = hex(
            "FF FF FE " +
                "00 00 00 00 00 00 00 00 00 00 00 00 00 " +
                "4F 71 23 42 " +
                "4F 45 67 83 " +
                "FF FE FE",
        )

        val parsed = requireNotNull(Bm2Protocol.parseHistoryTransfer(transfer))
        assertEquals(2, parsed.samples.size)
        assertEquals(16 * 2, parsed.headerHex.length)
        assertEquals(8, parsed.rawPayloadBytes)
        assertEquals(0, parsed.trailingBytes)
        assertEquals(12.71f, parsed.samples[0].voltage, 0.001f)
        assertEquals(1, parsed.samples[0].unknownNibble)
        assertEquals(0x234, parsed.samples[0].secondaryRaw)
        assertEquals(2, parsed.samples[0].eventType)
        assertEquals(12.68f, parsed.samples[1].voltage, 0.001f)
        assertEquals(5, parsed.samples[1].unknownNibble)
        assertEquals(0x678, parsed.samples[1].secondaryRaw)
        assertEquals(3, parsed.samples[1].eventType)
    }

    @Test
    fun `rejects repeated history start marker inside payload`() {
        val header = hex("FF FF FE " + "00 ".repeat(13))
        val transfer = header + hex("FFFFFE00 51611113 5DF10002 FF FE FE 00 00 15")
        org.junit.Assert.assertNull(Bm2Protocol.parseHistoryTransfer(transfer))
        org.junit.Assert.assertNull(Bm2Protocol.parseHistoryTransfer(transfer, expectedSlotCount = 3))
    }

    @Test
    fun `history tolerates count and footer discrepancies without losing valid samples`() {
        val header = hex("FF FF FE " + "00 ".repeat(13))
        val samples = hex("51611113 00000000 5DF10002")
        val valid = header + samples + hex("FF FE FE 00 00 15")
        val parsed = requireNotNull(Bm2Protocol.parseHistoryTransfer(valid, expectedSlotCount = 3))
        assertEquals(listOf(0, 2), parsed.samples.map { it.slotIndex })
        assertEquals(1, parsed.zeroBlocks)
        assertEquals(emptyList<String>(), parsed.diagnostics)
        val variants = listOf(
            valid to 4,
            valid.dropLast(1).toByteArray() to 3,
            (header + samples + hex("FF FE FE 00 00 14")) to 3,
            (header + samples + hex("00 FF FE FE")) to 3,
        )
        for ((bytes, requested) in variants) {
            org.junit.Assert.assertTrue(Bm2Protocol.hasHistoryTerminator(bytes))
            val recovered = requireNotNull(Bm2Protocol.parseHistoryTransfer(bytes, expectedSlotCount = requested))
            assertEquals(parsed.samples, recovered.samples)
            org.junit.Assert.assertTrue(recovered.diagnostics.isNotEmpty())
        }
    }

    @Test
    fun `opaque header contents are not payload markers`() {
        val header = hex("FF FF FE FF FE FE FF FF FE 00 00 00 00 00 00 00")
        val samples = hex("51611113 5DF10002")
        org.junit.Assert.assertFalse(Bm2Protocol.hasHistoryTerminator(header))
        val data = header + samples + hex("FF FE FE")
        org.junit.Assert.assertTrue(Bm2Protocol.hasHistoryTerminator(data))
        assertEquals(2, requireNotNull(Bm2Protocol.parseHistoryTransfer(data, expectedSlotCount = 2)).samples.size)
    }

    @Test
    fun `identical repeated initial header is not decoded as samples`() {
        val header = hex("FF FF FE " + "00 ".repeat(13))
        val samples = hex("51611113 5DF10002")
        val end = hex("FF FE FE 00 00 11")
        val normal = requireNotNull(Bm2Protocol.parseHistoryTransfer(header + samples + end, 2))
        val duplicate = requireNotNull(Bm2Protocol.parseHistoryTransfer(header + header + samples + end, 2))
        assertEquals(normal.samples, duplicate.samples)
        org.junit.Assert.assertTrue(duplicate.diagnostics.isNotEmpty())
        org.junit.Assert.assertNull(Bm2Protocol.parseHistoryTransfer(header + samples + header + samples + end, 2))
        org.junit.Assert.assertFalse(Bm2Protocol.hasHistoryTerminator(header + samples))
    }

    @Test
    fun `parses real style crank response`() {
        val parsed = requireNotNull(Bm2Protocol.parseCrankTest(hex("F4 FF 00 01 38 02 4F 63 80 FF FE FE")))
        assertEquals(1, parsed.block)
        assertEquals(8.96f, parsed.crankVoltage, 0.001f)
        assertEquals(2, parsed.status)
        assertEquals(2, parsed.curve.size)
        assertEquals(12.70f, parsed.curve[0], 0.001f)
        assertEquals(8.96f, parsed.curve[1], 0.001f)
    }

    @Test
    fun `corrects crank age using 25 Hz time fields`() {
        val live = LiveData(12.5f, 1, 99, timeB = 745, timeC = 1545)
        assertEquals(88.0f, Bm2Protocol.estimatedCrankAgeSeconds(1, live)!!, 0.01f)
    }

    @Test
    fun `parses charge result`() {
        val parsed = requireNotNull(Bm2Protocol.parseChargeTest(hex("FE 01 59 95 A4 00 00 00")))
        assertEquals(1, parsed.status)
        assertEquals(14.33f, parsed.idleVoltage, 0.001f)
        assertEquals(14.44f, parsed.highVoltage, 0.001f)
    }

    private fun hex(value: String): ByteArray = value
        .replace(" ", "")
        .replace("\n", "")
        .chunked(2)
        .filter { it.length == 2 }
        .map { it.toInt(16).toByte() }
        .toByteArray()
}
