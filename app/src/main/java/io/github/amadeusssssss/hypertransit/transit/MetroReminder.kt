package io.github.amadeusssssss.hypertransit.transit

import io.github.amadeusssssss.hypertransit.MetroRule
import io.github.amadeusssssss.hypertransit.MetroTarget
import org.json.JSONArray
import org.json.JSONObject

internal data class MetroAlert(val target: MetroTarget, val station: String, val remaining: Int, val rule: MetroRule)

/** Owned by the trip worker. Acknowledgement stops output without rearming the leg. */
internal class MetroReminder {
    private data class Node(val leg: Int, val line: String, val target: MetroTarget)
    private val fired = mutableMapOf<Node, String>()
    private var active: Node? = null
    private var snoozed: Node? = null
    var canSnooze = false
        private set

    fun snooze() {
        if (canSnooze) {
            snoozed = active
            canSnooze = false
        }
    }

    fun cancelSnooze() {
        snoozed = null
        canSnooze = false
    }

    private var route: List<String>? = null

    fun reset() {
        cancelSnooze()
        fired.clear()
        active = null
        route = null
    }

    // 113 can contain unrelated route previews. Only the navigation card owns the itinerary.
    fun plan(caps: JSONArray, stop: () -> Unit) {
        val next = (0 until caps.length()).mapNotNull { index ->
            val cap = caps.optJSONObject(index) ?: return@mapNotNull null
            if (AmapTransitEntity.walkOrBike(cap)) null else cap.optString("text").trim()
        }
        if (route != null && next != route) {
            stop()
            reset()
        }
        route = next
    }

    fun update(entity: JSONObject, real: Boolean, rules: Map<MetroTarget, MetroRule>,
               stop: () -> Unit, play: (MetroAlert) -> Unit) {
        val legs = entity.getJSONArray("naviInfo")
        val at = (0 until legs.length()).firstOrNull { legs.getJSONObject(it).optBoolean("isCurrent") }
        val leg = at?.let { legs.getJSONObject(it) }
        val off = leg?.optJSONObject("off_station")
        val station = off?.optString("stationName").orEmpty()
        val remaining = leg?.optInt("remainStations", -1) ?: -1
        val riding = entity.optString("status") in listOf(AmapTransitCard.NEXT_STATION,
            AmapTransitCard.NEXT_DESTINATION, AmapTransitCard.ARRIVE_COMMON_STATION)
        if (!real || at == null || !riding || entity.optBoolean("offRoute") ||
            !AmapTransitCard.subway(leg?.optString("transportType")) || remaining <= 0) {
            if (active != null) stop()
            cancelSnooze()
            active = null
            return
        }
        val target = if (off?.optBoolean("isTransferStation") == true) MetroTarget.TRANSFER else MetroTarget.FINAL
        val node = Node(at, legs.getJSONObject(at).optString("lineName"), target)
        val previous = fired[node]
        if (active != null && (active != node ||
                (!previous.isNullOrBlank() && station.isNotBlank() && station != previous))) {
            stop()
            cancelSnooze()
            active = null
        }
        if (remaining == 1) canSnooze = false
        val repeat = snoozed == node && remaining == 1
        if (repeat) snoozed = null
        if (previous != null && !repeat) {
            // Late plan enrichment must not replay an already acknowledged alert.
            if (previous.isBlank() && station.isNotBlank()) fired[node] = station
            if (station.isBlank() || previous.isBlank() || station == previous) return
            fired.remove(node)
        }
        val rule = rules[target] ?: return
        if (rule.enabled && remaining <= rule.lead) {
            active = node
            canSnooze = remaining == 2
            val name = station.ifBlank { previous.orEmpty() }
            fired[node] = name
            play(MetroAlert(target, name, remaining, rule))
        }
    }
}
