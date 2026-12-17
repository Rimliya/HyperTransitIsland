package io.github.amadeusssssss.hypertransit

import org.json.JSONObject
import java.io.File
import java.io.InputStream

internal class ShadowRecorder(private val file: File, stations: List<String>) {
    private val engine by lazy { MetroShadow(stations, StationLibrary.load(file.parentFile!!, file)) }
    private var disabled = false

    fun append(event: JSONObject): JSONObject? {
        if (event.getString("type") == "start") file.parentFile!!.mkdirs()
        file.appendText(event.toString() + "\n")
        if (disabled) return null
        val result = try {
            engine.accept(event)
        } catch (_: Exception) {
            // Losing experimental inference must not stop M2 collection.
            disabled = true
            JSONObject().put("type", "localError").put("ms", event.getLong("ms"))
        }
        if (result != null) file.appendText(result.toString() + "\n")
        return result
    }
}

// Restore user-selected exports after a reinstall. Never use an external filename as a path.
internal fun importHistory(dir: File, input: InputStream): Boolean {
    dir.mkdirs()
    val temp = File.createTempFile("import-", ".part", dir)
    try {
        input.bufferedReader().use { reader ->
            temp.bufferedWriter().use { writer ->
                var size = 0L
                val buf = CharArray(8192)
                var lineLength = 0
                while (true) {
                    val count = reader.read(buf)
                    if (count < 0) break
                    size += count
                    require(size <= 64L * 1024 * 1024)
                    for (i in 0 until count) {
                        lineLength = if (buf[i] == '\n') 0 else lineLength + 1
                        require(lineLength <= 512 * 1024)
                    }
                    writer.write(buf, 0, count)
                }
            }
        }
        val history = temp.useLines { readStationHistory(it) }
        require(history.anchors.isNotEmpty())
        if (dir.listFiles().orEmpty().any { f ->
                f.extension == "jsonl" && runCatching {
                    f.bufferedReader().use { JSONObject(it.readLine()).optLong("wallMs") } == history.wallMs
                }.getOrDefault(false)
            }) return false
        val target = File(dir, "${history.wallMs}-import.jsonl")
        check(!target.exists() && temp.renameTo(target))
        target.setLastModified(history.wallMs)
        return true
    } finally {
        temp.delete()
    }
}
