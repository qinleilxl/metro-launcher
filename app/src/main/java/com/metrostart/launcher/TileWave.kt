package com.metrostart.launcher

import kotlin.math.cos
import kotlin.math.sin

/** Left hinge and perspective from the 390 px HTML prototype. Android gets a longer return. */
internal object TileWave {
    const val RETURN_MS = 390L
    private const val RETURN_STEP_MS = 16L
    private const val EXIT_STEP_MS = 10L
    private const val MAX_RETURN_SPAN_MS = 160L
    private const val MAX_EXIT_SPAN_MS = 95L
    // A long gesture can uncover the grid before focus. Show the leading edges,
    // while reserving over 70% of the actual rotation for the foreground.
    const val PREVIEW_LIMIT = .28f
    const val PREVIEW_MS = 680L
    fun returnAlpha(face: Float) = face * (2f - face)
    fun returnFace(preview: Float, progress: Float) = preview + (1f - preview) * progress

    data class Corner(val column: Int, val row: Int) {
        val diagonal get() = column + row
    }
    data class Turn(val index: Int, val delay: Long, val duration: Long) {
        fun progress(ms: Float) = ((ms - delay) / duration).coerceIn(0f, 1f)
    }

    fun plan(corners: List<Corner>, exit: Boolean): List<Turn> {
        if (corners.isEmpty()) return emptyList()
        // Advancing a cell right or down costs the same time. Use the top-left
        // cell even for a wide tile. Compress the whole sweep on tall screens
        // so the final diagonals stay staggered instead of all hitting a cap.
        val start = corners.minOf { it.diagonal }
        val distance = (corners.maxOf { it.diagonal } - start).coerceAtLeast(1)
        val span = if (exit) minOf(MAX_EXIT_SPAN_MS, distance * EXIT_STEP_MS)
                   else minOf(MAX_RETURN_SPAN_MS, distance * RETURN_STEP_MS)
        return corners.indices.sortedBy { corners[it].diagonal }.map { index ->
            val offset = corners[index].diagonal - start
            val delay = (span * offset + distance / 2) / distance
            Turn(index, delay, if (exit) 170L else RETURN_MS)
        }
    }

    /** Rotate about this tile's left edge in 3D, then project from one shared camera.
     * Local point (x,y) reaches depth x*sin(angle), leaving the entire hinge at z=0.
     * The matrix includes the perspective divide, so both edges have the correct height. */
    class Projection(panelWidth: Int, centerY: Float, left: Int, top: Int) {
        private val depth = panelWidth.coerceAtLeast(1) * (850f / 390f)
        private val dx = left - panelWidth * .5f
        private val dy = top - centerY
        val matrix = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

        fun setFace(fraction: Float) {
            // CSS rotateY(-80deg) makes the right edge come toward the viewer.
            val radians = Math.toRadians(80.0 * (1.0 - fraction))
            val p = sin(radians).toFloat() / depth
            matrix[0] = cos(radians).toFloat() + dx * p
            matrix[3] = dy * p
            matrix[6] = -p
        }
    }
}
