package io.github.amadeusssssss.hypertransit

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SamplingRadioTest {
    private val mobile = RadioSim(23, 1, "46000")
    private val unicom = RadioSim(47, 2, "46001")
    private val sources = radioSources(listOf(mobile, unicom), mobile.subId)

    private fun cell(mnc: String?, ms: Long = 90, registered: Boolean = true, type: String = "NR") =
        JSONObject().put("mcc", "460").put("mnc", mnc).put("ms", ms)
            .put("registered", registered).put("network", type)

    @Test fun unicomIsPrimaryEvenWhenMobileIsDefaultOrInFirstSlot() {
        assertEquals(listOf(RadioSource(unicom, true), RadioSource(mobile, false)), sources)
        assertEquals(sources, radioSources(listOf(unicom, mobile), unicom.subId))
        assertEquals("采集主卡 · SIM 2 · 联通", sources.first().label)
        assertEquals("采集辅卡 · SIM 1 · 移动", sources.last().label)
        assertEquals("联通", unicom.copy(plmn = "46006").operator)
        assertEquals("移动", mobile.copy(plmn = "46007").operator)
    }

    @Test fun noDuplicateOrPhantomSubscriptionWhenOnlyOneSimIsVisible() {
        assertTrue(radioSources(emptyList(), -1).isEmpty())
        assertEquals(listOf(RadioSource(mobile, true)), radioSources(listOf(mobile, mobile), -1))
        val unknown = RadioSim(101, 2, "")
        assertEquals(unknown, radioSources(listOf(mobile, unknown), 101).first().sim)
        assertEquals(1, radioSources(listOf(unicom, unknown), -1).size)
    }

    @Test fun sharedMobileResponseIsFlaggedWithoutRelabelingTheCells() {
        val rows = JSONArray().put(cell("00")).put(cell("01", registered = false))
        val result = sources.map {
            val stream = RadioStream(it)
            assertTrue(stream.begin(100))
            stream.complete(100, 120, rows)!!
        }
        assertEquals("different", result[0].getString("result"))
        assertEquals("matched", result[1].getString("result"))
        val source = result.first().getJSONObject("source")
        assertEquals("46001", source.getString("simPlmn"))
        assertEquals(2, source.getInt("slot"))
        assertEquals("primary", source.getString("role"))
        assertFalse(source.has("subId"))
        assertEquals("00", result[0].getJSONArray("samples").getJSONObject(0).getString("mnc"))
    }

    @Test fun mixedAndMissingNetworksAreNotReportedAsConfirmed() {
        fun result(rows: JSONArray): String {
            val stream = RadioStream(sources[0])
            stream.begin(0)
            return stream.complete(0, 120, rows)!!.getString("result")
        }
        assertEquals("mixed", result(JSONArray().put(cell("01")).put(cell("00"))))
        assertEquals("empty", result(JSONArray()))
        assertEquals("neighbors", result(JSONArray().put(cell("01", registered = false))))
        assertEquals("unknown", result(JSONArray().put(cell(null))))
        assertEquals("matched", result(JSONArray().put(cell("09"))))
    }

    @Test fun independentRequestsIgnoreLateCallbacksAndCountOnlyNewSampleTimes() {
        val main = RadioStream(sources[0])
        val aux = RadioStream(sources[1])
        val rows = JSONArray().put(cell("01", type = "LTE"))
        assertTrue(main.begin(0))
        assertTrue(aux.begin(0))
        assertNotNull(main.complete(0, 100, rows))
        assertFalse(main.begin(1500))
        assertFalse(aux.begin(3400))
        assertEquals("error", aux.complete(0, 4500, JSONArray(), "超时")!!.getString("result"))
        assertTrue(main.begin(5000))
        assertTrue(aux.begin(5000))
        assertNull(aux.complete(0, 5050, JSONArray().put(cell("00"))))
        assertNotNull(aux.complete(5000, 5100, JSONArray().put(cell("00", 5050))))
        assertNotNull(main.complete(5000, 5110, rows))
        assertNull(main.complete(5000, 9500, JSONArray(), "超时"))
        assertTrue("LTE" in main.status && "更新 1 次" in main.status && "延迟 5 秒" in main.status)
        assertTrue("NR" in aux.status && "更新 1 次" in aux.status)
    }

    @Test fun onlyNewInTripSamplesOfTheExpectedOperatorCountAsUpdates() {
        val stream = RadioStream(sources[0])
        fun updated(at: Long, vararg rows: JSONObject): Boolean {
            assertTrue(stream.begin(at))
            return stream.complete(at, at + 10, JSONArray(rows.toList()))!!.getBoolean("updated")
        }
        assertFalse(updated(0, cell("01", -500)))
        assertFalse(updated(5000, cell("00", 4990)))
        assertTrue(updated(10000, cell("01", 9990, type = "LTE"), cell("09", 9980)))
        assertFalse(updated(15000, cell("01", 9990)))
        assertFalse(updated(20000, cell("01", 9800)))
        assertTrue(updated(25000, cell("01", 24800)))
        assertTrue("匹配更新 2 次" in stream.status)
    }

    @Test fun reverseTripKeepsBothRadioStreamsSeparateFromLabelsAndAmap() {
        val trip = SamplingTrip(true, 1000)
        val lines = mutableListOf<String>()
        val journal = SampleJournal(trip.start) { lines.add(it.toString()) }
        journal.record(1000, JSONObject().put("type", "start").put("schema", 2)
            .put("stations", JSONArray(trip.stations)))
        val streams = sources.map { RadioStream(it) }
        for (stream in streams) stream.begin(0)
        journal.record(1100, streams[1].complete(0, 100, JSONArray(), "失败")!!)
        journal.record(1150, streams[0].complete(0, 150, JSONArray().put(cell("01")))!!)
        journal.observe(1200, MapHint("closed", "", "", -1))
        journal.record(1300, trip.mark(0, 0)!!)
        journal.record(91000, trip.mark(1, 1)!!)
        journal.record(92000, JSONObject().put("type", "end"))
        val summary = journalSummary(lines.asSequence())
        assertTrue("往龙归 · 已结束 · 基站 1 条" in summary)
        assertTrue("SIM 2 · 联通 · 匹配更新 1/1" in summary)
        assertTrue("SIM 1 · 移动 · 匹配更新 0/1" in summary)
        assertTrue("90 秒 · 林和西" in summary)
        assertTrue("导航已关闭" in summary)
    }
}
