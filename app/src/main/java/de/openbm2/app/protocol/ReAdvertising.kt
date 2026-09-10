package de.openbm2.app.protocol

/** Decoded manufacturer payload; saved start-test data is not a live engine event. */
data class ReAdvertisement(val voltage: Float, val soc: Int, val status: Int,
    val batteryType: Int, val savedCrankVoltage: Float, val crankStatus: Int,
    val firmware: Int, val unknown15: Int, val plainHex: String)

object ReAdvertising {
    /** Parse AD structures in raw ScanRecord.bytes. The manufacturer map strips
     * two ciphertext bytes as a company ID, and is unsuitable for this BM2 format.
     * MAC matching is a plausibility check, not cryptographic authentication.
     */
    fun parse(record: ByteArray, sourceAddress: String): ReAdvertisement? {
        val address = sourceAddress.replace(":", "").lowercase()
        if (address.length != 12 || address.any { it !in "0123456789abcdef" }) return null
        var pos = 0
        while (pos < record.size) {
            val length = record[pos].toInt() and 255
            if (length == 0) break
            if (length > record.size - pos - 1) return null
            if (length == 17 && record[pos + 1] == 0xff.toByte()) {
                val clear = runCatching { Bm2Protocol.decrypt(record.copyOfRange(pos + 2, pos + 18)) }.getOrNull()
                if (clear != null && Bm2Protocol.toHex(clear.copyOfRange(0, 6).reversedArray()) == address) {
                    fun u(i: Int) = clear[i].toInt() and 255
                    if (u(8) > 100) return null
                    return ReAdvertisement(((u(6) shl 8) or u(7))/100f, u(8), u(9), u(10),
                        ((u(11) shl 8) or u(12))/100f, u(13), u(14), u(15), Bm2Protocol.toHex(clear))
                }
            }
            pos += length + 1
        }
        return null
    }
}
