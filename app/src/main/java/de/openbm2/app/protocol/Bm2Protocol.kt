package de.openbm2.app.protocol

import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

data class LiveData(
    val voltage: Float,
    val status: Int,
    val soc: Int,
    val timeB: Int,
    val timeC: Int,
)

data class FirmwareInfo(
    val version: Long,
    val versionHex: String,
    val rawHex: String,
)

data class HistorySample(
    val slotIndex: Int,
    val voltage: Float,
    val unknown16: Int,
    val eventType: Int,
    val rawValue: Long,
)

data class HistoryTransfer(
    val samples: List<HistorySample>,
    val headerHex: String,
    val rawPayloadBytes: Int,
    val zeroBlocks: Int,
    val trailingBytes: Int,
)

data class BatteryTypeInfo(
    val typeRaw: Int,
    val customTypeRaw: Int,
    val typeNormalized: Int,
    val customTypeNormalized: Int,
    val rawHex: String,
)

data class SocCurveInfo(
    val voltages: List<Float>,
    val rawPart1Hex: String,
    val rawPart2Hex: String,
    val parseNote: String,
)

object Bm2Protocol {
    private val key = byteArrayOf(
        0x6c, 0x65, 0x61, 0x67, 0x65, 0x6e, 0x64, 0xff.toByte(),
        0xfe.toByte(), 0x31, 0x38, 0x38, 0x32, 0x34, 0x36, 0x36,
    )
    private val iv = ByteArray(16)

    val cmdVersion = hex("E5 02")
    val cmdHistoryCount = hex("E7 01")
    val cmdBatteryType = hex("E8 01")
    val cmdSocCurve = hex("E9 01")

    fun encrypt(plain: ByteArray): ByteArray {
        val paddedLength = ((plain.size + 15) / 16) * 16
        val padded = ByteArray(paddedLength)
        plain.copyInto(padded)
        return cipher(Cipher.ENCRYPT_MODE).doFinal(padded)
    }

    fun decrypt(encrypted: ByteArray): ByteArray {
        require(encrypted.isNotEmpty() && encrypted.size % 16 == 0) {
            "BM2 ciphertext must contain complete AES blocks"
        }
        return cipher(Cipher.DECRYPT_MODE).doFinal(encrypted)
    }

    fun parseLive(data: ByteArray): LiveData? {
        if (data.size < 8 || data[0] != 0xF5.toByte()) return null
        val h = data.toHex()
        return runCatching {
            LiveData(
                voltage = h.substring(2, 5).toInt(16) / 100f,
                status = h.substring(5, 6).toInt(16),
                soc = h.substring(6, 8).toInt(16),
                timeB = h.substring(8, 12).toInt(16),
                timeC = h.substring(12, 16).toInt(16),
            )
        }.getOrNull()
    }

    /** Response according to the reverse-engineering report: FE FE E5 VV VV VV VV ... */
    fun parseFirmwareVersion(data: ByteArray): FirmwareInfo? {
        if (data.size < 7) return null
        val marker = data.indexOfSequence(byteArrayOf(0xfe.toByte(), 0xfe.toByte(), 0xe5.toByte()))
        if (marker < 0 || marker + 7 > data.size) return null
        val offset = marker + 3
        val version = ((data[offset].toLong() and 0xffL) shl 24) or
            ((data[offset + 1].toLong() and 0xffL) shl 16) or
            ((data[offset + 2].toLong() and 0xffL) shl 8) or
            (data[offset + 3].toLong() and 0xffL)
        val versionHex = data.copyOfRange(offset, offset + 4).toHex()
        return FirmwareInfo(
            version = version,
            versionHex = versionHex,
            rawHex = data.toHex(),
        )
    }

    fun parseHistoryCount(data: ByteArray): Int? {
        if (data.size < 4 || data[0] != 0xE7.toByte()) return null
        return ((data[1].toInt() and 0xff) shl 16) or
            ((data[2].toInt() and 0xff) shl 8) or
            (data[3].toInt() and 0xff)
    }

    fun parseBatteryType(data: ByteArray): BatteryTypeInfo? {
        if (data.size < 4 || data[0] != 0xE8.toByte() || data[1] != 0x01.toByte()) return null
        val type = data[2].toInt() and 0xff
        val custom = data[3].toInt() and 0xff
        return BatteryTypeInfo(
            typeRaw = type,
            customTypeRaw = custom,
            typeNormalized = if (type == 0) 1 else type,
            customTypeNormalized = if (custom == 0) 1 else custom,
            rawHex = data.toHex(),
        )
    }

    fun socCurvePartNumber(data: ByteArray): Int? {
        if (data.size < 4 || data[0] != 0xE9.toByte() || data[1] != 0x01.toByte() || data[2] != 0x00.toByte()) {
            return null
        }
        return when (data[3].toInt() and 0xff) {
            1 -> 1
            2 -> 2
            else -> null
        }
    }

    /**
     * Diagnostic parser for the two E9 01 curve packets.
     * The report confirms 11 values encoded as three hex nibbles each and accepted in
     * the 10.0..16.0 V range. It does not document the exact nibble offset within the
     * assembled response, so this parser intentionally searches for the first plausible
     * run of 11 values. Raw packet hex is always retained for later validation.
     */
    fun parseSocCurve(part1: ByteArray, part2: ByteArray): SocCurveInfo {
        val raw1 = part1.toHex()
        val raw2 = part2.toHex()
        val payload1 = if (part1.size > 4) part1.copyOfRange(4, part1.size).toHex() else ""
        val payload2 = if (part2.size > 4) part2.copyOfRange(4, part2.size).toHex() else ""

        val candidates = listOf(
            payload1 + payload2,
            payload1.trimTrailingZeroBytes() + payload2.trimTrailingZeroBytes(),
        ).distinct()

        for ((candidateIndex, text) in candidates.withIndex()) {
            val needed = SOC_CURVE_POINTS * 3
            if (text.length < needed) continue
            for (start in 0..text.length - needed) {
                val values = ArrayList<Float>(SOC_CURVE_POINTS)
                var plausible = true
                for (i in 0 until SOC_CURVE_POINTS) {
                    val pos = start + i * 3
                    val raw = text.substring(pos, pos + 3).toIntOrNull(16)
                    if (raw == null || raw !in SOC_CURVE_MIN_RAW..SOC_CURVE_MAX_RAW) {
                        plausible = false
                        break
                    }
                    values += raw / 100f
                }
                if (plausible) {
                    val mode = if (candidateIndex == 0) "raw payload" else "payload with trailing AES zero bytes ignored for heuristic"
                    return SocCurveInfo(
                        voltages = values,
                        rawPart1Hex = raw1,
                        rawPart2Hex = raw2,
                        parseNote = "Heuristic: 11 plausible 3-nibble values at nibble offset $start ($mode)",
                    )
                }
            }
        }

        return SocCurveInfo(
            voltages = emptyList(),
            rawPart1Hex = raw1,
            rawPart2Hex = raw2,
            parseNote = "No plausible 11-point curve found; raw E9 packets retained",
        )
    }

    fun historyRequest(count: Int): ByteArray {
        require(count in 0..0xFFFFFF)
        return byteArrayOf(
            0xE3.toByte(), 0, 0, 0,
            ((count shr 16) and 0xff).toByte(),
            ((count shr 8) and 0xff).toByte(),
            (count and 0xff).toByte(),
        )
    }

    fun parseHistoryTransfer(data: ByteArray): HistoryTransfer? {
        val start = data.indexOfSequence(HISTORY_START)
        val end = data.indexOfSequence(HISTORY_END, fromIndex = if (start >= 0) start + HISTORY_START.size else 0)
        if (start < 0 || end <= start) return null

        val sampleStart = start + HISTORY_START.size + HISTORY_HEADER_BYTES
        if (sampleStart > end) return null

        val headerEnd = minOf(sampleStart, data.size)
        val headerHex = data.copyOfRange(start, headerEnd).toHex()
        val payload = data.copyOfRange(sampleStart, end)
        val completeBytes = payload.size - (payload.size % HISTORY_SAMPLE_BYTES)
        val trailingBytes = payload.size - completeBytes

        val samples = ArrayList<HistorySample>(completeBytes / HISTORY_SAMPLE_BYTES)
        var zeroBlocks = 0

        for (offset in 0 until completeBytes step HISTORY_SAMPLE_BYTES) {
            val b0 = payload[offset].toInt() and 0xff
            val b1 = payload[offset + 1].toInt() and 0xff
            val b2 = payload[offset + 2].toInt() and 0xff
            val b3 = payload[offset + 3].toInt() and 0xff

            if ((b0 or b1 or b2 or b3) == 0) {
                zeroBlocks++
                continue
            }

            val voltageRaw = (b0 shl 4) or (b1 shr 4)
            val unknown16 = ((b1 and 0x0f) shl 12) or (b2 shl 4) or (b3 shr 4)
            val rawValue = ((b0.toLong() and 0xff) shl 24) or
                ((b1.toLong() and 0xff) shl 16) or
                ((b2.toLong() and 0xff) shl 8) or
                (b3.toLong() and 0xff)

            samples += HistorySample(
                slotIndex = offset / HISTORY_SAMPLE_BYTES,
                voltage = voltageRaw / 100f,
                unknown16 = unknown16,
                eventType = b3 and 0x0f,
                rawValue = rawValue,
            )
        }

        return HistoryTransfer(
            samples = samples,
            headerHex = headerHex,
            rawPayloadBytes = payload.size,
            zeroBlocks = zeroBlocks,
            trailingBytes = trailingBytes,
        )
    }

    fun toHex(data: ByteArray): String = data.toHex()

    private fun cipher(mode: Int): Cipher = Cipher.getInstance("AES/CBC/NoPadding").apply {
        init(mode, SecretKeySpec(Bm2Protocol.key, "AES"), IvParameterSpec(Bm2Protocol.iv))
    }

    private fun hex(value: String): ByteArray = value
        .replace(" ", "")
        .chunked(2)
        .map { it.toInt(16).toByte() }
        .toByteArray()

    private val HISTORY_START = byteArrayOf(0xff.toByte(), 0xff.toByte(), 0xfe.toByte())
    private val HISTORY_END = byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0xfe.toByte())
    private const val HISTORY_HEADER_BYTES = 16
    private const val HISTORY_SAMPLE_BYTES = 4
    private const val SOC_CURVE_POINTS = 11
    private const val SOC_CURVE_MIN_RAW = 1000
    private const val SOC_CURVE_MAX_RAW = 1600
}

private fun String.trimTrailingZeroBytes(): String {
    var end = length
    while (end >= 2 && substring(end - 2, end) == "00") end -= 2
    return substring(0, end)
}

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

private fun ByteArray.indexOfSequence(needle: ByteArray, fromIndex: Int = 0): Int {
    if (needle.isEmpty() || needle.size > size) return -1
    val first = fromIndex.coerceAtLeast(0)
    val last = size - needle.size
    if (first > last) return -1
    for (i in first..last) {
        var matches = true
        for (j in needle.indices) {
            if (this[i + j] != needle[j]) {
                matches = false
                break
            }
        }
        if (matches) return i
    }
    return -1
}
