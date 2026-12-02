package de.batterymonitor.app.ble

import de.batterymonitor.app.protocol.Bm2Protocol
import de.batterymonitor.app.protocol.CrankTestInfo
import de.batterymonitor.app.protocol.LiveData
import java.io.ByteArrayOutputStream

/** One E6 request: explicit trailer when present, otherwise plausibility plus settled transfer. */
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

        // An explicit trailer completes immediately. For firmware variants
        // that omit it, completion is inferred only after a bounded quiet
        // window and plausibility validation. 356 observed samples are NOT
        // a required length; a smaller genuine curve must remain supported.
        Bm2Protocol.parseCrankTest(buffer.toByteArray())?.let { return complete(it) }
        return Update.Progress
    }

    private fun complete(parsed: CrankTestInfo): Update {
        active = false
        return if (parsed.crankVoltage in 4f..18f &&
            parsed.curve.isNotEmpty() &&
            parsed.curve.all { it.isFinite() && it in 4f..18f }) {
            Update.Complete(parsed)
        } else Update.Failed("Keine plausible Startkurve in der E6-Antwort")
    }

    /**
     * Called by the GATT timer. An E6 response may not carry FFFEFE, and
     * historical BM2 builds successfully read variable-length curves.
     * A quiet period is an inference, not proof; do not manufacture a curve
     * from a header alone or a single encrypted block.
     */
    fun settled(nowElapsedNanos: Long): Update? {
        if (!active || buffer.size() < MIN_FLEXIBLE_BYTES) return null
        val last = lastProgressElapsedNanos ?: return null
        if (nowElapsedNanos - last < SETTLE_WINDOW_MS * NANOS_PER_MILLI) return null
        val raw = buffer.toByteArray()
        if (raw.size % 16 != 0 || raw[0] != 0xf4.toByte() || raw[1] != 0xff.toByte()) return null
        val h = Bm2Protocol.toHex(raw)
        if (h.length < 24) return null
        val crankRaw = h.substring(8, 11).toIntOrNull(16) ?: return null
        val status = h.substring(11, 12).toIntOrNull(16) ?: return null
        if (crankRaw !in 400..1800 || status !in 0..3) return null
        val curve = ArrayList<Float>()
        var pos = 12
        while (pos + 3 <= h.length) {
            val value = h.substring(pos, pos + 3).toIntOrNull(16) ?: break
            if (value !in 400..1800) break // AES zero padding or invalid tail
            curve += value / 100f
            pos += 3
        }
        if (curve.size < MIN_FLEXIBLE_POINTS || curve.size > MAX_POINTS) return null
        // Ensure any remainder is only zero padding. Arbitrary truncated
        // tails must not be silently turned into a successful read.
        val tail = h.substring(pos)
        if (tail.any { it != '0' }) return null
        return complete(CrankTestInfo(
            block = h.substring(4, 8).toInt(16),
            crankVoltage = crankRaw / 100f,
            status = status,
            curve = curve,
            curveMinimum = curve.minOrNull(),
            rawHex = Bm2Protocol.toHex(raw),
        ))
    }

    fun remainingMillis(nowElapsedNanos: Long): Long {
        if (!active) return 0L
        val absoluteDeadline = requestedAtElapsedNanos + TOTAL_TIMEOUT_MS * NANOS_PER_MILLI
        val progressDeadline = lastProgressElapsedNanos?.let { it + INACTIVITY_TIMEOUT_MS * NANOS_PER_MILLI }
        val quietDeadline = lastProgressElapsedNanos?.let { it + SETTLE_WINDOW_MS * NANOS_PER_MILLI }
            ?.takeIf { buffer.size() >= MIN_FLEXIBLE_BYTES }
        // After the quiet-window callback has already run, schedule the next
        // meaningful deadline rather than a 1 ms retry loop for invalid data.
        val nextQuietDeadline = quietDeadline?.takeIf { it > nowElapsedNanos }
        val deadline = minOf(absoluteDeadline, progressDeadline ?: absoluteDeadline,
            nextQuietDeadline ?: absoluteDeadline)
        val nanos = (deadline - nowElapsedNanos).coerceAtLeast(0L)
        return (nanos + NANOS_PER_MILLI - 1) / NANOS_PER_MILLI
    }

    fun cancel() {
        active = false
        buffer.reset()
    }

    /** Returns true only for the one active request whose deadline has expired. */
    fun timeOut(nowElapsedNanos: Long): Boolean {
        if (!active) return false
        val absoluteExpired = nowElapsedNanos - requestedAtElapsedNanos >= TOTAL_TIMEOUT_MS * NANOS_PER_MILLI
        val inactivityExpired = lastProgressElapsedNanos?.let {
            nowElapsedNanos - it >= INACTIVITY_TIMEOUT_MS * NANOS_PER_MILLI
        } == true
        if (!absoluteExpired && !inactivityExpired) return false
        cancel()
        return true
    }

    companion object {
        // The RE reader already allows 15 s for a complete stored E6 transfer.
        // Bound both the whole request and a transfer that stops making progress.
        internal const val TOTAL_TIMEOUT_MS = 15_000L
        internal const val INACTIVITY_TIMEOUT_MS = 5_000L
        private const val MAX_TRANSFER_BYTES = 128 * 1024
        internal const val SETTLE_WINDOW_MS = 2_000L
        private const val MIN_FLEXIBLE_BYTES = 32
        private const val MIN_FLEXIBLE_POINTS = 5
        private const val MAX_POINTS = 356
        private const val NANOS_PER_MILLI = 1_000_000L
    }
}
