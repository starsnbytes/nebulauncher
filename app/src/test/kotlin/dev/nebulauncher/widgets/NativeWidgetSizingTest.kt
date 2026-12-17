package dev.nebulauncher.widgets

import android.appwidget.AppWidgetProviderInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class NativeWidgetSizingTest {
    @Test fun targetCellCountsWinAndAreClampedToTheGrid() {
        val size =
            nativeWidgetCellSize(
                columns = 5,
                cellWidthPx = 100f,
                cellHeightPx = 100f,
                gapPx = 10f,
                minWidthPx = 80,
                minHeightPx = 80,
                minResizeWidthPx = 80,
                minResizeHeightPx = 80,
                maxResizeWidthPx = 360,
                maxResizeHeightPx = 250,
                targetCellWidth = 4,
                targetCellHeight = 2,
                resizeMode = AppWidgetProviderInfo.RESIZE_BOTH,
            )
        assertEquals(1 to 1, size.minimum)
        assertEquals(4 to 2, size.target)
        assertEquals(4 to 3, size.maximum)
    }

    @Test fun countsCellsFromTheActualGridGeometry() {
        val size =
            nativeWidgetCellSize(
                columns = 6,
                cellWidthPx = 120f,
                cellHeightPx = 90f,
                gapPx = 12f,
                minWidthPx = 250,
                minHeightPx = 170,
                minResizeWidthPx = 0,
                minResizeHeightPx = 0,
                maxResizeWidthPx = 0,
                maxResizeHeightPx = 0,
                targetCellWidth = null,
                targetCellHeight = null,
                resizeMode = AppWidgetProviderInfo.RESIZE_BOTH,
            )
        assertEquals(3 to 3, size.target)
        assertEquals(3 to 3, size.minimum)
        assertEquals(6 to Int.MAX_VALUE, size.maximum)
    }

    @Test fun withoutMeasuredGeometryItFallsBackToTwoCells() {
        val size =
            nativeWidgetCellSize(
                columns = 4,
                cellWidthPx = null,
                cellHeightPx = null,
                gapPx = null,
                minWidthPx = 250,
                minHeightPx = 170,
                minResizeWidthPx = 0,
                minResizeHeightPx = 0,
                maxResizeWidthPx = 0,
                maxResizeHeightPx = 0,
                targetCellWidth = 3,
                targetCellHeight = null,
                resizeMode = AppWidgetProviderInfo.RESIZE_HORIZONTAL,
            )
        assertEquals(1 to 1, size.minimum)
        assertEquals(3 to 2, size.target)
        assertEquals(4 to Int.MAX_VALUE, size.maximum)
    }

    @Test fun resizeModeAllowsOnlyItsDirections() {
        val diagonal = ResizeEdges(left = true, right = true, top = true, bottom = true)
        assertEquals(ResizeEdges(false, false, false, false), allowedResizeEdges(diagonal, AppWidgetProviderInfo.RESIZE_NONE))
        assertEquals(ResizeEdges(true, true, false, false), allowedResizeEdges(diagonal, AppWidgetProviderInfo.RESIZE_HORIZONTAL))
        assertEquals(ResizeEdges(false, false, true, true), allowedResizeEdges(diagonal, AppWidgetProviderInfo.RESIZE_VERTICAL))
        assertEquals(diagonal, allowedResizeEdges(diagonal, AppWidgetProviderInfo.RESIZE_BOTH))
    }

    @Test fun resizingKeepsTheOppositeEdgeAndClampsToLimits() {
        val original = Cell(1, 1, 2, 2)
        val again = clampResize(original, Cell(0, 0, 2, 2), 2 to 2, 4 to 3, 6)
        assertEquals(Cell(1, 1, 2, 2), again)
        val larger = clampResize(original, Cell(0, 0, 9, 9), 2 to 2, 4 to 3, 6)
        assertEquals(Cell(0, 0, 4, 3), larger)
    }
}
