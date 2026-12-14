package io.github.amadeusssssss.hypertransit.transit

import io.github.amadeusssssss.hypertransit.MetroRule
import io.github.amadeusssssss.hypertransit.MetroTarget
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class MetroStationReplayTest {
    private val milestones = AmapTransitMilestones()
    private val reminder = MetroReminder()
    private val alerts = mutableListOf<MetroAlert>()
    private val caps = JSONArray("""[{"capsuleType":"2","text":"3号线"}]""")
    private val plan = JSONObject("""{"segmentlist":[{"bustype":"2","bus_key_name":"3号线",
        "on_station":{"name":"永泰"},"via_st_list":[{"name":"白云大道北"},{"name":"嘉禾望岗"}],
        "off_station":{"name":"龙归"}}]}""")

    private fun frame(tip: Int, now: Long, stop: String = "嘉禾望岗"): AmapTransitFocus.Model {
        milestones.observe(1, 3, stop, now)
        val step = milestones.rideStatus(1, true, false, true, now, tip)
        val live = AmapTransitEntity.Live(1, 0.75, stop, JSONArray(), tip)
        val entity = AmapTransitEntity.build(plan, caps, null, 0, step.status, live, null, "", "", "test")
        reminder.update(entity, true, mapOf(MetroTarget.FINAL to MetroRule(enabled = true)),
            {}, { alerts.add(it) })
        val trip = AmapTransitCard.Trip.parse(entity)
        val card = AmapTransitCard.of(trip)!!
        val model = AmapTransitFocus.modelOf(trip, card)!!
        assertEquals(model.prefix to model.title, AmapTransitFocus.lockscreenText(model, card.kind))
        return model
    }

    @Test fun lastIntermediateStopThenCruiseThenApproach() {
        val here = frame(4, 100_000)
        assertEquals("当前站", here.prefix)
        assertEquals("嘉禾望岗", here.title)
        assertEquals("1站后 龙归下车", here.contentPre)
        assertEquals(1, alerts.size)
        assertEquals("嘉禾望岗", frame(4, 145_000).pillRightText)
        val moving = frame(16, 150_000)
        assertEquals("下一站", moving.prefix)
        assertEquals("龙归", moving.title)
        assertEquals("即将下车", frame(8, 235_000).prefix)
        assertEquals("龙归", alerts.single().station)
    }

    @Test fun missingApproachSignalDoesNotInventAnImminentArrival() {
        frame(4, 100_000)
        val model = frame(-1, 160_000, "")
        assertEquals("下一站", model.pillLeftText)
        assertEquals("龙归", model.pillRightText)
        assertEquals(1, alerts.size)
    }

    @Test fun matchedIntermediateDwellOutranksConflictingCountsOnlyAtTheStation() {
        fun resolve(tip: Int, named: Int, count: Int, bus: Boolean = false) =
            AmapTransitMilestones.resolveRemain(bus, 3, count, count, count, named, 0.7, true, true, tip)
        assertEquals(2, resolve(4, 2, 1))
        assertEquals(1, resolve(4, 1, 0))
        assertEquals(1, resolve(16, 2, 1))
        assertEquals(0, resolve(48, 1, 0))
        assertEquals(1, resolve(4, 2, 1, bus = true))
    }

    @Test fun liveStationSurvivesMissingPlanAndDoesNotBecomeTheNextStop() {
        fun render(tip: Int, status: String): AmapTransitFocus.Model {
            val live = AmapTransitEntity.Live(1, 0.8, "林和西", JSONArray(), tip)
            val card = JSONObject("""{"titleItems":[{"text":"1站后"},{"text":"· 体育西路"}]}""")
            val entity = AmapTransitEntity.build(null, caps, card, 0, status, live, null, "", "", "test")
            val trip = AmapTransitCard.Trip.parse(entity)
            return AmapTransitFocus.modelOf(trip, AmapTransitCard.of(trip)!!)!!
        }
        assertEquals("林和西", render(4, AmapTransitCard.ARRIVE_COMMON_STATION).title)
        assertEquals("体育西路", render(16, AmapTransitCard.NEXT_DESTINATION).title)
    }
}
