package de.batterymonitor.app

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Ordered, private, append-only test sessions; exports never delete originals. */
internal class ReCapture(private val context: Context, private val error: (String) -> Unit) {
    private val folder = File(context.filesDir, "re_sessions").apply { mkdirs() }
    private val file = File(folder, "re-${System.currentTimeMillis()}-${UUID.randomUUID()}.jsonl")
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var seq = 0L
    private var closed = false
    @Volatile private var failed = false

    @Synchronized fun log(kind: String, vararg fields: Pair<String, Any?>) {
        if (closed) return
        val wall = System.currentTimeMillis()
        val entry = JSONObject().put("seq", ++seq).put("kind", kind)
            .put("epochMillis", wall).put("elapsedRealtimeNanos", SystemClock.elapsedRealtimeNanos())
            .put("localTime", Instant.ofEpochMilli(wall).atZone(ZoneId.systemDefault()).toString())
        fields.forEach { (key, value) -> entry.put(key, value ?: JSONObject.NULL) }
        val line = entry.toString() + "\n"
        io.execute { runCatching { file.appendText(line, Charsets.UTF_8) }.onFailure { fail(it) } }
    }
    private fun fail(e: Throwable) {
        if (!failed) { failed = true; main.post { error("Speicherfehler: ${e.message}; Log kann unvollständig sein") } }
    }
    @Synchronized fun saveCrank(raw: ByteArray) {
        if (closed) return
        val target = File(folder, "e6-${System.currentTimeMillis()}-${UUID.randomUUID()}.bin")
        val snapshot = raw.copyOf()
        io.execute { runCatching { target.writeBytes(snapshot) }.onFailure { fail(it) } }
    }
    fun recentCranks(): List<ByteArray> = folder.listFiles().orEmpty()
        .filter { it.name.startsWith("e6-") && it.extension == "bin" && it.length() <= 131072 }
        .sortedByDescending { it.name }.take(2).mapNotNull { runCatching { it.readBytes() }.getOrNull() }

    @Synchronized fun export(uri: Uri, done: (Boolean) -> Unit) {
        if (closed) { done(false); return }
        io.execute {
            val ok = runCatching {
                val output = requireNotNull(context.contentResolver.openOutputStream(uri, "w"))
                ZipOutputStream(output).use { zip ->
                    folder.listFiles().orEmpty().filter { it.extension in setOf("jsonl", "bin") }.sortedBy { it.name }.forEach { source ->
                        zip.putNextEntry(ZipEntry(source.name))
                        source.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
            }.isSuccess
            main.post { done(ok && !failed) }
        }
    }
    @Synchronized fun close() { closed = true; io.shutdown() }
}
