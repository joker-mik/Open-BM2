package de.batterymonitor.app.protocol

import org.junit.Assert.*
import org.junit.Test

class ReAdvertisingTest {
    private val mac = "50:54:7B:75:E6:47"
    private fun h(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private val record = h("0201060302f0ff11ff348f31e95b8a0db43bd695b8d7ed2287")

    @Test fun decodesRealV9GoldenPacket() {
        val a = requireNotNull(ReAdvertising.parse(record, mac))
        assertEquals(14.46f, a.voltage, 0.001f)
        assertEquals(100, a.soc)
        assertEquals(4, a.status)
        assertEquals(1, a.batteryType)
        assertEquals(8.96f, a.savedCrankVoltage, 0.001f)
        assertEquals(2, a.crankStatus)
        assertEquals(9, a.firmware)
        assertEquals(0, a.unknown15)
        assertEquals("47e6757b545005a66404010380020900", a.plainHex)
    }

    @Test fun acceptsPlausibleBm2WhenAndroidAddressDiffers() {
        val a = requireNotNull(ReAdvertising.parse(record, "50:54:7B:75:E6:48"))
        assertEquals(14.46f, a.voltage, 0.001f)
        assertEquals(9, a.firmware)
    }

    @Test fun rejectsTruncatedStructures() {
        for (i in 0 until record.size) assertNull(ReAdvertising.parse(record.copyOf(i), mac))
    }

    @Test fun skipsOtherManufacturerBlock() {
        val beacon = byteArrayOf(26, 0xff.toByte()) + ByteArray(25)
        assertNotNull(ReAdvertising.parse(beacon + record, mac))
    }

    @Test fun ignoresFakeHeaderInsideName() {
        assertNull(ReAdvertising.parse(byteArrayOf(19, 9) + record.copyOfRange(7, record.size), mac))
    }

    @Test fun supportsZeroTerminatorAndLowercaseAddress() {
        assertNotNull(ReAdvertising.parse(record + ByteArray(5), mac.lowercase()))
    }

    @Test fun preservesUnrecognizedLastByte() {
        val plain = h("47e6757b545004e24b0101050001097e")
        val a = requireNotNull(ReAdvertising.parse(h("11ff") + Bm2Protocol.encrypt(plain), mac))
        assertEquals(126, a.unknown15)
        assertEquals(1, a.crankStatus)
    }

    @Test fun missingAndInvalidAddressAreRejected() {
        assertNull(ReAdvertising.parse(record, ""))
        assertNull(ReAdvertising.parse(record, "xx:xx:xx:xx:xx:xx"))
    }

    @Test fun startUpdateSurvivesUnrecognizedLiveFieldOnlyForExactMonitor() {
        // Synthetic packets based on the V9 layout. Main voltage stays 12.84 V.
        fun packet(hex: String) = h("11ff") + Bm2Protocol.encrypt(h(hex))
        val first = packet("47e6757b54500504640101053a010900")
        val next = packet("47e6757b545005046401ff03d1010900")
        val normal = requireNotNull(ReAdvertising.parse(first, mac))
        assertEquals(13.38f, normal.savedCrankVoltage, 0.001f)
        assertEquals(12.84f, normal.voltage, 0.001f)
        var register: StartRegister? = null
        assertNull(ReAdvertising.parse(next, mac) { register = it })
        assertEquals(StartRegister(9.77f, 1), register)
        assertNull(ReAdvertising.parse(next, "50:54:7B:75:E6:48") { fail("Different monitor") })
        assertNull(ReAdvertising.parse(next.copyOf(next.size - 1), mac) { fail("Truncated") })
        assertNull(ReAdvertising.parse(packet("47e6757b545005046401ffffff010900"), mac) { fail("Bad voltage") })
        assertNull(ReAdvertising.parse(packet("47e6757b545005046401ff03d1ff0900"), mac) { fail("Bad rating") })
        val fresh = requireNotNull(ReAdvertising.parse(packet("47e6757b5450050464010103d1010900"), mac) {
            fail("Full frame should take the normal path")
        })
        assertEquals(normal.voltage, fresh.voltage, 0.001f)
        assertEquals(9.77f, fresh.savedCrankVoltage, 0.001f)
    }
}
