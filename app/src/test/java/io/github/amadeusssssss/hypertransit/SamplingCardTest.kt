package io.github.amadeusssssss.hypertransit

import io.github.amadeusssssss.hypertransit.SamplingCard.Button
import org.junit.Assert.*
import org.junit.Test

class SamplingCardTest {
    private fun SamplingTrip.snapshot() = Recording("trip", stations, next, revision)

    @Test fun capsuleAndLockScreenFollowManualLabelsInBothDirections() {
        for (reverse in listOf(false, true)) {
            val trip = SamplingTrip(reverse, 0)
            for ((i, station) in trip.stations.withIndex()) {
                val state = trip.snapshot()
                val card = SamplingCard(state)
                val param = card.template()
                val pill = param.getJSONObject("param_island").getJSONObject("bigIslandArea")
                assertEquals("待标记", pill.getJSONObject("imageTextInfoLeft").getJSONObject("textInfo").getString("title"))
                assertEquals(station, pill.getJSONObject("imageTextInfoRight").getJSONObject("textInfo").getString("title"))
                assertEquals("待标记 · $station", param.getJSONObject("baseInfo").getString("title"))
                val actions = param.getJSONArray("actions")
                assertEquals(if (i == 0) 1 else 2, actions.length())
                assertEquals(Button.MARK.key, actions.getJSONObject(0).getString("action"))
                if (i > 0) assertEquals(Button.UNDO.key, actions.getJSONObject(1).getString("action"))
                assertEquals(station, trip.mark(state.next, state.revision)!!.getString("station"))
                assertNull(trip.mark(state.next, state.revision))
            }
        }
    }

    @Test fun closingAmapAtLinhexiCannotAdvanceTheSamplingCard() {
        val trip = SamplingTrip(false, 0)
        trip.mark(8, 0)
        for (hint in listOf("报到 体育西路", "导航报到终点", "导航已关闭")) {
            val card = SamplingCard(trip.snapshot().copy(amap = hint))
            assertEquals("待标记 · 林和西", card.title)
            assertEquals("广州东站", card.previous)
        }
        trip.mark(9, 1)
        assertEquals("待标记 · 体育西路", SamplingCard(trip.snapshot()).title)
        trip.undo()
        assertEquals("待标记 · 林和西", SamplingCard(trip.snapshot()).title)
    }

    @Test fun terminalAllowsCorrectionAndRejectsOldConfirmationAfterUndo() {
        val trip = SamplingTrip(true, 0)
        trip.mark(9, 0)
        val before = trip.snapshot()
        assertEquals("嘉禾望岗", SamplingCard(before).previous)
        trip.mark(before.next, before.revision)
        val terminal = SamplingCard(trip.snapshot())
        assertEquals("已标终点 · 龙归", terminal.title)
        assertNull(terminal.pending)
        assertEquals(listOf(Button.UNDO), terminal.buttons)
        assertEquals(Button.UNDO.key, terminal.template().getJSONArray("actions").getJSONObject(0).getString("action"))
        trip.undo()
        assertNull(trip.mark(before.next, before.revision))
        assertEquals("待标记 · 龙归", SamplingCard(trip.snapshot()).title)
        trip.undo()
        assertEquals("待标记 · 体育西路", SamplingCard(trip.snapshot()).title)
    }
}
