package de.batterymonitor.app.ble

import de.batterymonitor.app.protocol.Bm2Protocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CrankTransferTest {
    @Test
    fun `delayed fragmented reply completes after three seconds only with its trailer`() {
        // Reconstructed fixture, not a new hardware capture. Header/packing:
        // docs/BM2_REFERENCE/07_13.md section 9. A 356-point curve is documented
        // in 14_19.md; the actual historic binary is not in this checkout.
        val points = List(356) { if (it in 100..130) 0x380 else 0x4F6 }
        val raw = crankBytes(points)
        val packets = encryptedPackets(raw)
        val transfer = CrankTransfer(CONNECTION, nanos(START_MS))

        assertEquals(CrankTransfer.Update.Progress, receive(transfer, packets.first(), START_MS + 3_500))
        assertFalse(transfer.timeOut(nanos(START_MS + 3_751))) // The old 250 ms quiet window.
        assertTrue(transfer.remainingMillis(nanos(START_MS + 3_751)) > 0)
        for (index in 1 until packets.lastIndex) {
            assertEquals(CrankTransfer.Update.Progress, receive(transfer, packets[index], START_MS + 3_500 + index * 200))
        }
        val result = receive(transfer, packets.last(), START_MS + 3_500 + packets.lastIndex * 200)
        assertTrue(result is CrankTransfer.Update.Complete)
        val completed = result as CrankTransfer.Update.Complete
        assertTrue(completed.endMarkerConfirmed)
        val parsed = completed.result
        assertEquals(points.map { it / 100f }, parsed.curve)
        assertEquals(8.96f, parsed.crankVoltage, 0.001f)
        assertEquals(Bm2Protocol.toHex(raw), parsed.rawHex)
        assertEquals(CrankTransfer.Update.Ignored, receive(transfer, packets.last(), START_MS + 11_000))
        assertFalse(transfer.timeOut(nanos(START_MS + 20_000)))
    }

    @Test
    fun `trailer split across encrypted blocks does not complete on a quiet partial curve`() {
        // Six points put the first trailer byte at offset 15, with FEFE in the
        // next AES block. Neither the header nor a 600 ms pause completes E6.
        val points = listOf(0x4F6, 0x4B0, 0x380, 0x390, 0x4B0, 0x4F6)
        val packets = encryptedPackets(crankBytes(points))
        val transfer = CrankTransfer(CONNECTION, nanos(START_MS))
        assertEquals(CrankTransfer.Update.Progress, receive(transfer, packets[0], START_MS + 100))
        assertFalse(transfer.timeOut(nanos(START_MS + 700)))
        val result = receive(transfer, packets[1], START_MS + 700) as CrankTransfer.Update.Complete
        assertEquals(points.map { it / 100f }, result.result.curve)
    }

    @Test
    fun `packed curve beginning with F5 stays in the curve instead of becoming live data`() {
        val points = MutableList(20) { 0x4B0 }.apply {
            this[6] = 0x4FF
            this[7] = 0x500
            this[8] = 0x400
            this[9] = 0x400
        }
        val packets = encryptedPackets(crankBytes(points))
        val continuation = Bm2Protocol.decrypt(packets[1])
        assertEquals("f5004004004b04b04b04b04b04b04b04", Bm2Protocol.toHex(continuation))
        // This was accepted as 0.04 V / SOC 4 by handleNotification's old gate.
        val falseLive = Bm2Protocol.parseLive(continuation)
        assertNotNull(falseLive)
        assertTrue(requireNotNull(falseLive).soc in 0..100 && falseLive.voltage.isFinite())

        val transfer = CrankTransfer(CONNECTION, nanos(START_MS))
        assertEquals(CrankTransfer.Update.Progress, receive(transfer, packets[0], START_MS + 100))
        assertEquals(CrankTransfer.Update.Progress, receive(transfer, packets[1], START_MS + 200))
        val result = receive(transfer, packets[2], START_MS + 300) as CrankTransfer.Update.Complete
        assertEquals(points.map { it / 100f }, result.result.curve)
    }

    @Test
    fun `interleaved F5 with either activity flag and unspecified padding does not enter the curve`() {
        val points = List(20) { 0x4F6 }
        val packets = encryptedPackets(crankBytes(points))
        val transfer = CrankTransfer(CONNECTION, nanos(START_MS))
        assertEquals(CrankTransfer.Update.Progress, receive(transfer, packets[0], START_MS + 100))
        val deadlineBeforeLive = transfer.remainingMillis(nanos(START_MS + 200))
        for (flag in 0..1) {
            val live = livePacket(flag)
            val update = receive(transfer, live, START_MS + 200)
            assertTrue(update is CrankTransfer.Update.Live)
            assertEquals(flag, (update as CrankTransfer.Update.Live).sample.activityFlag)
        }
        assertEquals(16, transfer.receivedBytes)
        assertEquals(deadlineBeforeLive, transfer.remainingMillis(nanos(START_MS + 200)))
        assertEquals(CrankTransfer.Update.Progress, receive(transfer, packets[1], START_MS + 300))
        val result = receive(transfer, packets[2], START_MS + 400) as CrankTransfer.Update.Complete
        assertEquals(points.map { it / 100f }, result.result.curve)
    }

    @Test
    fun `coalesced notification decrypts each AES block and waits for an actual E6 header`() {
        val points = List(20) { 0x4B0 }
        val packets = encryptedPackets(crankBytes(points))
        val transfer = CrankTransfer(CONNECTION, nanos(START_MS))
        val unrelated = Bm2Protocol.encrypt(hex("E7 00 00 1A"))
        assertEquals(CrankTransfer.Update.Ignored, receive(transfer, unrelated, START_MS + 100))
        assertEquals(0, transfer.receivedBytes)
        assertEquals(CrankTransfer.Update.Progress, receive(transfer, packets[0] + packets[1], START_MS + 200))
        val result = receive(transfer, packets[2], START_MS + 300) as CrankTransfer.Update.Complete
        assertEquals(points.map { it / 100f }, result.result.curve)
    }

    @Test
    fun `v9 length without trailer remains supported but requires quiet interval`() {
        val points = List(356) { if (it in 70..115) 0x380 else 0x4F6 }
        val raw = crankBytesWithoutTrailer(points)
        val packets = encryptedPackets(raw)
        assertEquals(34, packets.size)
        val transfer = CrankTransfer(CONNECTION, nanos(START_MS))
        packets.forEachIndexed { index, p ->
            assertEquals(CrankTransfer.Update.Progress, receive(transfer, p, START_MS + 100 + index * 30L))
        }
        val lastAt = START_MS + 100 + packets.lastIndex * 30L
        assertEquals(null, transfer.settled(nanos(lastAt + CrankTransfer.SETTLE_WINDOW_MS - 1)))
        val finalResult = transfer.settled(nanos(lastAt + CrankTransfer.SETTLE_WINDOW_MS))
        assertTrue(finalResult is CrankTransfer.Update.Complete)
        val completed = finalResult as CrankTransfer.Update.Complete
        assertFalse(completed.endMarkerConfirmed)
        val parsed = completed.result
        assertEquals(points.map { it / 100f }, parsed.curve)
    }

    @Test
    fun `short curve with clean AES padding can complete without a trailer`() {
        val transfer = CrankTransfer(CONNECTION, nanos(START_MS))
        val packets = encryptedPackets(crankBytesWithoutTrailer(List(120) { 0x4F6 }))
        packets.forEachIndexed { i, p ->
            assertEquals(CrankTransfer.Update.Progress, receive(transfer, p, START_MS + 100 + i * 30L))
        }
        val lastAt = START_MS + 100 + packets.lastIndex * 30L
        assertEquals(null, transfer.settled(nanos(lastAt + 500)))
        val result = transfer.settled(nanos(lastAt + CrankTransfer.SETTLE_WINDOW_MS))
        assertTrue(result is CrankTransfer.Update.Complete)
        assertEquals(120, (result as CrankTransfer.Update.Complete).result.curve.size)
    }

    @Test
    fun `header-only and non-zero trailing garbage do not complete from quiet`() {
        val transfer = CrankTransfer(CONNECTION, nanos(START_MS))
        assertEquals(CrankTransfer.Update.Progress, receive(transfer,
            Bm2Protocol.encrypt(hex("F4FF0001380200000000000000000000")), START_MS + 100))
        assertEquals(null, transfer.settled(nanos(START_MS + 5_000)))
        assertTrue(transfer.timeOut(nanos(START_MS + 15_000)))
    }

    @Test
    fun `legacy variable length curve with nonzero trailing bytes is accepted`() {
        // The older flexible reader ignored non-curve suffix values instead of
        // insisting the entire tail contained only AES zero padding.
        val points = List(80) { if (it in 20..40) 0x380 else 0x4F6 }
        val raw = crankBytesWithoutTrailer(points) + hex("FFFE")
        val packets = encryptedPackets(raw)
        val transfer = CrankTransfer(CONNECTION, nanos(START_MS))
        packets.forEachIndexed { index, packet ->
            assertEquals(CrankTransfer.Update.Progress,
                receive(transfer, packet, START_MS + 100 + index * 30L))
        }
        val lastAt = START_MS + 100 + packets.lastIndex * 30L
        assertEquals(null, transfer.settled(nanos(lastAt + 500L)))
        val result = transfer.settled(nanos(lastAt + CrankTransfer.SETTLE_WINDOW_MS))
        assertTrue(result is CrankTransfer.Update.Complete)
        assertEquals(points.map { it / 100f }, (result as CrankTransfer.Update.Complete).result.curve)
    }

    @Test
    fun `short single packet legacy curve can complete without a marker trailer`() {
        val points = listOf(0x4F6, 0x4B0, 0x380, 0x390, 0x4B0, 0x4F6)
        val transfer = CrankTransfer(CONNECTION, nanos(START_MS))
        assertEquals(CrankTransfer.Update.Progress, receive(transfer,
            encryptedPackets(crankBytesWithoutTrailer(points)).single(), START_MS + 100))
        val result = transfer.settled(nanos(START_MS + 100 + CrankTransfer.SETTLE_WINDOW_MS))
        assertTrue(result is CrankTransfer.Update.Complete)
        assertEquals(points.map { it / 100f }, (result as CrankTransfer.Update.Complete).result.curve)
    }

    @Test
    fun `E6 header after unrelated prefix can still start a transfer`() {
        val points = List(12) { if (it % 2 == 0) 0x4F6 else 0x380 }
        val raw = hex("AA BB") + crankBytesWithoutTrailer(points)
        val transfer = CrankTransfer(CONNECTION, nanos(START_MS))
        val packets = encryptedPackets(raw)
        packets.forEachIndexed { index, packet ->
            assertEquals(CrankTransfer.Update.Progress,
                receive(transfer, packet, START_MS + 100 + index * 20L))
        }
        val lastAt = START_MS + 100 + packets.lastIndex * 20L
        val result = transfer.settled(nanos(lastAt + CrankTransfer.SETTLE_WINDOW_MS))
        assertTrue(result is CrankTransfer.Update.Complete)
        assertEquals(points.map { it / 100f }, (result as CrankTransfer.Update.Complete).result.curve)
    }

    @Test
    fun `F5 with unknown activity and status does not pollute E6 or extend its deadline`() {
        val points = List(20) { 0x4F6 }
        val chunks = encryptedPackets(crankBytes(points))
        val transfer = CrankTransfer(CONNECTION, nanos(START_MS))
        assertEquals(CrankTransfer.Update.Progress, receive(transfer, chunks[0], START_MS + 100))
        val before = transfer.receivedBytes
        val live = Bm2Protocol.encrypt(hex("F5 4F 40 64 00 10 00 20 09 A5 11 22 33 44 55 66"))
        val update = receive(transfer, live, START_MS + 350)
        assertTrue(update is CrankTransfer.Update.Live)
        assertEquals(12.68f, (update as CrankTransfer.Update.Live).sample.voltage, 0.001f)
        assertEquals(before, transfer.receivedBytes)
        assertEquals(CrankTransfer.Update.Progress, receive(transfer, chunks[1], START_MS + 600))
        val result = receive(transfer, chunks[2], START_MS + 800)
        assertTrue(result is CrankTransfer.Update.Complete)
        assertEquals(points.map { it / 100f }, (result as CrankTransfer.Update.Complete).result.curve)
    }

    @Test
    fun `coalesced live and crank blocks preserve the E6 payload`() {
        val points = List(20) { 0x4F6 }
        val chunks = encryptedPackets(crankBytes(points))
        val live = Bm2Protocol.encrypt(hex("F5 4F 40 64 00 10 00 20 0A A5 11 22 33 44 55 66"))
        val transfer = CrankTransfer(CONNECTION, nanos(START_MS))
        assertEquals(CrankTransfer.Update.Progress, receive(transfer, live + chunks[0], START_MS + 100))
        assertEquals(16, transfer.receivedBytes)
        assertEquals(CrankTransfer.Update.Progress, receive(transfer, chunks[1], START_MS + 200))
        val result = receive(transfer, chunks[2], START_MS + 300)
        assertTrue(result is CrankTransfer.Update.Complete)
        assertEquals(points.map { it / 100f }, (result as CrankTransfer.Update.Complete).result.curve)
    }

    @Test
    fun `missing E6 header fails promptly even with continuous live traffic`() {
        val transfer = CrankTransfer(CONNECTION, nanos(START_MS))
        val live = Bm2Protocol.encrypt(hex("F5 4F 40 64 00 10 00 20 09 A5 11 22 33 44 55 66"))
        for (elapsed in 1_000L..5_000L step 1_000L) {
            assertTrue(receive(transfer, live, START_MS + elapsed) is CrankTransfer.Update.Live)
        }
        assertEquals(0, transfer.receivedBytes)
        assertFalse(transfer.timeOut(nanos(START_MS + 5_999)))
        assertTrue(transfer.timeOut(nanos(START_MS + CrankTransfer.FIRST_RESPONSE_TIMEOUT_MS)))
    }

    @Test
    fun `fresh live packet at empty E6 deadline is a normal empty result`() {
        val transfer = CrankTransfer(CONNECTION, nanos(START_MS))
        assertEquals(CrankTransfer.Update.Empty, receive(transfer, livePacket(1),
            START_MS + CrankTransfer.FIRST_RESPONSE_TIMEOUT_MS))
        assertEquals(null, transfer.deadlineUpdate(nanos(START_MS + 20_000)))
    }

    @Test
    fun `a brief pause cannot settle a markerless partial curve`() {
        val points = List(356) { 0x4F6 }
        val chunks = encryptedPackets(crankBytes(points))
        val transfer = CrankTransfer(CONNECTION, nanos(START_MS))
        assertEquals(CrankTransfer.Update.Progress, receive(transfer, chunks[0], START_MS + 100))
        assertEquals(null, transfer.deadlineUpdate(nanos(START_MS + 1_301)))
        assertEquals(CrankTransfer.Update.Progress, receive(transfer, chunks[1], START_MS + 1_500))
    }

    @Test
    fun `no response expires once at the bounded request deadline`() {
        val transfer = CrankTransfer(CONNECTION, nanos(START_MS))
        assertEquals(1L, transfer.remainingMillis(nanos(START_MS + CrankTransfer.FIRST_RESPONSE_TIMEOUT_MS - 1)))
        assertFalse(transfer.timeOut(nanos(START_MS + CrankTransfer.FIRST_RESPONSE_TIMEOUT_MS - 1)))
        assertTrue(transfer.timeOut(nanos(START_MS + CrankTransfer.FIRST_RESPONSE_TIMEOUT_MS)))
        assertFalse(transfer.timeOut(nanos(START_MS + 16_000)))
        val packet = encryptedPackets(crankBytes(listOf(0x4F6, 0x380))).single()
        assertEquals(CrankTransfer.Update.Ignored, receive(transfer, packet, START_MS + 16_000))
    }

    @Test
    fun `transfer progress extends inactivity deadline but live packets do not`() {
        val packets = encryptedPackets(crankBytes(List(100) { 0x4F6 }))
        val transfer = CrankTransfer(CONNECTION, nanos(START_MS))
        assertEquals(CrankTransfer.Update.Progress, receive(transfer, packets[0], START_MS + 1_000))
        assertEquals(CrankTransfer.Update.Progress, receive(transfer, packets[1], START_MS + 4_000))
        assertTrue(receive(transfer, livePacket(1), START_MS + 8_000) is CrankTransfer.Update.Live)
        assertFalse(transfer.timeOut(nanos(START_MS + 8_999)))
        assertTrue(transfer.timeOut(nanos(START_MS + 9_000)))
        assertEquals(CrankTransfer.Update.Ignored, receive(transfer, packets[2], START_MS + 9_001))

        val continuous = CrankTransfer(CONNECTION, nanos(START_MS))
        for (index in 0..3) {
            assertEquals(CrankTransfer.Update.Progress, receive(continuous, packets[index], START_MS + 1_000 + index * 4_000))
        }
        assertTrue(continuous.timeOut(nanos(START_MS + 15_000)))
    }

    @Test
    fun `old callback old connection and old timer cannot complete or abort a replacement read`() {
        val packet = encryptedPackets(crankBytes(listOf(0x4F6, 0x380))).single()
        val old = CrankTransfer(CONNECTION, nanos(START_MS))
        assertEquals(CrankTransfer.Update.Ignored, receive(old, packet, START_MS - 1))
        assertEquals(CrankTransfer.Update.Ignored, receive(old, packet, START_MS + 1, CONNECTION + 1))
        old.cancel()
        val replacement = CrankTransfer(CONNECTION + 1, nanos(START_MS + 2_000))
        assertEquals(CrankTransfer.Update.Ignored, receive(old, packet, START_MS + 2_100))
        assertFalse(old.timeOut(nanos(START_MS + 15_000)))
        assertEquals(5_000L, replacement.remainingMillis(nanos(START_MS + 3_000)))
        assertEquals(CrankTransfer.Update.Ignored, receive(replacement, packet, START_MS + 1_900, CONNECTION + 1))
        assertEquals(CrankTransfer.Update.Ignored, receive(replacement, packet, START_MS + 2_100, CONNECTION))
        assertTrue(receive(replacement, packet, START_MS + 2_200, CONNECTION + 1) is CrankTransfer.Update.Complete)
    }

    @Test
    fun `terminated zero or header-only answer is not published as a measured start`() {
        // The device's no-stored-start encoding is unconfirmed. Such a frame
        // must not fabricate a 0 V start or turn a timeout into successful data.
        for (raw in listOf(hex("F4 FF 00 00 00 00 FF FE FE"), hex("F4 FF 00 01 38 02 FF FE FE"))) {
            val transfer = CrankTransfer(CONNECTION, nanos(START_MS))
            assertTrue(receive(transfer, Bm2Protocol.encrypt(raw), START_MS + 100) is CrankTransfer.Update.Failed)
        }
    }

    private fun receive(transfer: CrankTransfer, packet: ByteArray, observedMillis: Long, generation: Long = CONNECTION) =
        transfer.receive(Bm2Protocol.decrypt(packet), nanos(observedMillis), generation)

    private fun crankBytes(points: List<Int>): ByteArray {
        require(points.size % 2 == 0)
        return hex("F4FF00013802" + points.joinToString("") { it.toString(16).padStart(3, '0') } + "FFFEFE")
    }

    private fun crankBytesWithoutTrailer(points: List<Int>): ByteArray {
        require(points.size % 2 == 0)
        return hex("F4FF00013802" + points.joinToString("") { it.toString(16).padStart(3, '0') })
    }

    private fun encryptedPackets(raw: ByteArray): List<ByteArray> = raw.toList().chunked(16).map {
        Bm2Protocol.encrypt(it.toByteArray())
    }

    private fun livePacket(activity: Int): ByteArray = Bm2Protocol.encrypt(
        hex("F5 4F 41 4C 00 10 00 20 ${activity.toString(16).padStart(2, '0')} A5 11 22 33 44 55 66"),
    )

    private fun hex(value: String): ByteArray = value.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun nanos(millis: Long): Long = millis * 1_000_000L

    companion object {
        private const val CONNECTION = 4L
        private const val START_MS = 10_000L
    }
}
