package io.github.amadeusssssss.hypertransit.transit

import io.github.amadeusssssss.hypertransit.AlertMode
import io.github.amadeusssssss.hypertransit.MetroRule
import io.github.amadeusssssss.hypertransit.MetroTarget
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MetroReminderTest {
    private val reminder = MetroReminder()
    private val alerts = mutableListOf<MetroAlert>()
    private var stops = 0
    private val rules = mutableMapOf(
        MetroTarget.FINAL to MetroRule(true, 1, AlertMode.SOUND, true),
        MetroTarget.TRANSFER to MetroRule(true, 2, AlertMode.VIBRATE),
    )

    private fun frame(left: Int, station: String = "体育西路", types: String = "20", at: Int = 0,
                      status: String = AmapTransitCard.NEXT_STATION, real: Boolean = true,
                      offRoute: Boolean = false) {
        val caps = JSONArray()
        types.forEach { caps.put(JSONObject().put("capsuleType", it.toString()).put("text", "3号线")) }
        val card = JSONObject().put("titleItems", JSONArray().put(JSONObject().put("text", "· $station")))
            .put("offRoute", offRoute)
        val entity = AmapTransitEntity.build(null, caps, card, at, status,
            AmapTransitEntity.Live(left, 0.5, "", JSONArray()), null, "", "", "trip")
        reminder.update(entity, real, rules, { stops++ }, { alerts.add(it) })
    }

    @Test fun replayBothDirectionsWithCountCorrections() {
        for (station in listOf("体育西路", "龙归")) {
            reminder.reset()
            val milestones = AmapTransitMilestones()
            listOf(6, 3, 2, 1, 1, 2, 1, 0).forEachIndexed { i, left ->
                val now = 60000L * i
                milestones.observe(left, 6, "", now)
                frame(left, station, status = milestones.rideStatus(left, true, false, true, now, 16).status)
            }
        }
        assertEquals(listOf("体育西路", "龙归"), alerts.map { it.station })
        assertTrue(alerts.all { it.remaining == 1 && it.rule.repeat })
        assertEquals(2, stops)
    }

    @Test fun transferAndFinalUseSeparateRules() {
        for (i in listOf(3, 2, 1)) frame(i, types = "202")
        frame(0, types = "202", status = AmapTransitCard.ARRIVE_TRANSFER_STATION)
        for (i in listOf(2, 1)) frame(i, types = "202", at = 2)
        assertEquals(listOf(2, 1), alerts.map { it.remaining })
        assertEquals(listOf(AlertMode.VIBRATE, AlertMode.SOUND), alerts.map { it.rule.mode })
        assertEquals(1, stops)
    }

    @Test fun skipSyntheticBusWaitingAndCancelledFrames() {
        frame(1, real = false)
        frame(1, types = "1")
        frame(1, status = AmapTransitCard.WAITING)
        frame(1, offRoute = true)
        frame(0)
        frame(1, types = "22", real = false)
        assertTrue(alerts.isEmpty())
    }

    @Test fun replanOnSameLineAndNewSession() {
        frame(1)
        frame(1, "龙归")
        frame(1, "龙归")
        reminder.reset()
        frame(1, "龙归")
        assertEquals(listOf("体育西路", "龙归", "龙归"), alerts.map { it.station })
    }

    @Test fun disabledFinalDoesNotDisableTransferAndSkippedThresholdStillFires() {
        rules[MetroTarget.FINAL] = MetroRule()
        frame(1)
        frame(3, types = "21")
        frame(1, types = "21")
        assertEquals(MetroTarget.TRANSFER, alerts.single().target)
    }

    @Test fun routeReplacementStopsOutputAndRearms() {
        fun plan(line: String) = reminder.plan(JSONArray().put(JSONObject()
            .put("text", line).put("capsuleType", "2"))) { stops++ }
        plan("3号线")
        frame(1)
        plan("3号线")
        frame(1)
        assertEquals(0, stops)
        plan("2号线")
        assertEquals(1, stops)
        frame(1)
        assertEquals(2, alerts.size)
    }

    @Test fun transientOffRouteDoesNotRearmButChangedDestinationDoes() {
        frame(1)
        frame(1, offRoute = true)
        frame(1)
        assertEquals(1, alerts.size)
        frame(1, offRoute = true)
        frame(1, "龙归")
        assertEquals(2, alerts.size)
    }

    @Test fun settingsRoundTripAndDefaultOff() {
        for (mode in AlertMode.entries) {
            val rule = MetroRule(true, 2, mode, true)
            assertEquals(rule, MetroRule.decode(rule.encode()))
        }
        assertEquals(false, MetroRule.decode(null).enabled)
    }
}
