package de.batterymonitor.app.protocol

import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.max
import kotlin.math.roundToInt

data class LiveData(
    val voltage: Float,
    val status: Int,
    val soc: Int,
    val timeB: Int,
    val timeC: Int,
    val activityFlag: Int = 0,
)

data class FirmwareInfo(
    val version: Long,
    val versionHex: String,
    val rawHex: String,
)

data class HistorySample(
    val slotIndex: Int,
    val voltage: Float,
    val unknownNibble: Int,
    val secondaryRaw: Int,
    val secondaryVoltage: Float,
    val eventType: Int,
    val rawValue: Long,
)

data class HistoryTransfer(
    val samples: List<HistorySample>,
    val headerHex: String,
    val rawPayloadBytes: Int,
    val zeroBlocks: Int,
    val trailingBytes: Int,
    val diagnostics: List<String> = emptyList(),
)

data class BatteryTypeInfo(
    val typeRaw: Int,
    val customTypeRaw: Int,
    val typeNormalized: Int,
    val customTypeNormalized: Int,
    val rawHex: String,
) {
    fun matchesSelection(type: Int, customMode: Int): Boolean =
        typeNormalized == type && (type != 3 || customTypeNormalized == customMode)
}

data class SocCurveInfo(
    val voltages: List<Float>,
    val rawPart1Hex: String,
    val rawPart2Hex: String,
    val parseNote: String,
)

data class CrankTestInfo(
    val block: Int,
    val crankVoltage: Float,
    val status: Int,
    val curve: List<Float>,
    val curveMinimum: Float?,
    val rawHex: String,
)

data class ChargeTestInfo(
    val status: Int,
    val idleVoltage: Float,
    val highVoltage: Float,
    val rawHex: String,
)

object Bm2Protocol {
    private val key = byteArrayOf(
        0x6c, 0x65, 0x61, 0x67, 0x65, 0x6e, 0x64, 0xff.toByte(),
        0xfe.toByte(), 0x31, 0x38, 0x38, 0x32, 0x34, 0x36, 0x36,
    )
    private val iv = ByteArray(16)

    val cmdVersion = hex("E5 02")
    val cmdCrankTest = hex("E6 01")
    val cmdChargeStage1 = hex("E1")
    val cmdChargeStage2 = hex("E2")
    val cmdHistoryCount = hex("E7 01")
    val cmdBatteryType = hex("E8 01")
    val cmdSocCurve = hex("E9 01")

    fun encrypt(plain: ByteArray): ByteArray {
        val paddedLength = ((plain.size + 15) / 16) * 16
        val padded = ByteArray(paddedLength)
        plain.copyInto(padded)
        return cipher(Cipher.ENCRYPT_MODE).doFinal(padded)
    }

    /**
     * V9 history captures show that every 16-byte BLE/AES block is encrypted with a
     * fresh all-zero IV. Single-block packets are unchanged by this distinction.
     */
    fun decrypt(encrypted: ByteArray): ByteArray {
        require(encrypted.isNotEmpty() && encrypted.size % 16 == 0) {
            "BM2 ciphertext must contain complete AES blocks"
        }
        val output = ByteArray(encrypted.size)
        var offset = 0
        while (offset < encrypted.size) {
            val clear = cipher(Cipher.DECRYPT_MODE).doFinal(encrypted, offset, 16)
            clear.copyInto(output, destinationOffset = offset)
            offset += 16
        }
        return output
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
                activityFlag = if (data.size > 8) data[8].toInt() and 0xff else 0,
            )
        }.getOrNull()
    }

    fun parseFirmwareVersion(data: ByteArray): FirmwareInfo? {
        if (data.size < 7) return null
        val marker = data.indexOfSequence(byteArrayOf(0xfe.toByte(), 0xfe.toByte(), 0xe5.toByte()))
        if (marker < 0 || marker + 7 > data.size) return null
        val offset = marker + 3
        val version = ((data[offset].toLong() and 0xffL) shl 24) or
            ((data[offset + 1].toLong() and 0xffL) shl 16) or
            ((data[offset + 2].toLong() and 0xffL) shl 8) or
            (data[offset + 3].toLong() and 0xffL)
        return FirmwareInfo(
            version = version,
            versionHex = data.copyOfRange(offset, offset + 4).toHex(),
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

    fun batteryTypeLabel(info: BatteryTypeInfo?): String = when (info?.typeNormalized) {
        1 -> "Gewöhnliche 12-V-Blei-Säure-Batterie"
        2 -> "AGM-Batterie"
        3 -> when (info.customTypeNormalized) {
            1 -> "Benutzerdefiniert · intelligenter Batteriealgorithmus"
            2 -> "Benutzerdefiniert · Spannung entspricht Leistung"
            else -> "Benutzerdefinierter Akku"
        }
        else -> "Batterietyp unbekannt"
    }

    fun batteryTypeWrite(type: Int, customType: Int = 1): ByteArray {
        require(type in 1..3)
        require(customType in 1..2)
        val custom = if (type == 3) customType else 1
        return byteArrayOf(0xE8.toByte(), 0x02, type.toByte(), custom.toByte())
    }

    fun socCurveWritePoint(socPercent: Int, voltage: Float): ByteArray {
        require(socPercent in 0..100 && socPercent % 10 == 0)
        require(voltage in 8.0f..16.0f)
        val index = socPercent / 10
        val raw = (voltage * 100f).roundToInt().coerceIn(0, 0xffff)
        return byteArrayOf(
            0xE9.toByte(), 0x02, index.toByte(),
            ((raw shr 8) and 0xff).toByte(),
            (raw and 0xff).toByte(),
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
                    val mode = if (candidateIndex == 0) "raw payload" else "payload without AES zero padding"
                    return SocCurveInfo(
                        voltages = values,
                        rawPart1Hex = raw1,
                        rawPart2Hex = raw2,
                        parseNote = "11 plausible 3-nibble values at nibble offset $start ($mode)",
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

    /**
     * Real V9 capture: 16-byte header total from FF FF FE, followed by four-byte
     * samples VVV K YYY E. History is newest-first. Event 2 = engine start,
     * event 3 = engine stop. For event 2, YYY matched the measured crank voltage.
     */
    fun hasHistoryTerminator(data: ByteArray): Boolean {
        val start = historyFrameStart(data) ?: return false
        return data.indexOfSequence(HISTORY_END, fromIndex = start + HISTORY_HEADER_TOTAL_BYTES) >= 0
    }

    /**
     * A retransmitted, byte-identical initial header is not a sample.
     * Do not skip different or mid-payload headers speculatively.
     */
    private fun historyFrameStart(data: ByteArray): Int? {
        var start = data.indexOfSequence(HISTORY_START)
        if (start < 0 || data.size - start < HISTORY_HEADER_TOTAL_BYTES) return null
        while (data.size - start >= 2 * HISTORY_HEADER_TOTAL_BYTES) {
            val next = start + HISTORY_HEADER_TOTAL_BYTES
            if (!(0 until HISTORY_HEADER_TOTAL_BYTES).all { data[start + it] == data[next + it] }) break
            start = next
        }
        return start
    }

    fun parseHistoryTransfer(data: ByteArray, expectedSlotCount: Int? = null): HistoryTransfer? {
        val start = historyFrameStart(data) ?: return null
        val sampleStart = start + HISTORY_HEADER_TOTAL_BYTES
        val end = data.indexOfSequence(HISTORY_END, fromIndex = sampleStart)
        if (end < sampleStart) return null

        val headerHex = data.copyOfRange(start, sampleStart).toHex()
        // Only search the actual sample payload, not the opaque header.
        // An unexplained embedded header still invalidates the response.
        val nestedStart = data.indexOfSequence(HISTORY_START, fromIndex = sampleStart)
        if (nestedStart in sampleStart until end) return null
        val payload = data.copyOfRange(sampleStart, end)
        val completeBytes = payload.size - (payload.size % HISTORY_SAMPLE_BYTES)
        val trailingBytes = payload.size - completeBytes
        val diagnostics = buildList {
            if (start != data.indexOfSequence(HISTORY_START)) add("Repeated initial history header ignored")
            if (trailingBytes != 0) add("Trailing payload bytes: $trailingBytes")
            // E7 is a snapshot preceding E3. Neither equality to that count
            // nor the observed footer formula is guaranteed for every BM2.
            // Restore the pre-0.5.6 compatibility behavior: parse complete
            // four-byte words between markers, report discrepancies locally.
            if (expectedSlotCount != null) {
                val slots = completeBytes / HISTORY_SAMPLE_BYTES
                if (slots != expectedSlotCount) add("Requested $expectedSlotCount slots; received $slots")
                if (end + 6 <= data.size) {
                    val footerLength = ((data[end + 3].toInt() and 0xff) shl 16) or
                        ((data[end + 4].toInt() and 0xff) shl 8) or (data[end + 5].toInt() and 0xff)
                    if (footerLength.toLong() != payload.size.toLong() + 9L) {
                        add("Footer length $footerLength; expected ${payload.size.toLong() + 9L}")
                    }
                } else {
                    add("History end marker received without full length field")
                }
            }
        }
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
            val unknownNibble = b1 and 0x0f
            val secondaryRaw = (b2 shl 4) or (b3 shr 4)
            val rawValue = ((b0.toLong() and 0xff) shl 24) or
                ((b1.toLong() and 0xff) shl 16) or
                ((b2.toLong() and 0xff) shl 8) or
                (b3.toLong() and 0xff)

            samples += HistorySample(
                slotIndex = offset / HISTORY_SAMPLE_BYTES,
                voltage = voltageRaw / 100f,
                unknownNibble = unknownNibble,
                secondaryRaw = secondaryRaw,
                secondaryVoltage = secondaryRaw / 100f,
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
            diagnostics = diagnostics,
        )
    }

    fun parseCrankTest(data: ByteArray): CrankTestInfo? {
        val start = data.indexOfSequence(CRANK_START)
        val end = data.indexOfSequence(HISTORY_END, fromIndex = if (start >= 0) start + 2 else 0)
        if (start < 0 || end <= start) return null
        val body = data.copyOfRange(start, end)
        val h = body.toHex()
        if (h.length < 12) return null
        return runCatching {
            val block = h.substring(4, 8).toInt(16)
            val crankRaw = h.substring(8, 11).toInt(16)
            val status = h.substring(11, 12).toInt(16)
            val curveText = h.substring(12)
            val curve = ArrayList<Float>(curveText.length / 3)
            var pos = 0
            while (pos + 3 <= curveText.length) {
                curve += curveText.substring(pos, pos + 3).toInt(16) / 100f
                pos += 3
            }
            CrankTestInfo(
                block = block,
                crankVoltage = crankRaw / 100f,
                status = status,
                curve = curve,
                curveMinimum = curve.minOrNull(),
                rawHex = data.copyOfRange(start, minOf(end + 3, data.size)).toHex(),
            )
        }.getOrNull()
    }

    fun estimatedCrankAgeSeconds(block: Int, live: LiveData?): Float? {
        live ?: return null
        val seconds = block * 120f - (live.timeC / 25f) + (live.timeB / 25f)
        return max(0f, seconds)
    }

    fun isChargeStage1Ack(data: ByteArray): Boolean =
        data.size >= 3 && data[0] == 0xFE.toByte() && data[1] == 0xFE.toByte() && data[2] == 0xFE.toByte()

    fun parseChargeTest(data: ByteArray): ChargeTestInfo? {
        if (data.size < 5 || data[0] != 0xFE.toByte() || isChargeStage1Ack(data)) return null
        val h = data.toHex()
        if (h.length < 10) return null
        return runCatching {
            ChargeTestInfo(
                status = h.substring(2, 4).toInt(16),
                idleVoltage = h.substring(4, 7).toInt(16) / 100f,
                highVoltage = h.substring(7, 10).toInt(16) / 100f,
                rawHex = data.toHex(),
            )
        }.getOrNull()
    }

    fun eventName(eventType: Int): String = when (eventType) {
        0, 1 -> "Messpunkt"
        2 -> "Motorstart"
        3 -> "Motor aus"
        else -> "Ereignis $eventType"
    }

    fun toHex(data: ByteArray): String = data.toHex()

    private fun cipher(mode: Int): Cipher = Cipher.getInstance("AES/CBC/NoPadding").apply {
        init(
            mode,
            SecretKeySpec(Bm2Protocol.key, "AES"),
            IvParameterSpec(Bm2Protocol.iv),
        )
    }

    private fun hex(value: String): ByteArray = value
        .replace(" ", "")
        .chunked(2)
        .filter { it.length == 2 }
        .map { it.toInt(16).toByte() }
        .toByteArray()

    private val HISTORY_START = byteArrayOf(0xff.toByte(), 0xff.toByte(), 0xfe.toByte())
    private val HISTORY_END = byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0xfe.toByte())
    private val CRANK_START = byteArrayOf(0xf4.toByte(), 0xff.toByte())
    private const val HISTORY_HEADER_TOTAL_BYTES = 16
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