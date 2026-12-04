package de.batterymonitor.app.ble

import de.batterymonitor.app.protocol.Bm2Protocol
import de.batterymonitor.app.protocol.CrankTestInfo
import de.batterymonitor.app.protocol.LiveData
import java.io.ByteArrayOutputStream

/** One E6 read, preserving the flexible parsing used before the start-curve regressions. */
internal class CrankTransfer(
    val connectionGeneration: Long,
    private val requestedAtElapsedNanos: Long,
) {
    private val buffer = ByteArrayOutputStream()
    private var lastProgressElapsedNanos: Long? = null
    private var active = true
    private var pendingHeaderF4 = false

    val receivedBytes: Int get() = buffer.size()

    sealed interface Update {
        data object Ignored : Update
        data class Live(val sample: LiveData) : Update
        data object Progress : Update
        data class Complete(val result: CrankTestInfo, val endMarkerConfirmed: Boolean = true) : Update
        data object Empty : Update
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
        deadlineUpdate(observedElapsedNanos)?.let { return it }
        if (plain.isEmpty()) return Update.Ignored

        // A notification may carry several independently encrypted 16-byte
        // blocks. Classify each block before appending anything to the E6
        // stream, so an interleaved F5 never delays the E6 quiet timer.
        if (plain.size > 16 && plain.size % 16 == 0) {
            var progress = false
            var latestLive: Update.Live? = null
            for (offset in plain.indices step 16) {
                when (val update = receiveBlock(plain.copyOfRange(offset, offset + 16), observedElapsedNanos)) {
                    is Update.Complete, is Update.Failed, Update.Empty -> return update
                    Update.Progress -> progress = true
                    is Update.Live -> latestLive = update
                    Update.Ignored -> Unit
                }
            }
            return if (progress) Update.Progress else latestLive ?: Update.Ignored
        }
        return receiveBlock(plain, observedElapsedNanos)
    }

    private fun receiveBlock(plain: ByteArray, observedElapsedNanos: Long): Update {
        // Canonical BM2 documentation says F5 has only nine logical bytes.
        // Status / activity values outside the known examples are still raw
        // data, not proof this is an E6 fragment. Use plausible voltage and
        // SOC instead of requiring a particular status/activity combination.
        // An E6 packed fragment can also begin with F5, so prefix alone is not
        // sufficient: e.g. f5004004... is only 0.04 V, not a live sample.
        if (plain.size == 16) {
            Bm2Protocol.parseLive(plain)?.takeIf {
                it.voltage.isFinite() && it.voltage in 4f..18f && it.soc in 0..100
            }?.let { return Update.Live(it) }
        }

        // Older BM2 versions did not require F4FF at byte zero. Accept
        // a marker inside the first notification or split across callbacks,
        // but do not append unrelated leading data.
        val payload = if (buffer.size() == 0) {
            val marker = findCrankStart(plain)
            when {
                marker >= 0 -> plain.copyOfRange(marker, plain.size)
                pendingHeaderF4 && plain[0] == 0xff.toByte() ->
                    byteArrayOf(0xf4.toByte()) + plain
                else -> {
                    pendingHeaderF4 = plain.last() == 0xf4.toByte()
                    return Update.Ignored
                }
            }
        } else plain
        pendingHeaderF4 = false

        if (buffer.size() + payload.size > MAX_TRANSFER_BYTES) {
            cancel()
            return Update.Failed("Starttest-Antwort ist zu groß")
        }
        buffer.write(payload)
        lastProgressElapsedNanos = maxOf(lastProgressElapsedNanos ?: requestedAtElapsedNanos, observedElapsedNanos)

        // A trailer confirms the stream terminator, not an independently
        // verified packet count. Legacy markerless curves are accepted only
        // after the full inactivity window and tagged as inferred completion.
        val raw = buffer.toByteArray()
        val withTrailer = Bm2Protocol.parseCrankTest(raw)
        if (withTrailer != null) {
            val accepted = withTrailer.takeIf(::plausible) ?: parseLegacyFlexible(raw)
            active = false
            return if (accepted != null) Update.Complete(accepted)
            else Update.Failed("Keine plausible Startkurve in der E6-Antwort")
        }
        return Update.Progress
    }

    private fun findCrankStart(data: ByteArray): Int {
        for (index in 0 until data.size - 1) {
            if (data[index] == 0xf4.toByte() && data[index + 1] == 0xff.toByte()) return index
        }
        return -1
    }

    private fun plausible(result: CrankTestInfo): Boolean =
        result.crankVoltage.isFinite() && result.crankVoltage in 4f..18f &&
            result.curve.size >= MIN_FLEXIBLE_POINTS &&
            result.curve.all { it.isFinite() && it in 4f..18f }

    /**
     * Compatible with the pre-alpha63 parseCrankFlexible implementation:
     * after F4FF, parse three-nibble voltages and discard invalid/padding
     * values. The previous all-zero-tail constraint rejected responses that
     * older versions correctly displayed. The quiet window is an inference:
     * an idle partial transfer cannot be distinguished conclusively without
     * a device-provided length or trailer.
     */
    private fun parseLegacyFlexible(raw: ByteArray): CrankTestInfo? {
        val start = findCrankStart(raw)
        if (start < 0) return null
        val trailer = run {
            var match = -1
            for (i in start + 2 until raw.size - 2) {
                if (raw[i] == 0xff.toByte() && raw[i + 1] == 0xfe.toByte() &&
                    raw[i + 2] == 0xfe.toByte()) { match = i; break }
            }
            match
        }
        var end = if (trailer > start) trailer else raw.size
        while (end > start && raw[end - 1] == 0.toByte()) end--
        if (end - start < 9) return null // header + at least two packed samples
        val body = raw.copyOfRange(start, end)
        val hex = Bm2Protocol.toHex(body)
        return runCatching {
            val block = hex.substring(4, 8).toInt(16)
            val crankRaw = hex.substring(8, 11).toInt(16)
            val status = hex.substring(11, 12).toInt(16)
            if (crankRaw !in 400..1800) return@runCatching null
            val curve = ArrayList<Float>()
            var index = 12
            while (index + 3 <= hex.length) {
                val point = hex.substring(index, index + 3).toInt(16) / 100f
                if (point in 4f..18f) curve += point
                index += 3
            }
            if (curve.size < MIN_FLEXIBLE_POINTS) return@runCatching null
            CrankTestInfo(block, crankRaw / 100f, status, curve, curve.minOrNull(), Bm2Protocol.toHex(body))
        }.getOrNull()
    }

    /** Legacy inference, not proof of completeness. Never accept after a brief pause. */
    fun settled(nowElapsedNanos: Long): Update? {
        if (!active || buffer.size() < MIN_FLEXIBLE_BYTES) return null
        val last = lastProgressElapsedNanos ?: return null
        if (nowElapsedNanos - last < SETTLE_WINDOW_MS * NANOS_PER_MILLI) return null
        if (last + SETTLE_WINDOW_MS * NANOS_PER_MILLI >
            requestedAtElapsedNanos + TOTAL_TIMEOUT_MS * NANOS_PER_MILLI) return null
        val parsed = parseLegacyFlexible(buffer.toByteArray()) ?: return null
        active = false
        return Update.Complete(parsed, endMarkerConfirmed = false)
    }

    /** The notification path and timer must classify an expired request identically. */
    fun deadlineUpdate(nowElapsedNanos: Long): Update? {
        settled(nowElapsedNanos)?.let { return it }
        val hasResponse = receivedBytes > 0 || pendingHeaderF4
        if (!timeOut(nowElapsedNanos)) return null
        return if (hasResponse) Update.Failed("Starttest-Antwort unvollständig oder Zeitlimit erreicht")
        else Update.Empty
    }

    fun remainingMillis(nowElapsedNanos: Long): Long {
        if (!active) return 0L
        val maxWait = if (buffer.size() == 0) FIRST_RESPONSE_TIMEOUT_MS else TOTAL_TIMEOUT_MS
        val absoluteDeadline = requestedAtElapsedNanos + maxWait * NANOS_PER_MILLI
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
        pendingHeaderF4 = false
        buffer.reset()
    }

    /** Returns true only for the one active request whose deadline has expired. */
    fun timeOut(nowElapsedNanos: Long): Boolean {
        if (!active) return false
        val maxWait = if (buffer.size() == 0) FIRST_RESPONSE_TIMEOUT_MS else TOTAL_TIMEOUT_MS
        val absoluteExpired = nowElapsedNanos - requestedAtElapsedNanos >= maxWait * NANOS_PER_MILLI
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
        internal const val FIRST_RESPONSE_TIMEOUT_MS = 6_000L
        internal const val INACTIVITY_TIMEOUT_MS = 5_000L
        private const val MAX_TRANSFER_BYTES = 128 * 1024
        internal const val SETTLE_WINDOW_MS = INACTIVITY_TIMEOUT_MS
        private const val MIN_FLEXIBLE_BYTES = 16
        private const val MIN_FLEXIBLE_POINTS = 2
        private const val NANOS_PER_MILLI = 1_000_000L
    }
}
