package dev.nebulauncher.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RegridRowsTest {
    private val pad = GridPad(0, 0, 0, 0)

    @Test fun anUntouchedPortraitPageGivesTheRowsForFewerColumns() {
        val grid = Grid(1000, 2000, 0, pad, cols = 5)
        assertEquals(grid.rowsFor(4), grid.regridRows(multiWindow = false)!!(4))
    }

    @Test fun aTurnedPageGivesNoRowsSoNothingIsRaised() {
        assertNull(Grid(2000, 1000, 0, pad, cols = 5, turned = true, portraitRows = 10).regridRows(multiWindow = false))
    }

    @Test fun aSplitScreenWindowGivesNoRowsSoNothingIsRaised() {
        assertNull(Grid(1000, 900, 0, pad, cols = 5).regridRows(multiWindow = true))
    }
}
