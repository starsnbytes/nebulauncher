package dev.nebulauncher.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class RegridCellsTest {
    private fun app(key: String) = Shortcut(key, 1, key)

    private fun widget(
        key: String,
        minWidth: Int = 1,
    ) = WidgetItem(WidgetSpec(File("$key.owl"), key, 1, 0, null, minSize = minWidth to 1))

    private fun regrid(
        cells: Map<String, Cell>,
        pages: List<List<HomeItem>>,
        rows: Int?,
    ) = regridCells(cells, 6, 4, { key -> pages.flatten().first { it.key == key }.minSize.first }, pages, rows)

    @Test fun anAppBelowTheNewBottomMovesUpIntoTheLastRow() {
        assertEquals(Cell(0, 4, 1, 1), regrid(mapOf("a" to Cell(0, 7, 1, 1)), listOf(listOf(app("a"))), rows = 5)["a"])
    }

    @Test fun aWidgetMovesUpOnlyAsFarAsItsHeightNeeds() {
        val w = widget("w", minWidth = 2)
        assertEquals(Cell(0, 3, 2, 3), regrid(mapOf(w.key to Cell(0, 5, 3, 3)), listOf(listOf(w)), rows = 6)[w.key])
    }

    @Test fun whatAlreadyFitsKeepsItsSpotAndWhatMovedUpOntoItLosesItsCell() {
        val pages = listOf(listOf(app("raised"), app("kept")))
        val out = regrid(mapOf("raised" to Cell(0, 9, 1, 1), "kept" to Cell(0, 4, 1, 1)), pages, rows = 5)
        assertEquals(Cell(0, 4, 1, 1), out["kept"])
        assertNull(out["raised"])
    }

    @Test fun withoutAMeasuredGridRowsStayPut() {
        assertEquals(Cell(0, 7, 1, 1), regrid(mapOf("a" to Cell(0, 7, 1, 1)), listOf(listOf(app("a"))), rows = null)["a"])
    }

    @Test fun cellsOnOtherScreensOnlyRescale() {
        assertEquals(Cell(2, 7, 2, 1), regridCells(mapOf("a" to Cell(3, 7, 3, 1)), 6, 4, { 1 })["a"])
    }
}
