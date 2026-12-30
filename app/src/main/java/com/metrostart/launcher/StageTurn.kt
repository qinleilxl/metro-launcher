package com.metrostart.launcher

import kotlin.math.cos
import kotlin.math.sin

/** Fold the old page around its left edge. Mirror the arc on entry, then
 * release the right hinge so both edges settle against the pane together. */
internal object StageTurn {
    private const val TURN_DEGREES = 78.0
    private val radius = .80f / (1f - cos(Math.toRadians(TURN_DEGREES)).toFloat())

    private fun smoothStep(value: Float): Float {
        val x = value.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    fun project(width: Int, height: Int, progress: Float, outgoing: Boolean, matrix: FloatArray,
                railOnRight: Boolean = false) {
        val w = width.coerceAtLeast(1).toFloat()
        val mid = height * .5f
        val t = (if (outgoing) progress else 1f - progress).coerceIn(0f, 1f)
        val leftHinge = outgoing != railOnRight
        val anchor = if (leftHinge) 0f else w
        val direction = if (leftHinge) 1f else -1f
        // A hinge outside the clip makes the right edge look stationary.
        // Blend the incoming turn into a centred, uniform scale on the same clock.
        val turn = if (outgoing) 1f else smoothStep((t - .16f) / .30f)
        val inset = .08f * t * (1f - turn)
        val angle = Math.toRadians(turn * t * (42.0 + (TURN_DEGREES - 42.0) * t))
        val cosine = cos(angle).toFloat()
        val sweep = radius * (1f - cosine) - inset
        val pivot = anchor - direction * w * sweep
        // The free edge crosses the pane boundary near t = .65. Pull back
        // before then and ease into the steeper turn while still in view.
        val depth = smoothStep((t - .30f) * 2f)
        val scale = 1f - 2f * inset - turn * (.08f * t * (1f + t) + .64f * depth)
        val camera = height.toFloat().coerceIn(3.1f * w, 3.95f * w)
        val slope = direction * scale * sin(angle).toFloat() / camera
        val face = scale * cosine
        // Keep the arc in the horizontal/depth plane. Both pages share a
        // fixed midline, so perspective moves the top and bottom equally.
        val normal = 1f / (1f - anchor * slope)
        matrix[0] = (face + pivot * slope) * normal
        matrix[1] = 0f
        matrix[2] = pivot - anchor * face * normal
        matrix[3] = mid * slope * normal
        matrix[4] = scale * normal
        matrix[5] = mid - mid * matrix[4]
        matrix[6] = slope * normal
        matrix[7] = 0f
        matrix[8] = 1f
    }
}
