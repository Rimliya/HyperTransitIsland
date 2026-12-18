package io.github.amadeusssssss.hypertransit

import org.json.JSONObject
import java.io.File

// A 5 s poll may return the previous modem timestamp. Allow one missed refresh plus jitter.
internal const val RADIO_GAP_MS = 12_000L

internal data class StationCell(val plmn: String, val network: String, val tac: Int, val id: Long) {
    // An NR prefix is only a heuristic. Operators can allocate different gNB bit lengths.
    fun prefix() = if (network == "NR") copy(id = id ushr 8) else null
}

internal data class CellObservation(val cell: StationCell, val ms: Long)

// Use the actual registered PLMN, including shared networks, never the requested SIM's operator.
internal fun registeredCells(event: JSONObject): List<CellObservation> {
    val rows = event.optJSONArray("samples") ?: return emptyList()
    val now = event.getLong("ms")
    return buildList {
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            val ms = row.optLong("ms", -1)
            if (!row.optBoolean("registered") || ms < 0 || now - ms !in 0..8_000L) continue
            val mcc = row.optString("mcc")
            val mnc = row.optString("mnc")
            val rat = row.optString("network")
            val id = row.optLong("id", -1)
            val tac = row.optInt("tac", -1)
            val limit = when (rat) {
                "NR" -> 1L shl 36
                "LTE" -> 1L shl 28
                else -> continue
            }
            if (mcc.length != 3 || mnc.length !in 1..3 || id !in 1 until limit || tac !in 0..0xffffff) continue
            add(CellObservation(StationCell(mcc + mnc.padStart(2, '0'), rat, tac, id), ms))
        }
    }
}

internal data class StationHistory(val wallMs: Long, val anchors: Map<StationCell, String>)

// Only completed trips are eligible. The current trip never contributes labels to its own estimates.
internal fun readStationHistory(lines: Sequence<String>): StationHistory {
    val labels = mutableListOf<Pair<String, Long>>()
    val observations = mutableMapOf<StationCell, MutableSet<Long>>()
    var stations = emptyList<String>()
    var wall = 0L
    var ended = false
    for (line in lines) {
        // The recorder always writes type first. Skip large motion batches when indexing history.
        if (line.startsWith("{\"type\":\"accel\"")) continue
        val event = JSONObject(line)
        require(!ended)
        when (event.getString("type")) {
            "start" -> {
                require(stations.isEmpty() && event.getInt("schema") in 1..3)
                wall = event.getLong("wallMs")
                val names = event.getJSONArray("stations")
                stations = List(names.length()) { names.getString(it) }
                require(stations == lineThree || stations == lineThree.reversed())
            }
            "manual" -> {
                val name = event.getString("station")
                require(stations.indexOf(name) > (labels.lastOrNull()?.let { stations.indexOf(it.first) } ?: -1))
                labels.add(name to event.getLong("ms"))
            }
            "undo" -> labels.removeLastOrNull()
            "cells" -> for ((cell, ms) in registeredCells(event)) {
                observations.getOrPut(cell) { mutableSetOf() }.add(ms)
            }
            "end" -> ended = true
        }
    }
    require(ended && wall > 0)
    val anchors = mutableMapOf<StationCell, String>()
    val ambiguous = mutableSetOf<StationCell>()
    for ((i, label) in labels.withIndex()) {
        val (name, at) = label
        // A quick catch-up tap for a missed stop belongs to neither the tunnel nor the next station.
        if (i < labels.lastIndex && labels[i + 1].second - at < 45_000) continue
        for ((cell, samples) in observations) {
            val near = samples.filter { it in (at - 40_000)..(at + 16_000) }.sorted()
            if (near.size < 3 || near.last() - near.first() < 7_000) continue
            if (near.first() !in (at - 17_000)..at || near.none { it in (at - 5000)..(at + 5000) }) continue
            if (near.zipWithNext().any { (a, b) -> b - a > RADIO_GAP_MS }) continue
            if (anchors.put(cell, name) != null) ambiguous.add(cell)
        }
    }
    return StationHistory(wall, anchors - ambiguous)
}

internal class StationLibrary(histories: List<StationHistory>) {
    private val trips = histories.filter { it.anchors.isNotEmpty() }.distinctBy { it.wallMs }
    private val entries = trips.flatMap { it.anchors.entries }
    private fun index(prefix: Boolean) = entries.groupBy { if (prefix) it.key.prefix() else it.key }
        .mapValues { (_, matches) -> matches.map { it.value }.distinct().singleOrNull() }
    private val exact = index(false)
    private val prefixes = index(true)
    val tripCount = trips.size
    val stationCount = exact.values.filterNotNull().distinct().size
    fun exact(cell: StationCell) = exact[cell]
    fun similar(cell: StationCell) = cell.prefix()?.let { prefixes[it] }

    companion object {
        fun load(dir: File, current: File): StationLibrary {
            val files = dir.listFiles().orEmpty().filter { it != current && it.extension == "jsonl" }
                .sortedByDescending { it.name }.take(20)
            return StationLibrary(files.mapNotNull { file ->
                runCatching { file.useLines { readStationHistory(it) } }.getOrNull()
            })
        }
    }
}
