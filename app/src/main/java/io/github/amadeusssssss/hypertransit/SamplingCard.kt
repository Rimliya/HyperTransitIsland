package io.github.amadeusssssss.hypertransit

import org.json.JSONArray
import org.json.JSONObject

// Only manual progress selects the station. Amap may already have closed navigation.
internal class SamplingCard(state: Recording) {
    val pending = state.stations.getOrNull(state.next)
    val previous = state.stations.getOrNull(state.next - 1)
    val station = pending ?: state.stations.last()
    val status = if (pending != null) "待标记" else "已标终点"
    val title = "$status · $station"
    val detail = when {
        pending == null -> "采集仍在继续，请停止并保存"
        previous == null -> "往 ${state.stations.last()} · 实际到站时确认"
        else -> "上次标记 · $previous"
    }

    enum class Button(val command: String, val label: String) {
        MARK(SamplingService.MARK, "确认到站"), UNDO(SamplingService.UNDO, "撤销");
        val key get() = "miui.focus.action_sampling_$command"
    }

    val buttons = buildList {
        if (pending != null) add(Button.MARK)
        if (previous != null) add(Button.UNDO)
    }

    fun template(): JSONObject {
        val pic = JSONObject().put("type", 1).put("pic", PIC)
        val island = JSONObject().put("islandProperty", 1)
            .put("bigIslandArea", JSONObject()
                .put("imageTextInfoLeft", JSONObject().put("type", 1).put("picInfo", pic)
                    .put("textInfo", JSONObject().put("title", status)))
                .put("imageTextInfoRight", JSONObject().put("type", 2)
                    .put("textInfo", JSONObject().put("title", station))))
            .put("smallIslandArea", JSONObject().put("picInfo", pic))
        val actions = JSONArray()
        for (button in buttons) {
            actions.put(JSONObject().put("action", button.key).put("actionTitle", button.label)
                .put("type", 2).put("actionTitleColor", "#FFFFFF")
                .put("actionBgColor", if (button == Button.MARK) "#0067D8" else "#555962"))
        }
        return JSONObject().put("protocol", 1).put("scene", "template_v2")
            .put("ticker", title).put("tickerPic", PIC).put("aodTitle", title).put("aodPic", PIC)
            .put("enableFloat", false).put("islandFirstFloat", false).put("reopen", "close")
            .put("updatable", true).put("param_island", island)
            .put("title", title).put("content", detail).put("showSmallIcon", false).put("padding", true)
            .put("baseInfo", JSONObject().put("type", 2).put("title", title).put("content", detail))
            .put("picInfo", pic).put("actions", actions)
    }

    companion object {
        const val PIC = "miui.focus.pic_sampling"
    }
}
