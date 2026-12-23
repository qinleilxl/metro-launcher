package com.metrostart.launcher

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** A plane viewed from its centre. The matrix is in centred tile coordinates. */
internal class TileTilt {
    val matrix = FloatArray(9)
    private var x = 0f
    private var y = 0f

    fun touch(px: Float, py: Float, width: Int, height: Int) {
        x = (px / width.coerceAtLeast(1) - .5f).coerceIn(-.5f, .5f)
        y = (py / height.coerceAtLeast(1) - .5f).coerceIn(-.5f, .5f)
    }

    fun project(width: Int, height: Int, amount: Float) {
        // WP TiltEffect distributes 0.3 radians between the two axes. A central
        // press gets all the depth and no rotation. Positive depth recedes.
        val ax = x * .3 * amount
        val ay = y * .3 * amount
        val sx = sin(ax).toFloat()
        val sy = sin(ay).toFloat()
        val cx = cos(ax).toFloat()
        val cy = cos(ay).toFloat()
        val camera = maxOf(width, height, 1) * 3.3f
        val p = sx / camera
        val q = cx * sy / camera
        val depression = (1f - abs(x) - abs(y)) * .027f * amount
        // Keep the near edge inside the holder, even on wide tiles and tight grids.
        val near = (abs(p) * width + abs(q) * height) * .5f
        matrix[0] = cx
        matrix[1] = -sx * sy
        matrix[4] = cy
        matrix[6] = p
        matrix[7] = q
        matrix[8] = 1f + maxOf(depression, near)
    }
}
