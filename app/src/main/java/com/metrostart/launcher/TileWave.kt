package com.metrostart.launcher

import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin

/** Shared timing and camera for the visible portion of the Start screen. */
internal object TileWave {
    private const val EXIT_MS = 164L
    private const val RETURN_MS = 268L
    private const val LAST_MS = 108L
    private const val HOLD_MS = 12L
    const val PREVIEW_MS = 560L
    const val PREVIEW_LIMIT_MS = 76f

    enum class Style { WAVE, FLIP, ZOOM, FADE }

    // ValueAnimator already applies the platform factor. Compensate once in
    // manual mode. View animations need the effective duration directly.
    fun duration(ms: Long, system: Float, sync: Boolean, speed: Int, categorySpeed: Int,
                 valueAnimator: Boolean = true): Long {
        if (system <= 0f || !system.isFinite()) return 0
        val overall = if (sync) system else 100f / speed.coerceIn(50, 200)
        val target = ms * overall * 100f / categorySpeed.coerceIn(50, 200)
        return (if (valueAnimator) target / system else target).roundToLong().coerceAtLeast(1L)
    }

    // Use twice the center coordinates so that a wide tile and a small tile
    // aligned on the same row still have well-defined, integral positions.
    data class Cell(val column: Int, val row: Int, val cols: Int = 1, val rows: Int = 1) {
        fun rank(exit: Boolean): Int {
            val x = column * 2 + cols
            val y = row * 2 + rows
            return 3 * y + if (exit) x else -x
        }
    }

    data class Turn(val index: Int, val delay: Long, val duration: Long, val selected: Boolean = false) {
        fun progress(ms: Float) = ((ms - delay) / duration).coerceIn(0f, 1f)
    }

    fun plan(cells: List<Cell>, exit: Boolean, tapped: Int = -1, style: Style = Style.WAVE): List<Turn> {
        if (style == Style.FADE) return cells.indices.map { Turn(it, 0, 143) }
        if (exit && style == Style.ZOOM) return cells.indices.map { Turn(it, 0, 265) }
        if (exit && style == Style.FLIP && tapped in cells.indices) {
            return cells.indices.map { i ->
                if (i == tapped) Turn(i, 24, 264, selected = true) else Turn(i, 0, 188)
            }
        }
        val last = if (exit && tapped in cells.indices) tapped else -1
        val others = cells.indices.filter { it != last }.sortedByDescending { cells[it].rank(exit) }
        val turns = ArrayList<Turn>(cells.size)
        if (others.isNotEmpty()) {
            // The lower right folds away first. On return the lower left
            // leads, with a smaller horizontal offset than the row delay.
            val first = cells[others.first()].rank(exit)
            val range = first - cells[others.last()].rank(exit)
            val span = if (exit) minOf(116L, 2L * range) else minOf(136L, 3L * range)
            for (index in others) {
                val offset = first - cells[index].rank(exit)
                val delay = (span * offset + range / 2) / range.coerceAtLeast(1)
                turns.add(Turn(index, delay, if (exit) EXIT_MS else RETURN_MS))
            }
        }
        if (last >= 0) {
            val delay = turns.lastOrNull()?.let { it.delay + it.duration + HOLD_MS } ?: 0L
            turns.add(Turn(last, delay, LAST_MS, selected = true))
        }
        return turns
    }

    // Keep the wallpaper and glyph solid through most of the swing.
    fun opacity(face: Float): Float {
        val a = (face / .54f).coerceIn(0f, 1f)
        return a * a * (3f - 2f * a)
    }

    /**
     * Swing all tile centers around a vertical axis to the left of the panel.
     * Center depth on each tile so the far columns travel horizontally without
     * ballooning out of the viewport. The corners still have real depth.
     */
    class Projection(panelWidth: Int, centerY: Float, left: Int, top: Int, width: Int) {
        private val panel = panelWidth.coerceAtLeast(1).toFloat()
        private val cameraDistance = panel * 4.6f
        private val radius = left + panel * .26f
        private val dx = left - panel * .5f
        private val dy = top - centerY
        private val halfWidth = width * .5f
        val matrix = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

        /** The selected card turns about its own centre, never the board hinge. */
        fun setFlip(fraction: Float, halfHeight: Float) {
            val angle = Math.toRadians(90.0 * (1.0 - fraction))
            val scale = 1f + (1f - fraction) * .18f
            val x = cos(angle).toFloat() * scale
            val p = sin(angle).toFloat() * scale / cameraDistance
            matrix[0] = x - halfWidth * p
            matrix[2] = halfWidth * (1f - x + halfWidth * p)
            matrix[3] = -halfHeight * p
            matrix[4] = scale
            matrix[5] = halfHeight * (1f - scale + halfWidth * p)
            matrix[6] = -p
            matrix[8] = 1f + halfWidth * p
        }

        fun setFace(fraction: Float) {
            val angle = Math.toRadians(68.0 * (1.0 - fraction))
            val c = cos(angle).toFloat()
            val p = sin(angle).toFloat() / cameraDistance
            // For local coordinate u, depth = (u - halfWidth) * sin(angle).
            // Normalize the perspective denominator to 1 at the local origin.
            val z0 = halfWidth * p
            val scale = 1f / (1f + z0)
            matrix[0] = (c + dx * p) * scale
            matrix[2] = (radius * (c - 1f) - dx * z0) * scale
            matrix[3] = dy * p * scale
            matrix[4] = scale
            matrix[5] = -dy * z0 * scale
            matrix[6] = -p * scale
            matrix[8] = 1f
        }
    }
}
