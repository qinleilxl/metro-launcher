package com.metrostart.launcher

import kotlin.math.roundToInt
import kotlin.math.abs

/** Number of fixed panes. Stage previews belong to a separate scrolling list. */
internal enum class SplitPattern(val count: Int) {
    TOP_BOTTOM(2), LEFT_RIGHT(2), LEFT_TWO(3), TOP_TWO(3), FOUR(4), STAGE(1)
}

/** In four panes x is the upper row's cut and y is the left column's cut.
 * One divider must span the board so the four rectangles always tile it. */
internal data class SplitRatios(val x: Float = .5f, val y: Float = .5f,
                                val bottomX: Float = x, val rightY: Float = y) {
    init { require(x == bottomX || y == rightY) }

    companion object {
        // Preserve the old x,y pairs in order, appending just the two new cuts.
        private val pairs = SplitPattern.entries.size * 2

        fun save(all: Array<SplitRatios>): FloatArray {
            val values = FloatArray(pairs + 2)
            all.forEachIndexed { i, r ->
                values[i * 2] = r.x
                values[i * 2 + 1] = r.y
            }
            val four = all[SplitPattern.FOUR.ordinal]
            values[pairs] = four.bottomX
            values[pairs + 1] = four.rightY
            return values
        }

        fun restore(values: FloatArray?): Array<SplitRatios> = Array(SplitPattern.entries.size) { i ->
            val mode = SplitPattern.entries[i]
            if (values == null || values.size != pairs && values.size != pairs + 2) {
                SplitRatios(if (mode == SplitPattern.STAGE) SplitGeometry.RAIL_FRACTION else .5f)
            } else {
                fun at(index: Int, fallback: Float) = values.getOrNull(index)?.takeIf { it in 0f..1f } ?: fallback
                val x = at(i * 2, .5f)
                val y = at(i * 2 + 1, .5f)
                if (mode != SplitPattern.FOUR) SplitRatios(x, y) else {
                    val bottomX = at(pairs, x)
                    SplitRatios(x, y, bottomX, if (x == bottomX) at(pairs + 1, y) else y)
                }
            }
        }
    }
}

/** Pixel bounds in the space left after the host's insets and actions. Ratios
 * describe the application area alone, so changing density keeps the same split. */
internal class SplitGeometry(
    pattern: SplitPattern, val width: Int, val viewportHeight: Int, val density: Float,
    val ratios: SplitRatios,
    railOnRight: Boolean = false
) {
    constructor(pattern: SplitPattern, width: Int, viewportHeight: Int, density: Float,
                xRatio: Float = .5f, yRatio: Float = .5f, railOnRight: Boolean = false) :
        this(pattern, width, viewportHeight, density, SplitRatios(xRatio, yRatio), railOnRight)

    companion object {
        // Keep the legacy field in saved pins readable. The live split is fixed.
        const val RAIL_FRACTION = .25f
    }

    val rightRail = pattern == SplitPattern.STAGE && railOnRight
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width get() = right - left
        val height get() = bottom - top
    }
    // An independent grip has a peer to which it can snap. A continuous
    // divider instead moves both ends together, retaining the opposite cuts.
    class Bar(val vertical: Boolean, val box: Box, val axis: Axis,
              val peer: Axis? = null, val trailing: Boolean = false)

    class Axis(length: Int, density: Float, minimumDp: Int, ratio: Float,
               fixed: Int? = null, gap: Int = minOf((10 * density).roundToInt(), length / 8)) {
        val space = length - gap
        val min = fixed ?: (minimumDp * density).roundToInt().coerceIn((space + 2) / 5, (space + 1) / 3)
        val max = fixed ?: (space - min)
        val first = (space * ratio.coerceIn(0f, 1f)).roundToInt().coerceIn(min, max)
        val second = first + gap

        /** A drag starts at the visible divider, even if a previous ratio was
         * clamped when the device folded. Never accumulate rounded MOVE deltas. */
        fun moved(pixels: Float): Float = if (space == 0) .5f
            else (first + pixels).coerceIn(min.toFloat(), max.toFloat()) / space
    }

    // Keep one complete application opposite three equally scaled previews.
    // After accounting for the gaps, the remaining top area always belongs
    // to the wallpaper, action row and launcher strip. Never use the IME here.
    private val stage = pattern == SplitPattern.STAGE
    val screen = WindowSizing.Screen(width, viewportHeight)
    val stripHeight = if (stage) StageStripLayout.fit(width, viewportHeight, 0, density).closed
        .coerceAtMost(viewportHeight / 3) else 0
    val railGap = if (width == 0) 0 else minOf((2 * density).roundToInt(), viewportHeight / 12)
    private val divider = minOf((5 * density).roundToInt(), width / 8)
    private val space = width - divider
    private val railWidth = ((space - 2 * railGap * screen.aspect) / 4).roundToInt()
        .coerceIn(0, space / 2)
    val columns = if (stage) Axis(width, density, 0, 0f, railWidth, divider)
        else Axis(width, density, 210, ratios.x)
    val height = if (stage) ((space - railWidth) / screen.aspect).roundToInt()
        .coerceIn(minOf(1, viewportHeight), viewportHeight - stripHeight) else viewportHeight
    val boardTop = viewportHeight - height
    val stripTop = boardTop - stripHeight
    val actionsHeight = if (stripTop >= 40 * density) minOf((48 * density).roundToInt(), stripTop) else 0
    val rows = Axis(height, density, 158, ratios.y)
    // Both stacked panes have the same width and the same maximum travel.
    // Pick one resolution for that entire range, including on high-DPI screens.
    val stackLimit = if (pattern == SplitPattern.TOP_BOTTOM)
        WindowSizing.stackLimit(width, rows.max, (density * 160).roundToInt()) else null
    val railLeft = if (rightRail) width - columns.first else 0
    val previewHeight = ((height - 2 * railGap) / 3).coerceAtLeast(0)
    val previewPitch = previewHeight + railGap
    val panes: List<Box>
    val bars: List<Bar>

    /** Always called on the geometry from DOWN, including when reversing. */
    fun moved(index: Int, pixels: Float, step: Boolean = false): SplitRatios {
        val bar = bars[index]
        val axis = bar.axis
        val target = axis.moved(pixels)
        val peer = bar.peer ?: return if (bar.vertical) ratios.copy(x = target, bottomX = target)
            else ratios.copy(y = target, rightY = target)
        val other = if (bar.vertical) {
            if (bar.trailing) ratios.x else ratios.bottomX
        } else {
            if (bar.trailing) ratios.y else ratios.rightY
        }
        val distance = target * axis.space - peer.first
        // A keyboard or accessibility step must land on the common cut if it
        // would skip over it, and be able to move away on the next step.
        val snap = if (step) axis.first != peer.first && distance * (axis.first - peer.first) <= 0f
            else abs(distance) <= minOf(8 * density, axis.space * .04f)
        val value = if (snap) other else target
        val first = if (bar.trailing) other else value
        val second = if (bar.trailing) value else other
        return if (bar.vertical) SplitRatios(first, ratios.y, bottomX = second)
            else SplitRatios(ratios.x, first, rightY = second)
    }

    /** Content coordinates of a preview, before scrolling the rail. */
    fun preview(index: Int): Box {
        val top = index * previewPitch
        return Box(railLeft, top, railLeft + columns.first, top + previewHeight)
    }

    init {
        val x = columns.first
        val y = rows.first
        val right = columns.second
        val bottom = rows.second
        fun vertical(start: Int, end: Int) = Bar(true, Box(x, start, right, end), columns)
        fun horizontal(start: Int, end: Int) = Bar(false, Box(start, y, end, bottom), rows)
        when (pattern) {
            SplitPattern.STAGE -> {
                val mainWidth = width - right
                panes = listOf(if (rightRail) Box(0, 0, mainWidth, height) else Box(right, 0, width, height))
                bars = listOf(if (rightRail) Bar(true, Box(mainWidth, 0, railLeft, height), columns) else vertical(0, height))
            }
            SplitPattern.TOP_BOTTOM -> {
                panes = listOf(Box(0, 0, width, y), Box(0, bottom, width, height))
                bars = listOf(horizontal(0, width))
            }
            SplitPattern.LEFT_RIGHT -> {
                panes = listOf(Box(0, 0, x, height), Box(right, 0, width, height))
                bars = listOf(vertical(0, height))
            }
            SplitPattern.LEFT_TWO -> {
                panes = listOf(Box(0, 0, x, height), Box(right, 0, width, y), Box(right, bottom, width, height))
                bars = listOf(vertical(0, height), horizontal(right, width))
            }
            SplitPattern.TOP_TWO -> {
                panes = listOf(Box(0, 0, width, y), Box(0, bottom, x, height), Box(right, bottom, width, height))
                bars = listOf(horizontal(0, width), vertical(bottom, height))
            }
            SplitPattern.FOUR -> {
                val lower = if (ratios.bottomX == ratios.x) columns else Axis(width, density, 210, ratios.bottomX)
                val end = if (ratios.rightY == ratios.y) rows else Axis(height, density, 158, ratios.rightY)
                panes = listOf(Box(0, 0, x, y), Box(right, 0, width, end.first),
                    Box(0, bottom, lower.first, height), Box(lower.second, end.second, width, height))
                val alignedX = lower.first == x
                val alignedY = end.first == y
                // Split a continuous divider midway between its two junctions.
                // Keep handle order stable when a drag separates or joins them.
                val midX = (x + lower.first) / 2
                val midY = (y + end.first) / 2
                bars = listOf(
                    Bar(true, Box(x, 0, right, midY), columns, lower.takeIf { alignedY }),
                    Bar(true, Box(lower.first, midY + bottom - y, lower.second, height),
                        lower, columns.takeIf { alignedY }, trailing = true),
                    Bar(false, Box(0, y, midX, bottom), rows, end.takeIf { alignedX }),
                    Bar(false, Box(midX + right - x, end.first, width, end.second),
                        end, rows.takeIf { alignedX }, trailing = true)
                )
            }
        }
    }
}
