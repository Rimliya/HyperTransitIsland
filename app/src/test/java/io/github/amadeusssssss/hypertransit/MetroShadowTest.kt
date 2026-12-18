package io.github.amadeusssssss.hypertransit

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MetroShadowTest {
    @get:Rule val folder = TemporaryFolder()
    private val mobile = StationCell("46000", "NR", 7, 10001)
    private val unicom = StationCell("46001", "NR", 7, 20001)
    private val next = mobile.copy(id = 30001)
    private val route = lineThree.reversed()

    private fun event(kind: String, ms: Long) = JSONObject().put("type", kind).put("ms", ms)
    private fun start(wall: Long = 1L) = event("start", 0).put("schema", 2).put("wallMs", wall)
        .put("stations", JSONArray(route))
    private fun cells(ms: Long, cell: StationCell, slot: Int = 1, stamp: Long = ms) =
        event("cells", ms).put("source", JSONObject().put("slot", slot))
            .put("samples", JSONArray().put(JSONObject().put("ms", stamp).put("network", cell.network)
                .put("id", cell.id).put("tac", cell.tac).put("mcc", cell.plmn.take(3))
                .put("mnc", cell.plmn.drop(3)).put("registered", true)))
    private fun still(ms: Long) = event("accel", ms).put("samples", JSONArray().apply {
        for (i in 9 downTo 0) put(JSONArray(listOf(ms - i * 100, 0, 0, 9.8)))
    })
    private fun engine(vararg anchors: Pair<StationCell, String>) = MetroShadow(route,
        StationLibrary(listOf(StationHistory(1, anchors.toMap()))))
    private fun trip() = listOf(start(), cells(0, mobile), cells(5000, mobile), cells(10000, mobile),
        event("manual", 11000).put("station", route.first()), event("end", 12000))
    private fun lines(events: List<JSONObject>) = events.asSequence().map { it.toString() }

    @Test fun currentMarksAndAmapCannotSupplyMissingStationEvidence() {
        val local = engine(mobile to route[0])
        assertNull(local.accept(event("manual", 0).put("station", route[0])))
        assertNull(local.accept(event("amap", 4000).put("state", "arrival").put("target", route.last())))
        assertNull(local.accept(event("undo", 5000)))
        assertNull(local.accept(cells(6000, unicom)))
        assertEquals("lost", local.accept(still(26000))!!.getString("state"))
        val cold = engine()
        assertEquals(0, cold.accept(start())!!.getInt("trips"))
        for (i in 0L..5L) assertNull(cold.accept(cells(i*5000, mobile)))
    }

    @Test fun noNeighborsStaleCacheOrRepeatedTimestamp() {
        val neighbor = cells(0, mobile)
        neighbor.getJSONArray("samples").getJSONObject(0).put("registered", false)
        assertTrue(registeredCells(neighbor).isEmpty())
        assertTrue(registeredCells(cells(9000, mobile, stamp = 0)).isEmpty())
        assertTrue(registeredCells(cells(0, mobile.copy(id = Long.MAX_VALUE))).isEmpty())
        assertTrue(registeredCells(cells(0, mobile.copy(tac = Int.MAX_VALUE))).isEmpty())
        val local = engine(mobile to route[0])
        assertEquals("candidate", local.accept(cells(0, mobile))!!.getString("state"))
        for (i in 1L..7L) {
            assertNull(local.accept(cells(i*1000, mobile, stamp = 0)))
            assertNull(local.accept(still(i*1000)))
        }
    }

    @Test fun dualUsesDifferentSlotsAndTwoDistinctNetworks() {
        fun replay(slot: Int, second: StationCell): List<String> {
            val local = engine(mobile to route[1], second to route[1])
            val events = (0L..3L).flatMap { listOf(cells(it*5000, mobile), cells(it*5000, second, slot)) }
            return events.mapNotNull { local.accept(it)?.optString("basis") }.filter { it.isNotBlank() }
        }
        assertEquals(listOf("dual"), replay(2, unicom))
        assertTrue(replay(1, unicom).isEmpty())
        assertTrue(replay(2, mobile.copy(id = 40001)).isEmpty())
    }

    @Test fun weakPrefixNeedsQuietMotionAndCannotDeclareTerminal() {
        val local = engine(mobile to route[9], next to route.last())
        val observations = mutableListOf<JSONObject>()
        fun send(e: JSONObject) { local.accept(e)?.let { observations.add(it) } }
        for (i in 0L..4) send(cells(i*5000, mobile.copy(id = mobile.id + 1)))
        assertTrue(observations.none { it.optString("state") == "arrival" })
        for (i in 21L..23) send(still(i*1000))
        assertEquals("prefixMotion", observations.last().getString("basis"))
        for (i in 100L..130) {
            send(still(i*1000))
            if (i%5 == 0L) send(cells(i*1000, next.copy(id = next.id + 1)))
        }
        assertTrue(observations.none { it.optString("station") == route.last() })
        for (i in 140L..165) {
            send(still(i*1000))
            if (i%5 == 0L) send(cells(i*1000, next))
        }
        assertEquals(listOf(route[9], route.last()), observations.filter { it.optString("state") == "arrival" }
            .map { it.getString("station") })
    }

    @Test fun skipImpossibleJumpsAndDoNotRepeatOrGoBackwards() {
        val local = engine(mobile to route[2], next to route[3], unicom to route[10])
        val stations = mutableListOf<String>()
        fun feed(at: Long, cell: StationCell) {
            for (i in 0L..4) {
                val e = local.accept(cells(at + i*5000, cell))
                if (e?.optString("state") == "arrival") stations.add(e.getString("station"))
            }
        }
        feed(0, mobile)
        feed(25000, next)
        feed(60000, unicom)
        feed(100000, mobile)
        feed(170000, next)
        feed(240000, mobile)
        assertEquals(listOf(route[2], route[3]), stations)
    }

    @Test fun historyRequiresCompletedTripAndRespectsUndoAndCatchUpTaps() {
        assertThrows(IllegalArgumentException::class.java) { readStationHistory(lines(trip().dropLast(1))) }
        val samples = trip().dropLast(1)
        val undo = samples + event("undo", 11500) + event("end", 12000)
        assertTrue(readStationHistory(lines(undo)).anchors.isEmpty())
        val corrected = samples + event("manual", 11500).put("station", route[1]) + event("end", 12000)
        assertEquals(mapOf(mobile to route[1]), readStationHistory(lines(corrected)).anchors)
        val old = trip().also { it.first().put("schema", 1) }
        assertEquals(route[0], readStationHistory(lines(old)).anchors[mobile])
    }

    @Test fun repeatedCellAtTwoStopsInOneTripIsAmbiguous() {
        val data = trip().dropLast(1) + listOf(cells(100000, mobile), cells(105000, mobile), cells(110000, mobile),
            event("manual", 111000).put("station", route[1]), event("end", 115000))
        assertTrue(readStationHistory(lines(data)).anchors.isEmpty())
    }

    @Test fun stoppingAmapDoesNotStopLocalTerminalRecognition() {
        val local = engine(mobile to route[9], next to route.last(), unicom to route.last())
        for (i in 0L..4) local.accept(cells(i * 5000, mobile))
        assertNull(local.accept(event("amap", 100000).put("state", "finished").put("target", route.last())))
        val results = (0L..3).flatMap { i ->
            val ms = 190000 + i * 5000
            listOf(cells(ms, unicom, 2), cells(ms, next, 1))
        }.mapNotNull { local.accept(it) }.filter { it.optString("state") == "arrival" }
        assertEquals(route.last(), results.single().getString("station"))
        assertEquals(200000L, results.single().getLong("ms"))
    }

    @Test fun modemGapsUseTheSameLimitForHistoryAndLiveRuns() {
        fun replay(gap: Long): Pair<String?, String?> {
            val events = listOf(start(), cells(0, mobile), cells(5000, mobile, stamp = 0),
                cells(10000, mobile), event("manual", 12000).put("station", route[1]),
                cells(10000 + gap, mobile), event("end", 24000))
            val local = engine(mobile to route[1])
            val arrival = events.mapNotNull(local::accept).singleOrNull { it.optString("state") == "arrival" }
            return readStationHistory(lines(events)).anchors[mobile] to arrival?.getString("station")
        }
        assertEquals(route[1] to route[1], replay(10030))
        assertEquals(route[1] to route[1], replay(12000))
        assertEquals(null to null, replay(12001))
    }

    private fun handoverEvents(at: Long = 120000): List<JSONObject> = buildList {
        // One exact terminal fix, then a serving-cell change during a quiet-to-moving transition.
        add(cells(at, next))
        for (i in 1L..10) {
            val ms = at + i * 1000
            val batch = still(ms)
            if (i >= 6) {
                for (j in 0 until 10 step 2) batch.getJSONArray("samples").getJSONArray(j).put(3, 12.0)
            }
            add(batch)
            when (i) {
                5L -> add(cells(ms, unicom, 2))
                8L -> add(cells(ms, next.copy(id = 40001)))
                10L -> add(cells(ms, unicom, 2))
            }
        }
    }

    private fun terminalReplay(events: List<JSONObject>, previous: Int = 9): List<JSONObject> {
        val local = engine(mobile to route[previous], next to route.last())
        for (i in 0L..4) local.accept(cells(i * 5000, mobile))
        return events.mapNotNull(local::accept).filter { it.optString("state") == "arrival" }
    }

    @Test fun terminalHandoverIsDistinctAndReportedOnlyOnce() {
        val events = handoverEvents() + cells(131000, unicom, 2)
        val arrival = terminalReplay(events).single()
        assertEquals("terminalHandover", arrival.getString("basis"))
        assertEquals("quietThenMoving", arrival.getString("motion"))
        assertEquals(route.last(), arrival.getString("station"))
        assertEquals(130000L, arrival.getLong("ms"))
        val comparison = StationComparison()
        comparison.observe(start())
        comparison.observe(engine().accept(start())!!)
        comparison.observe(arrival)
        assertTrue(comparison.lines().first().startsWith("M3.1"))
        assertTrue(comparison.lines().last().contains("换区估计"))
    }

    @Test fun handoverNeedsExactRecentFixPenultimateAndMotion() {
        val events = handoverEvents()
        assertTrue(terminalReplay(events, previous = 8).isEmpty())
        assertTrue(terminalReplay(handoverEvents(80000)).isEmpty())
        assertTrue(terminalReplay(listOf(cells(120000, next.copy(id = next.id + 1))) + events.drop(1)).isEmpty())
        assertTrue(terminalReplay(listOf(cells(117000, next)) + events.drop(1)).isEmpty())
        assertTrue(terminalReplay(events.map { if (it.getString("type") == "accel") still(it.getLong("ms")) else it }).isEmpty())
        assertTrue(terminalReplay(events.filterNot { it.getString("type") == "accel" }).isEmpty())
    }

    @Test fun handoverRejectsCacheSameNetworkMissingSwitchAndConflicts() {
        val events = handoverEvents()
        assertTrue(terminalReplay(events.dropLast(1) + cells(130000, unicom, 2, stamp = 125000)).isEmpty())
        assertTrue(terminalReplay(events.filterNot { it.getString("type") == "cells" && it.getLong("ms") == 128000L }).isEmpty())
        assertTrue(terminalReplay(events.dropLast(1) + cells(130000, mobile) + events.last()).isEmpty())
        val sameNetwork = events.map {
            if (it.optJSONObject("source")?.optInt("slot") == 2)
                cells(it.getLong("ms"), unicom.copy(plmn = next.plmn), 2) else it
        }
        assertTrue(terminalReplay(sameNetwork).isEmpty())
    }

    @Test fun ambiguousCellsAreNotStationLabels() {
        val lib = StationLibrary(listOf(StationHistory(1, mapOf(mobile to route[0])),
            StationHistory(2, mapOf(mobile to route[1]))))
        assertNull(lib.exact(mobile))
        assertNull(lib.similar(mobile))
    }

    @Test fun importedHistoryIsDeduplicatedAndExcludesActiveSession() {
        val dir = folder.newFolder()
        val text = lines(trip()).joinToString("\n")
        assertTrue(importHistory(dir, text.byteInputStream()))
        assertFalse(importHistory(dir, text.byteInputStream()))
        assertThrows(Exception::class.java) { importHistory(dir, "broken".byteInputStream()) }
        val only = dir.listFiles()!!.single()
        assertEquals(0, StationLibrary.load(dir, only).tripCount)
        val current = File(dir, "2-local.jsonl")
        val writer = ShadowRecorder(current, route)
        assertEquals(1, writer.append(start(2))!!.getInt("trips"))
        for (i in 0L..4) writer.append(cells(i*5000, mobile))
        writer.append(event("manual", 22000).put("station", route.first()))
        writer.append(event("end", 23000))
        val summary = current.useLines { journalSummary(it) }
        assertTrue(summary.contains("体育西路 · 本地早 2 秒 · 高德—"))
        assertTrue(summary.contains("已结束"))
    }

    @Test fun delayedLocalEstimateIsComparedWithFinalMarkAfterUndo() {
        val dest = route.last()
        val data = listOf(start(), event("localStart", 0).put("stations", 8).put("trips", 2),
            event("amap", 10000).put("state", "4").put("station", dest),
            event("amap", 15000).put("state", "arrival").put("target", dest),
            event("amap", 16000).put("state", "finished").put("target", dest),
            event("local", 20000).put("state", "candidate").put("station", dest),
            event("manual", 21000).put("station", dest), event("undo", 22000).put("station", dest),
            event("manual", 108000).put("station", dest),
            event("local", 111000).put("state", "arrival").put("station", dest))
        assertTrue(journalSummary(lines(data)).contains("龙归 · 本地晚 3 秒 · 高德早 93 秒"))
    }
}
