package de.batterymonitor.app

import de.batterymonitor.app.protocol.Bm2Protocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

internal data class DebugPacket(
    val time: Long, val nanos: Long, val rssi: Int, val source: String,
    val raw: String, val blocks: List<String>, val result: String,
)

internal data class DebugSession(val address: String? = null, val recording: Boolean = false,
    val packets: List<DebugPacket> = emptyList())

/** Opt-in, bounded and process-local. No additional scan or GATT session. */
internal object BroadcastDebug {
    private val current = MutableStateFlow(DebugSession())
    val session = current.asStateFlow()

    fun toggle(address: String) {
        val old = current.value
        current.value = if (old.address.equals(address, true)) old.copy(recording = !old.recording)
            else DebugSession(address, true)
    }

    fun clear() { current.value = DebugSession() }

    fun record(address: String, raw: ByteArray, time: Long, nanos: Long, rssi: Int, source: String, result: String) {
        val old = current.value
        if (!old.recording || !address.equals(old.address, true) ||
            old.packets.any { nanos > 0 && it.nanos == nanos }) return
        val packet = DebugPacket(time, nanos, rssi, source, hex(raw), blocks(raw), result)
        current.value = old.copy(packets = (listOf(packet) + old.packets).sortedByDescending { it.nanos }.take(100))
    }

    private fun hex(bytes: ByteArray): String = bytes.joinToString(" ") {
        (it.toInt() and 255).toString(16).padStart(2, '0').uppercase(Locale.ROOT)
    }

    // Mirror the production AD framing, including blocks rejected by field validation.
    internal fun blocks(raw: ByteArray): List<String> = buildList {
        var i = 0
        while (i < raw.size) {
            val length = raw[i].toInt() and 255
            if (length == 0 || i + length >= raw.size) break
            if (length >= 17 && raw[i + 1] == (-1).toByte()) {
                val cipher = raw.copyOfRange(i + 2, i + 18)
                val plain = runCatching { Bm2Protocol.decrypt(cipher) }.getOrNull()
                add("FF   " + hex(cipher))
                if (plain != null) {
                    fun u(index: Int) = plain[index].toInt() and 255
                    fun voltage(index: Int) = "%.2f V".format(Locale.US, ((u(index) shl 8) or u(index + 1)) / 100f)
                    add("BM2  " + hex(plain))
                    add("[06–07] ${voltage(6)}   [08] SOC ${u(8)}%")
                    add("[09] ${u(9)}   [10] ${u(10)}   [14] FW ${u(14)}")
                    add("[11–12] Start ${hex(plain.copyOfRange(11, 13))} = ${voltage(11)}   [13] ${u(13)}")
                }
            }
            i += length + 1
        }
    }
}
