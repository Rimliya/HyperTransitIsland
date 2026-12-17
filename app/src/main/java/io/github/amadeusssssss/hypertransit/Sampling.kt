package io.github.amadeusssssss.hypertransit

import org.json.JSONArray
import org.json.JSONObject

internal val lineThree = listOf("龙归", "嘉禾望岗", "白云大道北", "永泰", "同和", "京溪南方医院",
    "梅花园", "燕塘", "广州东站", "林和西", "体育西路")

internal class SamplingTrip(reverse: Boolean, val start: Long) {
    val stations = if (reverse) lineThree.reversed() else lineThree
    private val labels = mutableListOf<Int>()
    val next get() = (labels.lastOrNull() ?: -1) + 1
    val last get() = labels.lastOrNull()?.let { stations[it] }
    var revision = 0
        private set

    fun mark(index: Int, expected: Int): JSONObject? {
        if (expected != revision || index !in next..stations.lastIndex) return null
        labels.add(index)
        return JSONObject().put("type", "manual").put("station", stations[index]).put("id", ++revision)
    }

    fun undo(): JSONObject? {
        if (labels.isEmpty()) return null
        revision++
        return JSONObject().put("type", "undo").put("station", stations[labels.removeAt(labels.lastIndex)])
    }
}

internal data class MapHint(val state: String, val station: String, val target: String, val remaining: Int) {
    companion object {
        fun from(event: JSONObject) = MapHint(event.optString("state"), event.optString("station"),
            event.optString("target"), event.optInt("remaining", -1))
    }

    fun json() = JSONObject().put("type", "amap").put("state", state).put("station", station)
        .put("target", target).put("remaining", remaining)

    fun description(): String = when (state) {
        "waiting" -> "候车"
        "4" -> "停站 ${station.ifBlank { "未知" }}"
        "8" -> "接近 $target"
        "48", "arrival" -> "报到 $target"
        "finished" -> "导航报到终点"
        "closed" -> "导航已关闭"
        else -> "行驶中 · 最近站 ${station.ifBlank { "未知" }}"
    } + if (remaining >= 0) " · 剩 $remaining 站" else ""
}

// Append-only journal. Only the button events are ground truth, never Amap or the route order.
internal class SampleJournal(private val start: Long, private val write: (JSONObject) -> Unit) {
    private var hint: MapHint? = null
    private var hintTime = 0L

    fun record(now: Long, event: JSONObject) {
        event.put("ms", now - start)
        if (event.optString("type") == "manual") {
            hint?.let { event.put("lastAmap", it.json()).put("hintAgeMs", now - hintTime) }
        }
        write(event)
    }

    fun observe(now: Long, value: MapHint) {
        hintTime = now
        if (hint == value) return
        hint = value
        record(now, value.json())
    }

    fun sample(now: Long, kind: String, data: JSONArray) {
        record(now, JSONObject().put("type", kind).put("samples", data))
    }
}

internal fun journalSummary(lines: Sequence<String>): String {
    val labels = mutableListOf<String>()
    val comparison = StationComparison()
    class RadioCounts(var polls: Int = 0, var updates: Int = 0, var different: Int = 0)
    val sources = linkedMapOf<String, RadioCounts>()
    var cells = 0
    var motion = 0
    var complete = false
    var direction = ""
    val reports = mutableListOf<String>()
    for (line in lines) {
        val event = runCatching { JSONObject(line) }.getOrNull() ?: continue
        comparison.observe(event)
        val ms = event.optLong("ms")
        when (event.optString("type")) {
            "start" -> event.optJSONArray("stations")?.let { direction = it.optString(it.length() - 1) }
            "manual" -> {
                val hint = event.optJSONObject("lastAmap")
                val comparison = if (hint == null) "暂无高德记录" else {
                    val source = MapHint.from(hint)
                    "高德上报（${event.optLong("hintAgeMs") / 1000} 秒前）${source.description()}"
                }
                labels.add("${ms / 1000} 秒 · ${event.optString("station")}\n$comparison")
            }
            "undo" -> labels.removeLastOrNull()
            "cells" -> {
                cells += event.optJSONArray("samples")?.length() ?: 0
                event.optJSONObject("source")?.let { source ->
                    val counts = sources.getOrPut(source.optString("label")) { RadioCounts() }
                    counts.polls++
                    if (event.optBoolean("updated")) counts.updates++
                    if (event.optString("result") in listOf("different", "mixed")) counts.different++
                }
            }
            "accel" -> motion += event.optJSONArray("samples")?.length() ?: 0
            "amap" -> {
                val hint = MapHint.from(event)
                when (hint.state) {
                    "finished" -> reports.add("高德在第 ${ms / 1000} 秒报到终点")
                    "4", "8", "48", "arrival", "closed" -> reports.add("${ms / 1000} 秒 · ${hint.description()}")
                }
            }
            "end" -> complete = true
        }
    }
    val status = if (complete) "已结束" else "记录中断"
    val summary = mutableListOf("往$direction · $status · 基站 $cells 条 · 加速度 $motion 帧")
    for ((label, counts) in sources) {
        summary.add("$label · 匹配更新 ${counts.updates}/${counts.polls} 次 · 异网或混合 ${counts.different} 次")
    }
    summary.addAll(comparison.lines())
    if (labels.isNotEmpty()) summary.add("手动确认")
    summary.addAll(labels)
    if (reports.isNotEmpty()) summary.add("高德参考记录")
    summary.addAll(reports)
    return summary.joinToString("\n")
}
