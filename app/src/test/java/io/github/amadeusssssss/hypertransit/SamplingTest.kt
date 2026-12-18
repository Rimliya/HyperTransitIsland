package io.github.amadeusssssss.hypertransit

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SamplingTest {
    private val lines = mutableListOf<String>()
    private val trip = SamplingTrip(false, 1000L)
    private val journal = SampleJournal(trip.start) { lines.add(it.toString()) }

    @Test fun routeAndReverseHaveTheSameElevenStops() {
        val reverse = SamplingTrip(true, 0)
        assertEquals(11, trip.stations.distinct().size)
        assertEquals(trip.stations.reversed(), reverse.stations)
        assertEquals("嘉禾望岗", reverse.stations[9])
        assertEquals("龙归", reverse.stations.last())
    }

    @Test fun staleNotificationAndOutOfOrderMarkCannotSkipStations() {
        assertNotNull(trip.mark(8, 0))
        assertNull(trip.mark(9, 0))
        assertNull(trip.mark(8, 1))
        assertNull(trip.mark(11, 1))
        assertEquals("广州东站", trip.last)
        assertEquals(9, trip.next)
    }

    @Test fun correctionRestoresSkippedIndexAndLeavesAnAuditTrail() {
        journal.record(2000, trip.mark(9, 0)!!)
        journal.record(3000, trip.undo()!!)
        assertEquals(0, trip.next)
        assertNull(trip.undo())
        assertNull(trip.mark(9, 0))
        journal.record(4000, trip.mark(8, 2)!!)
        val summary = journalSummary(lines.asSequence())
        assertEquals(3, lines.size)
        assertTrue("广州东站" in summary)
        assertFalse("林和西" in summary)
    }

    @Test fun earlyAmapArrivalDoesNotRelabelOrTerminateTheTrip() {
        journal.record(1000, JSONObject().put("type", "start").put("stations", JSONArray(trip.stations)))
        journal.observe(2000, MapHint("4", "体育西路", "体育西路", 0))
        journal.observe(3000, MapHint("finished", "", "", -1))
        assertEquals(0, trip.next)
        journal.record(5000, trip.mark(9, 0)!!)
        journal.sample(6000, "accel", JSONArray().put(JSONArray("[4999,0.01,9.8,0.02]")))
        journal.sample(8000, "cells", JSONArray().put(JSONObject().put("network", "LTE").put("ms", 6200)))
        journal.record(125000, trip.mark(10, 1)!!)
        journal.record(130000, JSONObject().put("type", "end"))
        val summary = journalSummary(lines.asSequence())
        assertTrue("高德在第 2 秒报到终点" in summary)
        assertTrue("4 秒 · 林和西" in summary)
        assertTrue("124 秒 · 体育西路" in summary)
        assertTrue("基站 1 条 · 加速度 1 帧" in summary)
        assertEquals("finished", JSONObject(lines[3]).getJSONObject("lastAmap").getString("state"))
        assertEquals(2000L, JSONObject(lines[3]).getLong("hintAgeMs"))
    }

    @Test fun closingNavigationDoesNotHideEarlyArrivalEvidence() {
        journal.observe(4000, MapHint("arrival", "", "体育西路", 0))
        journal.observe(5000, MapHint("closed", "", "", -1))
        journal.record(7000, trip.mark(9, 0)!!)
        val summary = journalSummary(lines.asSequence())
        assertTrue("3 秒 · 报到 体育西路" in summary)
        assertTrue("4 秒 · 导航已关闭" in summary)
        assertTrue("6 秒 · 林和西" in summary)
    }

    @Test fun repeatedHintsUpdateAgeWithoutManufacturingLabels() {
        val hint = MapHint("4", "嘉禾望岗", "龙归", 1)
        journal.observe(1500, hint)
        journal.observe(4200, hint)
        assertEquals(1, lines.size)
        journal.record(5000, trip.mark(1, 0)!!)
        assertEquals(800L, JSONObject(lines.last()).getLong("hintAgeMs"))
    }

    @Test fun interruptedSessionStillShowsConfirmedStopsWithoutAmap() {
        journal.record(1000, trip.mark(0, 0)!!)
        val summary = journalSummary((lines + "{").asSequence())
        assertTrue("记录中断" in summary)
        assertTrue("暂无高德记录" in summary)
        assertTrue("龙归" in summary)
    }
}
