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

object Bm2Protocol {
    private val key = byteArrayOf(
        0x6c, 0x65, 0x61, 0x67, 0x65, 0x6e, 0x64, 0xff.toByte(),
        0xfe.toByte(), 0x31, 0x38, 0x38, 0x32, 0x34, 0x36, 0x36,
    )
    private val iv = ByteArray(16)

    val cmdVersion = hex("E5 02")
    val cmdHistoryCount = hex("E7 01")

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

    fun parseHistoryCount(data: ByteArray): Int? {
        if (data.size < 4 || data[0] != 0xE7.toByte()) return null
        return ((data[1].toInt() and 0xff) shl 16) or
            ((data[2].toInt() and 0xff) shl 8) or
            (data[3].toInt() and 0xff)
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
     * Parses one fully assembled E3 history transfer.
     *
     * The reverse-engineering report says the original parser starts samples exactly
     * 16 bytes (32 hex characters) after the beginning of the FF FF FE start marker.
     * Therefore the three marker bytes are part of those first 16 bytes.
     *
     * The original app removes 00 00 00 00 sequences before parsing. We do not alter
     * the raw transfer. All-zero 4-byte blocks are counted and omitted only from the
     * interpreted sample list so that captures can be compared later.
     */
    fun parseHistoryTransfer(data: ByteArray): HistoryTransfer? {
        val start = data.indexOfSequence(HISTORY_START)
        val end = data.indexOfSequence(HISTORY_END, fromIndex = if (start >= 0) start + HISTORY_START.size else 0)
        if (start < 0 || end <= start) return null

        val sampleStart = start + HISTORY_SAMPLE_OFFSET_FROM_MARKER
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
    private const val HISTORY_SAMPLE_OFFSET_FROM_MARKER = 16
    private const val HISTORY_SAMPLE_BYTES = 4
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
