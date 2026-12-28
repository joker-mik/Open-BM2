package de.batterymonitor.app.protocol

/** Decoded manufacturer payload; saved start-test data is not a live engine event. */
data class ReAdvertisement(
    val voltage: Float,
    val soc: Int,
    val status: Int,
    val batteryType: Int,
    val savedCrankVoltage: Float,
    val crankStatus: Int,
    val firmware: Int,
    val unknown15: Int,
    val plainHex: String,
)

internal data class StartRegister(val voltage: Float, val rating: Int)

object ReAdvertising {
    /**
     * Parse BM2 manufacturer data from raw ScanRecord.bytes.
     *
     * Earlier builds required the first six decrypted bytes to match Android's
     * ScanResult.device.address exactly. That check is useful as extra evidence,
     * but it is too strict as a discovery gate: Android may expose an address
     * that differs from the address embedded by the monitor. We now prefer an
     * exact address match, but also accept a payload that decrypts with the BM2
     * key and passes conservative BM2 field plausibility checks.
     *
     * The Android manufacturer-data map is not used because it strips two bytes
     * as a company ID while this BM2 format is simply AD type 0xFF followed by
     * one encrypted 16-byte block.
     */
    fun parse(record: ByteArray, sourceAddress: String): ReAdvertisement? =
        parse(record, sourceAddress, null)

    // A matched BM2 may have an unfamiliar live field. In that case only
    // release its start register, never a partial live sample or alarm input.
    internal fun parse(record: ByteArray, sourceAddress: String, onStartOnly: ((StartRegister) -> Unit)?): ReAdvertisement? {
        val source = normalizeAddress(sourceAddress) ?: return null
        var plausibleFallback: ReAdvertisement? = null
        var register: StartRegister? = null
        var pos = 0

        while (pos < record.size) {
            val length = record[pos].toInt() and 0xff
            if (length == 0) break
            if (length > record.size - pos - 1) break

            // length counts AD type + payload. BM2 needs at least 1 + 16 bytes.
            if (length >= 17 && record[pos + 1] == 0xff.toByte()) {
                val cipherStart = pos + 2
                val cipherEnd = cipherStart + 16
                if (cipherEnd <= record.size) {
                    val clear = runCatching {
                        Bm2Protocol.decrypt(record.copyOfRange(cipherStart, cipherEnd))
                    }.getOrNull()
                    if (clear != null && clear.size == 16) {
                        val decoded = decodePlausibleBm2(clear)
                        val embedded = Bm2Protocol.toHex(clear.copyOfRange(0, 6).reversedArray())
                        if (embedded == source) {
                            if (decoded != null) return decoded
                            if (length == 17 && onStartOnly != null) register = startRegister(clear)
                        } else if (plausibleFallback == null) plausibleFallback = decoded
                    }
                }
            }
            pos += length + 1
        }
        if (register != null && onStartOnly != null) {
            onStartOnly(register)
            return null
        }
        return plausibleFallback
    }

    private fun startRegister(clear: ByteArray): StartRegister? {
        if ((0..5).all { clear[it] == 0.toByte() } || (0..5).all { clear[it] == (-1).toByte() }) return null
        val raw = ((clear[11].toInt() and 255) shl 8) or (clear[12].toInt() and 255)
        val rating = clear[13].toInt() and 255
        return if (raw in 1..2000 && rating in 1..2) StartRegister(raw / 100f, rating) else null
    }

    private fun decodePlausibleBm2(clear: ByteArray): ReAdvertisement? {
        if (clear.size != 16) return null
        fun u(i: Int) = clear[i].toInt() and 0xff

        val voltageRaw = (u(6) shl 8) or u(7)
        val soc = u(8)
        val status = u(9)
        val batteryType = u(10)
        val crankRaw = (u(11) shl 8) or u(12)
        val crankStatus = u(13)
        val firmware = u(14)

        // Conservative discovery plausibility. These checks are not protocol
        // semantics; they only stop arbitrary encrypted manufacturer blocks from
        // being shown as BM2 candidates when the Android address does not match.
        if (voltageRaw !in 500..2000) return null
        if (soc !in 0..100) return null
        if (status !in 0..4) return null
        if (batteryType !in 0..3) return null
        if (crankRaw !in 0..2000) return null
        if (crankStatus !in 0..15) return null
        if (firmware !in 1..99) return null

        val embeddedMac = clear.copyOfRange(0, 6)
        if (embeddedMac.all { it == 0.toByte() } || embeddedMac.all { it == 0xff.toByte() }) return null

        return ReAdvertisement(
            voltage = voltageRaw / 100f,
            soc = soc,
            status = status,
            batteryType = batteryType,
            savedCrankVoltage = crankRaw / 100f,
            crankStatus = crankStatus,
            firmware = firmware,
            unknown15 = u(15),
            plainHex = Bm2Protocol.toHex(clear),
        )
    }

    private fun normalizeAddress(value: String): String? {
        val address = value.replace(":", "").lowercase()
        return address.takeIf { it.length == 12 && it.all { c -> c in "0123456789abcdef" } }
    }
}
