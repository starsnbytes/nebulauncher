package dev.nebulauncher.widgets

import android.appwidget.AppWidgetProviderInfo
import kotlin.math.ceil

data class NativeWidgetCellSize(
    val minimum: Pair<Int, Int>,
    val target: Pair<Int, Int>,
    val maximum: Pair<Int, Int>,
    val resizeMode: Int,
)

internal fun nativeWidgetCellSize(
    columns: Int,
    cellWidthPx: Float?,
    cellHeightPx: Float?,
    gapPx: Float?,
    minWidthPx: Int,
    minHeightPx: Int,
    minResizeWidthPx: Int,
    minResizeHeightPx: Int,
    maxResizeWidthPx: Int,
    maxResizeHeightPx: Int,
    targetCellWidth: Int?,
    targetCellHeight: Int?,
    resizeMode: Int,
): NativeWidgetCellSize {
    val width = cellWidthPx?.takeIf { it > 0f }
    val height = cellHeightPx?.takeIf { it > 0f }
    if (width == null || height == null) {
        val target =
            (targetCellWidth?.takeIf { it > 0 } ?: 2).coerceIn(1, columns) to
                (targetCellHeight?.takeIf { it > 0 } ?: 2).coerceAtLeast(1)
        return NativeWidgetCellSize(1 to 1, target, columns to Int.MAX_VALUE, resizeMode)
    }
    val gap = gapPx?.takeIf { it >= 0f } ?: 0f
    fun widthCells(px: Int) = if (px <= 0) 1 else ceil((px + gap) / width).toInt().coerceIn(1, columns)
    fun heightCells(px: Int) = if (px <= 0) 1 else ceil((px + gap) / height).toInt().coerceAtLeast(1)
    val minimum =
        widthCells(if (minResizeWidthPx > 0) minResizeWidthPx else minWidthPx) to
            heightCells(if (minResizeHeightPx > 0) minResizeHeightPx else minHeightPx)
    val maximum =
        (if (maxResizeWidthPx > 0) widthCells(maxResizeWidthPx) else columns)
            .coerceAtLeast(minimum.first).coerceAtMost(columns) to
            (if (maxResizeHeightPx > 0) heightCells(maxResizeHeightPx) else Int.MAX_VALUE)
                .coerceAtLeast(minimum.second)
    val target =
        (targetCellWidth?.takeIf { it > 0 } ?: widthCells(minWidthPx)).coerceIn(minimum.first, maximum.first) to
            (targetCellHeight?.takeIf { it > 0 } ?: heightCells(minHeightPx)).coerceIn(minimum.second, maximum.second)
    return NativeWidgetCellSize(minimum, target, maximum, resizeMode)
}

data class ResizeEdges(
    val left: Boolean,
    val right: Boolean,
    val top: Boolean,
    val bottom: Boolean,
) {
    val any get() = left || right || top || bottom
}

internal fun allowedResizeDimensions(resizeMode: Int): Pair<Boolean, Boolean> =
    ((resizeMode and AppWidgetProviderInfo.RESIZE_HORIZONTAL) != 0) to
        ((resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL) != 0)

internal fun allowedResizeEdges(
    edges: ResizeEdges,
    resizeMode: Int,
): ResizeEdges {
    val (width, height) = allowedResizeDimensions(resizeMode)
    return ResizeEdges(edges.left && width, edges.right && width, edges.top && height, edges.bottom && height)
}

internal fun clampResize(
    original: Cell,
    requested: Cell,
    minimum: Pair<Int, Int>,
    maximum: Pair<Int, Int>?,
    columns: Int,
): Cell {
    val minWidth = minimum.first.coerceIn(1, columns)
    val minHeight = minimum.second.coerceAtLeast(1)
    val maxWidth = (maximum?.first ?: columns).coerceIn(minWidth, columns)
    val maxHeight = maximum?.second?.coerceAtLeast(minHeight) ?: Int.MAX_VALUE
    val width = requested.w.coerceIn(minWidth, maxWidth)
    val height = requested.h.coerceIn(minHeight, maxHeight)
    val x = if (requested.x != original.x) original.right - width else original.x
    val y = if (requested.y != original.y) original.bottom - height else original.y
    return Cell(x.coerceIn(0, columns - width), y.coerceAtLeast(0), width, height)
}

internal fun clampCellSize(
    cell: Cell,
    minimum: Pair<Int, Int>,
    maximum: Pair<Int, Int>?,
    columns: Int,
): Cell {
    val minWidth = minimum.first.coerceIn(1, columns)
    val minHeight = minimum.second.coerceAtLeast(1)
    val maxWidth = (maximum?.first ?: columns).coerceIn(minWidth, columns)
    val maxHeight = maximum?.second?.coerceAtLeast(minHeight) ?: Int.MAX_VALUE
    val width = cell.w.coerceIn(minWidth, maxWidth)
    val height = cell.h.coerceIn(minHeight, maxHeight)
    return cell.copy(x = cell.x.coerceIn(0, columns - width), y = cell.y.coerceAtLeast(0), w = width, h = height)
}
