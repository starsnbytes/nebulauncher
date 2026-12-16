package dev.nebulauncher.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test

class BarClearanceTest {
    private val gap = 6
    private val edge = 10
    private val frame = 48
    private val bar = frame + gap + edge
    private val strip = 56

    private fun gridPad(
        shown: Boolean,
        top: Boolean,
        recent: Boolean,
    ): Pair<Int, Int> {
        val (above, below) = barClearance(bar, gap, edge, shown, top, recent)
        return above + edge to below + (if (recent) strip else 0) + gap
    }

    @Test fun bottomBarAsBefore() {
        assertEquals(0 to bar, barClearance(bar, gap, edge, shown = true, top = false, strip = true))
        assertEquals(0 to bar, barClearance(bar, gap, edge, shown = true, top = false, strip = false))
    }

    @Test fun topBarKeepsTheGridAsFarFromItAsTheBottomOne() {
        val (bottomTop, bottomBottom) = gridPad(shown = true, top = false, recent = false)
        val (topTop, topBottom) = gridPad(shown = true, top = true, recent = false)
        assertEquals(edge, bottomTop)
        assertEquals(bottomBottom, topTop)
        assertEquals(edge, topBottom)
    }

    @Test fun withoutABarBelowTheStripSitsAnEdgeAboveTheBottom() {
        assertEquals(edge + strip + gap, gridPad(shown = true, top = true, recent = true).second)
        assertEquals(edge + strip + gap, gridPad(shown = false, top = false, recent = true).second)
    }

    @Test fun hiddenBarGivesHomeTheRoom() {
        assertEquals(edge to edge, gridPad(shown = false, top = false, recent = false))
        assertEquals(edge to edge, gridPad(shown = false, top = true, recent = false))
    }
}
