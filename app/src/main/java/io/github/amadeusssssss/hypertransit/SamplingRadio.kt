package io.github.amadeusssssss.hypertransit

import org.json.JSONArray
import org.json.JSONObject

private const val UNICOM = "联通"
private const val MOBILE = "移动"

private fun carrier(plmn: String) = when (plmn) {
    "46001", "46006", "46009", "46010" -> UNICOM
    "46000", "46002", "46004", "46007", "46008", "46013" -> MOBILE
    "46003", "46005", "46011" -> "电信"
    else -> plmn.ifBlank { "未知网络" }
}

// Never serialize Android subscription IDs. Slots are one-based for display and export.
internal data class RadioSim(val subId: Int, val slot: Int, val plmn: String) {
    val operator get() = carrier(plmn)
}

internal data class RadioSource(val sim: RadioSim, val primary: Boolean) {
    val label get() = (if (primary) "采集主卡" else "采集辅卡") +
        (if (sim.slot > 0) " · SIM ${sim.slot}" else "") + " · ${sim.operator}"

    fun metadata() = JSONObject().put("role", if (primary) "primary" else "secondary")
        .put("slot", sim.slot).put("simPlmn", sim.plmn).put("label", label)
}

internal fun radioSources(active: List<RadioSim>, dataId: Int): List<RadioSource> {
    val sims = active.distinctBy { it.subId }.sortedByDescending { it.subId == dataId }
    val main = sims.firstOrNull { it.operator == UNICOM } ?: sims.firstOrNull() ?: return emptyList()
    val others = sims.filter { it.subId != main.subId && it.slot != main.slot }
    val second = others.firstOrNull { it.operator == MOBILE } ?: others.firstOrNull()
    return listOfNotNull(RadioSource(main, true), second?.let { RadioSource(it, false) })
}

// Main-thread state for one subscription. Never use a neighbor cell to verify the serving network.
internal class RadioStream(val source: RadioSource) {
    private var requested = -1L
    private var pending = false
    private var lastSample = -1L
    private var updates = 0
    var status = "等待基站"
        private set

    fun begin(at: Long): Boolean {
        if (pending || (requested >= 0 && at - requested < 3000)) return false
        requested = at
        pending = true
        return true
    }

    fun complete(at: Long, received: Long, rows: JSONArray, error: String? = null): JSONObject? {
        if (!pending || at != requested) return null
        pending = false
        val serving = (0 until rows.length()).map { rows.getJSONObject(it) }.filter { it.optBoolean("registered") }
        val networks = serving.map { row ->
            val mcc = row.optString("mcc")
            val mnc = row.optString("mnc")
            if (mcc.isEmpty() || mnc.isEmpty()) "" else mcc + mnc.padStart(2, '0')
        }.distinctBy { carrier(it) }
        val result = when {
            error != null -> "error"
            rows.length() == 0 -> "empty"
            serving.isEmpty() -> "neighbors"
            networks.size > 1 -> "mixed"
            networks.single().isEmpty() || source.sim.plmn.isEmpty() -> "unknown"
            carrier(networks.single()) != source.sim.operator -> "different"
            else -> "matched"
        }
        val latest = serving.maxOfOrNull { it.getLong("ms") }
        val age = latest?.let { (received - it).coerceAtLeast(0) / 1000 }
        val updated = result == "matched" && latest != null && latest > lastSample
        if (updated) {
            updates++
            lastSample = requireNotNull(latest)
        }
        val types = serving.map { it.optString("network") }.distinct().joinToString("/")
        val observed = networks.joinToString("/") { carrier(it) }
        val detail = when (result) {
            "error" -> error!!
            "empty" -> "暂无 LTE/NR"
            "neighbors" -> "仅邻区，无注册小区"
            "mixed" -> "返回多个网络 $observed"
            "unknown" -> "归属待核对 · $observed"
            "different" -> "返回$observed，和卡不符"
            else -> "已注册 ${networks.single()}"
        }
        status = if (latest == null) detail else "$detail · $types · 延迟 ${age} 秒"
        status += " · 匹配更新 $updates 次"
        return JSONObject().put("type", "cells").put("source", source.metadata())
            .put("requestMs", at).put("result", result).put("updated", updated)
            .put("error", error).put("samples", rows)
    }
}
