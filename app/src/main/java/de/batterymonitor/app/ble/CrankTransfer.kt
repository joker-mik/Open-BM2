package de.batterymonitor.app.ble

import de.batterymonitor.app.protocol.Bm2Protocol
import de.batterymonitor.app.protocol.CrankTestInfo
import de.batterymonitor.app.protocol.LiveData
import java.io.ByteArrayOutputStream

/** One E6 request, from the accepted write until a complete F4FF ... FFFEFE reply. */
internal class CrankTransfer(
    val connectionGeneration: Long,
    private val requestedAtElapsedNanos: Long,
) {
    private val buffer = ByteArrayOutputStream()
    private var lastProgressElapsedNanos: Long? = null
    private var active = true

    val receivedBytes: Int get() = buffer.size()

    sealed interface Update {
        data object Ignored : Update
        data class Live(val sample: LiveData) : Update
        data object Progress : Update
        data class Complete(val result: CrankTestInfo) : Update
        data class Failed(val message: String) : Update
    }

    /**
     * The timestamp is captured in the Android callback, before posting to the
     * main looper. Queued packets from before this request cannot complete it.
     * [plain] contains the independently decrypted 16-byte BM2/AES blocks.
     */
    fun receive(plain: ByteArray, observedElapsedNanos: Long, generation: Long): Update {
        if (!active || generation != connectionGeneration || observedElapsedNanos < requestedAtElapsedNanos) {
            return Update.Ignored
        }
        if (timeOut(observedElapsedNanos)) {
            return Update.Failed("Starttest-Antwort unvollständig oder Zeitlimit erreicht")
        }
        if (plain.isEmpty()) return Update.Ignored

        // F5 may be interleaved with E6. A packed curve fragment may also begin
        // with F5, so a prefix alone is insufficient. Padding bytes 9..15 have
        // no confirmed meaning and must not be required to be zero.
        if (plain.size == 16) {
            Bm2Protocol.parseLive(plain)?.takeIf {
                it.soc in 0..100 && it.status in 1..4 && it.activityFlag in 0..1
            }?.let { return Update.Live(it) }
        }

        // Do not prepend an unrelated pending reply to the E6 transfer.
        if (buffer.size() == 0 && (plain.size < 2 || plain[0] != 0xf4.toByte() || plain[1] != 0xff.toByte())) {
            return Update.Ignored
        }
        if (buffer.size() + plain.size > MAX_TRANSFER_BYTES) {
            cancel()
            return Update.Failed("Starttest-Antwort ist zu groß")
        }
        buffer.write(plain)
        lastProgressElapsedNanos = maxOf(lastProgressElapsedNanos ?: requestedAtElapsedNanos, observedElapsedNanos)

        // parseCrankTest requires the explicit FFFEFE trailer. A quiet period
        // or a parseable header is never evidence of a complete curve.
        val raw = buffer.toByteArray()
        // The OEM documentation confirms 356 samples for captured V9 transfers,
        // but an FFFEFE marker is not established for every E6 firmware variant.
        // Exactly 356 packed samples plus AES zero padding also prove completion.
        // In particular, never accept a short fragment merely because it paused.
        val parsed = Bm2Protocol.parseCrankTest(raw) ?: parseCompleteV9WithoutTrailer(raw)
        if (parsed != null) {
            active = false
            if (parsed.crankVoltage <= 0f || parsed.curve.isEmpty()) {
                return Update.Failed("Keine gültige Startkurve in der E6-Antwort")
            }
            return Update.Complete(parsed)
        }
        return Update.Progress
    }

    private fun parseCompleteV9WithoutTrailer(raw: ByteArray): CrankTestInfo? {
        // Six bytes F4FF + block + saved voltage/status, then exactly
        // 356 packed 12-bit samples, encrypted in 16-byte AES blocks.
        val contentLength = CRANK_HEADER_BYTES + V9_POINTS * 3 / 2
        val paddedLength = ((contentLength + 15) / 16) * 16
        if (raw.size != paddedLength || raw[0] != 0xf4.toByte() || raw[1] != 0xff.toByte()) return null
        if (raw.copyOfRange(contentLength, paddedLength).any { it != 0.toByte() }) return null
        val reconstructed = raw.copyOfRange(0, contentLength) + byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0xfe.toByte())
        return Bm2Protocol.parseCrankTest(reconstructed)?.takeIf {
            it.curve.size == V9_POINTS && it.crankVoltage in 4f..18f &&
                it.curve.all { point -> point.isFinite() && point in 4f..18f }
        }?.copy(rawHex = Bm2Protocol.toHex(raw))
    }

    fun remainingMillis(nowElapsedNanos: Long): Long {
        if (!active) return 0L
        val absoluteDeadline = requestedAtElapsedNanos + TOTAL_TIMEOUT_MS * NANOS_PER_MILLI
        val progressDeadline = lastProgressElapsedNanos?.let { it + INACTIVITY_TIMEOUT_MS * NANOS_PER_MILLI }
        val deadline = minOf(absoluteDeadline, progressDeadline ?: absoluteDeadline)
        val nanos = (deadline - nowElapsedNanos).coerceAtLeast(0L)
        return (nanos + NANOS_PER_MILLI - 1) / NANOS_PER_MILLI
    }

    fun cancel() {
        active = false
        buffer.reset()
    }

    /** Returns true only for the one active request whose deadline has expired. */
    fun timeOut(nowElapsedNanos: Long): Boolean {
        if (!active || remainingMillis(nowElapsedNanos) > 0L) return false
        cancel()
        return true
    }

    companion object {
        // The RE reader already allows 15 s for a complete stored E6 transfer.
        // Bound both the whole request and a transfer that stops making progress.
        internal const val TOTAL_TIMEOUT_MS = 15_000L
        internal const val INACTIVITY_TIMEOUT_MS = 5_000L
        private const val MAX_TRANSFER_BYTES = 128 * 1024
        private const val CRANK_HEADER_BYTES = 6
        private const val V9_POINTS = 356
        private const val NANOS_PER_MILLI = 1_000_000L
    }
}
