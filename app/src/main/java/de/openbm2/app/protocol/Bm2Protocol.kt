package de.openbm2.app.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder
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
    val voltage: Float,
    val unknown16: Int,
    val eventType: Int,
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

    fun parseHistoryTransfer(data: ByteArray): List<HistorySample> {
        val start = data.indexOfSequence(byteArrayOf(0xff.toByte(), 0xff.toByte(), 0xfe.toByte()))
        val end = data.indexOfSequence(byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0xfe.toByte()))
        if (start < 0 || end <= start) return emptyList()

        // Report finding: samples begin 16 bytes after the start marker.
        val sampleStart = start + 3 + 16
        if (sampleStart >= end) return emptyList()

        return data.copyOfRange(sampleStart, end)
            .asList()
            .chunked(4)
            .filter { it.size == 4 }
            .map { chunk ->
                val b = chunk.map { it.toInt() and 0xff }
                val voltageRaw = (b[0] shl 4) or (b[1] shr 4)
                val unknown16 = ((b[1] and 0x0f) shl 12) or (b[2] shl 4) or (b[3] shr 4)
                HistorySample(
                    voltage = voltageRaw / 100f,
                    unknown16 = unknown16,
                    eventType = b[3] and 0x0f,
                )
            }
    }

    fun toHex(data: ByteArray): String = data.toHex()

    private fun cipher(mode: Int): Cipher = Cipher.getInstance("AES/CBC/NoPadding").apply {
        init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
    }

    private fun hex(value: String): ByteArray = value
        .replace(" ", "")
        .chunked(2)
        .map { it.toInt(16).toByte() }
        .toByteArray()
}

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

private fun ByteArray.indexOfSequence(needle: ByteArray): Int {
    if (needle.isEmpty() || needle.size > size) return -1
    for (i in 0..size - needle.size) {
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
