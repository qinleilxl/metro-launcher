package com.metrostart.launcher

import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Screen coordinates stay fixed as the window moves under the finger. */
internal class WindowHandleGesture(
    area: WindowSizing.Area, startX: Float, startY: Float, displayWidth: Int,
    val close: Boolean = false
) {
    // Insets affect the size of the existing drag target, never the glyph's origin.
    val insetX = maxOf(area.left, displayWidth - area.left - area.width)
    val insetY = area.top
    val size = minOf(displayWidth / 2, area.height,
        maxOf((area.density * 96).roundToInt(), maxOf(insetX, insetY) + (area.density * 58).roundToInt()))
        .coerceAtLeast(1)
    val left = if (close) 0 else displayWidth - size
    val top = 0

    private fun distance(x: Float, y: Float) =
        hypot(if (close) x - left else left + size - x, y - top) / size

    // At 0.85 radii from the corner the expanding arc reaches the finger.
    private fun inside(x: Float, y: Float, distance: Float) =
        x >= left && x < left + size && y >= top && distance <= .85f
    fun contains(x: Float, y: Float) = inside(x, y, distance(x, y))

    // A handle parked underneath the target must still be draggable.
    private var outside = !contains(startX, startY)
    var armed = false
        private set
    var proximity = 0f
        private set

    fun drag(x: Float, y: Float) {
        val d = distance(x, y)
        proximity = smooth(1f - d / 3.1f)
        val inside = inside(x, y, d)
        if (!inside) outside = true
        armed = inside && outside
    }

    fun drop(x: Float, y: Float) = armed && contains(x, y)

    companion object {
        private fun smooth(value: Float): Float {
            val t = value.coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }

        fun radius(proximity: Float) = .16f + .84f * proximity
        fun glyph(proximity: Float) = smooth((proximity - .32f) / .46f)

        // Both coordinates of the full quarter disk's centroid, measured from the physical corner.
        fun glyphCenter(radius: Float) = radius * (4f / (3f * PI.toFloat()))

        // Both symbols, including their strokes and the tilted lid, fit in a 26-unit square.
        fun glyphScale(radius: Float, desired: Float) = minOf(desired, radius * .5f / 26f)
    }
}
