package com.metrostart.launcher

import kotlin.math.roundToInt

/** Use the board's pixel grid even before a new widget has been bound or measured. */
internal class GridMetrics(width: Int) {
    val margin = (width * (10f / 390f)).roundToInt()
    val gap = (width * (7f / 390f)).roundToInt()
    val step = maxOf(1f, (width - 2 * margin + gap) / TileGrid.COLUMNS.toFloat())

    fun extent(start: Int, cells: Int): Int =
        ((start + cells) * step).roundToInt() - (start * step).roundToInt() - gap

    /** minWidth/Height are already pixels in AppWidgetProviderInfo. A Metro cell
     * can be substantially smaller than the provider's assumed launcher cell. */
    fun widgetSize(minWidth: Int, minHeight: Int, padX: Int, padY: Int,
                   targetCols: Int, targetRows: Int): String {
        fun span(min: Int, padding: Int, target: Int, limit: Int, fallback: Int): Int {
            if (min <= 0 && target <= 0) return fallback
            // Round inwards so the last pixel can't disappear at a different grid offset.
            return (target.coerceIn(1,limit)..limit).firstOrNull {
                (it * step).toInt() - gap - padding >= min
            } ?: limit
        }
        return TileGrid.sizeCode(span(minWidth, padX, targetCols, TileGrid.COLUMNS, 4),
            span(minHeight, padY, targetRows, TileGrid.MAX_ROWS, 2))
    }
}
