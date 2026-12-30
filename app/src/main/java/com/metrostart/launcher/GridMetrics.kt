package com.metrostart.launcher

import kotlin.math.roundToInt

// Measured inside the detail margins. Controls need more room than tile names.
internal object SettingsColumns {
    const val GAP_DP = 36
    fun fits(widthDp: Int, fontScale: Float, tiles: Boolean): Boolean {
        val minimum = if (tiles) 264 else 320
        return widthDp >= GAP_DP + 2 * minimum * fontScale.coerceAtLeast(1f)
    }
}

/** Pick lanes once per window configuration. Insets or a keyboard may change
 * the measured cell size, but must not reshuffle the saved coordinates. */
internal class BoardFormat(smallestDp: Int, widthDp: Int, heightDp: Int, landscape: Boolean,
                           private val compactWide: Boolean = false) {
    companion object {
        private const val TABLET_DP = 600
        private const val MARGIN_DP = 16
        private const val GAP_DP = 8
        private const val CELL_DP = 58

        // A fold can change the display, density and configuration in different frames.
        // Use a single current window for the breakpoint and axis. A taskbar can make a
        // portrait inner screen's content wider than tall, or leave <600dp usable.
        fun window(width: Int, height: Int, density: Float, insetX: Int, insetY: Int,
                   compactWide: Boolean = false): BoardFormat? {
            if (width <= insetX || height <= insetY || density <= 0f) return null
            return BoardFormat((minOf(width, height) / density).toInt(),
                ((width - insetX) / density).toInt(), ((height - insetY) / density).toInt(),
                width > height, compactWide)
        }
    }
    // The smallest-width qualifier can lag the new window on unfold.
    val tablet = smallestDp >= TABLET_DP || minOf(widthDp, heightDp) >= TABLET_DP
    // A portrait request from the cover screen can letterbox the activity on
    // unfold. Use the full display only to release the lock, never to size tiles.
    fun allowRotation(displayShortDp: Int, multiWindow: Boolean) =
        tablet || compactWide || multiWindow || displayShortDp >= TABLET_DP
    val horizontal = (tablet || compactWide) && landscape
    // Leave room for both columns even on nearly square tablet windows.
    fun settingsMenuDp(widthDp: Int) = if (tablet && horizontal) (widthDp * .3f).roundToInt().coerceIn(236, 344) else 0
    val footerDp = if (horizontal) 60 else 0
    private val crossDp = if (horizontal) heightDp - footerDp else widthDp
    val lanes = if (tablet) {
        val usable = crossDp - 2 * MARGIN_DP + GAP_DP
        (usable.toFloat() / (CELL_DP + GAP_DP)).roundToInt().coerceIn(TileGrid.COLUMNS, Long.SIZE_BITS)
    } else TileGrid.COLUMNS
    val layout = when {
        horizontal -> BoardLayout.LANDSCAPE
        lanes > TileGrid.COLUMNS -> BoardLayout.WIDE
        else -> BoardLayout.PHONE
    }

    fun metrics(width: Int, height: Int, density: Float, reserveFooter: Boolean = true): GridMetrics {
        if (!tablet && !horizontal) return GridMetrics(width)
        // Keep the lane count and pinned coordinates stable in both modes.
        val inset = if (reserveFooter) (footerDp * density).roundToInt() else 0
        val cross = if (horizontal) height - inset else width
        if (!tablet) return GridMetrics(cross, lanes, (6 * density).roundToInt(), (4 * density).roundToInt())
        return GridMetrics(cross, lanes, (MARGIN_DP * density).roundToInt(), (GAP_DP * density).roundToInt())
    }
}

/** A foldable's two portrait grids scroll in the same direction but need
 * different placements. Keep the original keys for six columns and landscape. */
internal enum class BoardLayout(val key: String, val offsetKey: String) {
    PHONE("layout", "boardOffset"),
    WIDE("layoutWide", "boardOffsetWide"),
    LANDSCAPE("layoutLandscape", "boardOffsetLandscape");

    /** On first use, pack the same pins in reading order on the new grid.
     * An existing layout, including deliberate gaps, always wins. */
    fun initial(saved: Map<BoardLayout, List<Tile>>): List<Tile>? = saved[this]
        ?: entries.firstNotNullOfOrNull { saved[it] }?.withPlacements(emptyList())
}

/** Older versions wrote either portrait grid to "layout". A tile spanning
 * the sixth column boundary is enough to identify an existing wide layout. */
internal fun List<Tile>.usesWideColumns() = any { it.x >= 0 && it.x + it.cols > TileGrid.COLUMNS }

/** Update shared pins and group contents, keeping the other layout's
 * sizes, visual order and gaps. New pins have no coordinates on that board. */
internal fun List<Tile>.withPlacements(saved: List<Tile>): List<Tile> {
    val current = associateByTo(linkedMapOf()) { it.id }
    val placed = saved.mapNotNull { old ->
        current.remove(old.id)?.copy(size = old.size, x = old.x, y = old.y)
    }
    return placed + current.values.map { it.copy(x = -1, y = -1) }
}

/** Shared by board rendering, widget suggestions and initial widget binding. */
internal class GridMetrics(cross: Int, lanes: Int = TileGrid.COLUMNS,
                           val margin: Int = (cross * (10f / 390f)).roundToInt(),
                           val gap: Int = (cross * (7f / 390f)).roundToInt()) {
    val step = maxOf(gap + 1f, (cross - 2 * margin + gap) / lanes.toFloat())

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
