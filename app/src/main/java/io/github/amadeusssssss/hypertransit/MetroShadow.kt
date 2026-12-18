package io.github.amadeusssssss.hypertransit

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.sqrt

// Magnitude is independent of device orientation. Quiet seconds support a stop but cannot name it.
private class MotionWindow {
    private val windows = ArrayDeque<Pair<Long, Boolean>>()
    fun add(rows: JSONArray) {
        var sum = 0.0
        var squares = 0.0
        if (rows.length() < 5) return
        for (i in 0 until rows.length()) {
            val row = rows.getJSONArray(i)
            val x = row.getDouble(1)
            val y = row.getDouble(2)
            val z = row.getDouble(3)
            val norm = sqrt(x * x + y * y + z * z)
            sum += norm
            squares += norm * norm
        }
        val end = rows.getJSONArray(rows.length() - 1).getLong(0)
        if (end - rows.getJSONArray(0).getLong(0) !in 500L..2000L) return
        val mean = sum / rows.length()
        windows.addLast(end to (squares / rows.length() - mean * mean < 0.21 * 0.21))
        while (windows.size > 12) windows.removeFirst()
    }

    // Movement alone cannot identify a stop. Require quiet windows followed by fresh motion.
    fun quietThenMoving(since: Long, now: Long): Boolean {
        val recent = windows.filter { it.first in since..now }
        if (recent.size < 6 || now - recent.last().first > 2_000) return false
        return recent.dropLast(3).count { it.second } >= 3 && recent.takeLast(3).none { it.second }
    }

    fun state(now: Long): String {
        val recent = windows.filter { now - it.first in 0..9000L }
        return when {
            recent.size < 3 -> "unknown"
            recent.count { it.second } >= 2 -> "quiet"
            else -> "moving"
        }
    }
}

internal class MetroShadow(private val stations: List<String>, private val library: StationLibrary) {
    private data class Run(val first: Long, val last: Long, val count: Int)
    private data class Signal(val cell: StationCell, val slot: Int)
    private val runs = mutableMapOf<Signal, Run>()
    private val motion = MotionWindow()
    private var lastIndex = -1
    private var lastArrival = 0L
    private var lastRadio = -1L
    private var previous = "search" to ""

    // No navigation hints, live taps, notification or reminder APIs participate in inference.
    fun accept(event: JSONObject): JSONObject? {
        val ms = event.getLong("ms")
        when (event.getString("type")) {
            "start" -> return JSONObject().put("type", "localStart").put("ms", ms).put("version", 2)
                .put("trips", library.tripCount).put("stations", library.stationCount)
            "accel" -> motion.add(event.getJSONArray("samples"))
            "cells" -> for ((cell, time) in registeredCells(event)) {
                val signal = Signal(cell, event.optJSONObject("source")?.optInt("slot") ?: 0)
                val old = runs[signal]
                if (old != null && time <= old.last) continue
                lastRadio = maxOf(lastRadio, time)
                runs[signal] = if (old == null || time - old.last > RADIO_GAP_MS) Run(time, time, 1)
                    else Run(old.first, time, old.count + 1)
            }
            else -> return null
        }
        if (library.stationCount == 0) return null
        runs.entries.removeAll { ms - it.value.last > RADIO_GAP_MS }
        val last = stations.getOrNull(lastIndex).orEmpty()
        if (ms - lastRadio > 18_000) return change(ms, "lost", last)
        // Nearby sectors can share the destination prefix for minutes in the tunnel.
        val hits = runs.entries.groupBy { (signal, _) ->
            val cell = signal.cell
            library.exact(cell) ?: library.similar(cell)?.takeUnless { it == stations.last() }
        }.filterKeys { it != null && stations.indexOf(it) >= lastIndex }
        if (last in hits) {
            return if (previous.first == "arrival") null else change(ms, "near", last)
        }
        fun noMatch() = change(ms, when (lastIndex) {
            -1 -> "search"
            stations.lastIndex -> "terminal"
            else -> "between"
        }, last)
        val name = hits.keys.singleOrNull()
        if (name == null) {
            if (hits.size > 1) return change(ms, "conflict", last)
            return noMatch()
        }
        val index = stations.indexOf(name)
        val step = index - lastIndex
        if (lastIndex >= 0 && ms - lastArrival < step * 45_000L) return noMatch()
        if (index == stations.lastIndex && lastIndex < index - 2) return noMatch()
        val stable = hits.getValue(name).filter { (_, run) ->
            run.count >= 3 && run.last - run.first >= 8_000 && ms - run.last <= 5500
        }
        val exact = stable.filter { library.exact(it.key.cell) == name }
        val dual = exact.map { it.key.slot }.filter { it > 0 }.distinct().size >= 2 &&
            exact.map { it.key.cell.plmn }.distinct().size >= 2
        // After a large gap only an exact station can re-establish progress.
        if (lastIndex >= 0 && step > 2 && exact.isEmpty()) return noMatch()
        val movement = motion.state(ms)
        val evidence = when {
            dual -> "dual"
            exact.isNotEmpty() && movement == "quiet" -> "cellMotion"
            index == stations.lastIndex && step == 1 && terminalHandover(ms) -> "terminalHandover"
            exact.any { it.value.last - it.value.first >= 18_000 } && index != stations.lastIndex -> "persistent"
            stable.any { it.value.last - it.value.first >= 13_000 } && movement == "quiet" &&
                index != stations.lastIndex -> "prefixMotion"
            else -> return change(ms, "candidate", name)
        }
        lastIndex = index
        lastArrival = ms
        val arrivalMotion = if (evidence == "terminalHandover") "quietThenMoving" else movement
        return change(ms, "arrival", name, arrivalMotion)?.put("basis", evidence)
    }

    // A platform cell may disappear after a single update. Only the exact match names the stop.
    // The same SIM must change cell and a different network must start a fresh, sustained run.
    private fun terminalHandover(ms: Long): Boolean {
        val terminal = stations.last()
        if (runs.keys.any { signal ->
                val station = library.exact(signal.cell) ?: library.similar(signal.cell)
                station != null && station != terminal
            }) return false

        return runs.any { (anchor, hit) ->
            val at = hit.last
            if (anchor.slot <= 0 || library.exact(anchor.cell) != terminal ||
                at - lastArrival < 90_000 || ms - at < 8_000 || !motion.quietThenMoving(at, ms)
            ) return@any false

            val fresh = runs.filterValues { it.first > at && ms - it.last <= 5_500 }
            fresh.keys.any { it.slot == anchor.slot && it.cell.plmn == anchor.cell.plmn &&
                it.cell.network == anchor.cell.network && it.cell.tac == anchor.cell.tac } &&
                fresh.any { (signal, run) ->
                    signal.slot > 0 && signal.slot != anchor.slot && signal.cell.plmn != anchor.cell.plmn &&
                        run.count >= 2 && run.last - run.first >= 4_000
                }
        }
    }

    private fun change(ms: Long, state: String, station: String, movement: String? = null): JSONObject? {
        val next = state to station
        if (next == previous) return null
        previous = next
        return JSONObject().put("type", "local").put("state", state).put("station", station)
            .put("ms", ms).put("motion", movement ?: motion.state(ms))
    }
}
