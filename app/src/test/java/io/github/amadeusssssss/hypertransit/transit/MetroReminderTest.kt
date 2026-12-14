package io.github.amadeusssssss.hypertransit.transit

import io.github.amadeusssssss.hypertransit.AlertDuration
import io.github.amadeusssssss.hypertransit.AlertSchedule
import io.github.amadeusssssss.hypertransit.Pulse
import io.github.amadeusssssss.hypertransit.Tone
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
        MetroTarget.FINAL to MetroRule(true, 1, vibrate = false, soundDuration = AlertDuration.CONTINUOUS),
        MetroTarget.TRANSFER to MetroRule(true, 2, sound = false),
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
        assertTrue(alerts.all { it.remaining == 1 && it.rule.soundDuration == AlertDuration.CONTINUOUS })
        assertEquals(2, stops)
    }

    @Test fun transferAndFinalUseSeparateRules() {
        for (i in listOf(3, 2, 1)) frame(i, types = "202")
        frame(0, types = "202", status = AmapTransitCard.ARRIVE_TRANSFER_STATION)
        for (i in listOf(2, 1)) frame(i, types = "202", at = 2)
        assertEquals(listOf(2, 1), alerts.map { it.remaining })
        assertEquals(listOf(true to false, false to true), alerts.map { it.rule.vibrate to it.rule.sound })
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

    @Test fun explicitSnoozeFiresOnceAtOneStopEvenWithRebounds() {
        rules[MetroTarget.FINAL] = MetroRule(true, 2)
        frame(2)
        assertTrue(reminder.canSnooze)
        reminder.snooze()
        for (left in listOf(2, 3, 2, 1, 1, 2, 1)) frame(left)
        assertEquals(listOf(2, 1), alerts.map { it.remaining })
        assertEquals(false, reminder.canSnooze)
    }

    @Test fun ordinaryStopAndLateSnoozeDoNotRearm() {
        rules[MetroTarget.FINAL] = MetroRule(true, 2)
        frame(2)
        frame(1)
        assertEquals(false, reminder.canSnooze)
        reminder.snooze()
        frame(1)
        assertEquals(1, alerts.size)
    }

    @Test fun snoozeDoesNotCarryIntoNextLegOrNewTrip() {
        frame(2, types = "202")
        reminder.snooze()
        frame(0, types = "202", status = AmapTransitCard.ARRIVE_TRANSFER_STATION)
        frame(1, types = "202")
        frame(1, types = "202", at = 2)
        assertEquals(listOf(MetroTarget.TRANSFER, MetroTarget.FINAL), alerts.map { it.target })
        reminder.reset()
        frame(2, types = "202")
        assertTrue(reminder.canSnooze)
        reminder.snooze()
        reminder.reset()
        frame(2, types = "202")
        frame(1, types = "202")
        assertEquals(4, alerts.size)
    }

    @Test fun settingsRoundTripAndDefaultOff() {
        for (duration in AlertDuration.entries) {
            val rule = MetroRule(true, 2, vibrationDuration = duration, soundDuration = AlertDuration.SHORT,
                pulse = Pulse.QUICK, strength = 50, tone = Tone.MESSAGE, volume = 25)
            assertEquals(rule, MetroRule.decode(rule.encode()))
        }
        assertEquals(false, MetroRule.decode(null).enabled)
    }

    @Test fun oldSettingsRetainChannelsAndSharedRepeat() {
        assertEquals(MetroRule(true, 2, sound = false), MetroRule.decode("true,2,VIBRATE,false"))
        val old = MetroRule.decode("true,1,SOUND,true")
        assertTrue(!old.vibrate && old.sound && old.soundDuration == AlertDuration.CONTINUOUS)
        val both = MetroRule.decode("true,2,BOTH,true")
        assertTrue(both.vibrate && both.sound)
        assertEquals(AlertSchedule(null, null, null), both.schedule())
    }

    @Test fun independentTimeoutsKeepStopActionUntilBothFinish() {
        val rule = MetroRule(true, vibrationDuration = AlertDuration.LONG, soundDuration = AlertDuration.SHORT)
        assertEquals(AlertSchedule(5000, 30000, 30000), rule.schedule())
        assertEquals(AlertSchedule(null, 30000, null), rule.copy(soundDuration = AlertDuration.CONTINUOUS).schedule())
        assertEquals(AlertSchedule(5000, null, null), rule.copy(vibrationDuration = AlertDuration.CONTINUOUS).schedule())
    }

    @Test fun disabledChannelsDoNotExtendNotification() {
        val rule = MetroRule(true, vibrationDuration = AlertDuration.CONTINUOUS, vibrate = false)
        assertEquals(AlertSchedule(10000, null, 10000), rule.schedule())
        assertEquals(AlertSchedule(null, null, 10000), rule.copy(sound = false).schedule())
        assertEquals(AlertSchedule(null, 5000, 5000), rule.copy(sound = false, vibrate = true,
            vibrationDuration = AlertDuration.SHORT).schedule())
    }
}
