package io.github.amadeusssssss.hypertransit

import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun localDescription(event: JSONObject): String {
    val name = event.optString("station")
    return when (event.optString("state")) {
        "candidate" -> "疑似接近 $name · 等待核对"
        "arrival" -> if (event.optString("basis") == "terminalHandover") "终点换区估计 · $name" else "估计到站 · $name"
        "near" -> "仍在 $name 附近"
        "between" -> "区间中 · 上次识别 $name"
        "terminal" -> "已记录终点估计 · $name"
        "lost" -> "基站数据中断"
        "conflict" -> "小区指向不同站点，暂不判定"
        else -> "等待匹配站点"
    }
}

internal fun libraryDescription(event: JSONObject) = if (event.optInt("stations") == 0)
    "暂无样本 · 导入旧行程或完成本趟后下次对照"
else "参考 ${event.optInt("trips")} 趟 · 覆盖 ${event.optInt("stations")} 站"

// Compare after the trip so undo, missing labels and estimates later than taps are accounted for.
internal class StationComparison {
    private var version = "M3"
    private var handover: String? = null
    private var library: String? = null
    private var route = emptyList<String>()
    private val manual = linkedMapOf<String, Long>()
    private val local = mutableMapOf<String, Long>()
    private val amap = mutableMapOf<String, Long>()

    fun observe(event: JSONObject) {
        val station = event.optString("station")
        val ms = event.optLong("ms")
        when (event.optString("type")) {
            "start" -> event.optJSONArray("stations")?.let { names ->
                route = List(names.length()) { names.optString(it) }
            }
            "localStart" -> {
                if (event.optInt("version") == 2) version = "M3.1"
                library = libraryDescription(event)
            }
            "localError" -> library = "本地识别暂停，采集继续"
            "manual" -> manual[station] = ms
            "undo" -> manual.remove(station)
            "local" -> if (event.optString("state") == "arrival") {
                local.putIfAbsent(station, ms)
                if (event.optString("basis") == "terminalHandover") handover = station
            }
            "amap" -> when (event.optString("state")) {
                "4" -> if (station != route.lastOrNull()) amap.putIfAbsent(station, ms)
                "arrival", "finished" -> {
                    val target = event.optString("target").ifBlank { station }
                    if (target == route.lastOrNull()) amap.putIfAbsent(target, ms)
                }
            }
        }
    }

    fun lines(): List<String> {
        val info = library ?: return emptyList()
        return buildList {
            add("$version 本地对照 · $info")
            add("相对手动确认，高德取首次站名状态，终点取到达状态。— 表示无记录。")
            for (name in route) {
                val mark = manual[name]
                if (mark == null && name !in local && name !in amap) continue
                fun delta(ms: Long?): String {
                    if (ms == null) return "—"
                    if (mark == null) return "第 ${ms / 1000} 秒"
                    val seconds = (abs(ms - mark) / 1000.0).roundToInt()
                    return when {
                        seconds == 0 -> "同步"
                        ms > mark -> "晚 $seconds 秒"
                        else -> "早 $seconds 秒"
                    }
                }
                val label = if (mark == null) "$name（未标）" else name
                val source = if (name == handover) "本地（换区估计）" else "本地"
                add("$label · $source${delta(local[name])} · 高德${delta(amap[name])}")
            }
        }
    }
}
