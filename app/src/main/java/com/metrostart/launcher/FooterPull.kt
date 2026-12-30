package com.metrostart.launcher

import kotlin.math.abs
import kotlin.math.roundToInt

/** Single-finger cross-axis pull. Once a horizontal scroll wins, turning
 * the finger upwards later in that gesture must not reveal the footer. */
internal class FooterPull(private val slop: Int, private val travel: Int) {
    private var x = 0f
    private var y = 0f
    private var start = 0f
    private var eligible = false
    var active = false
        private set
    var fraction = 0f
        private set

    // A pinned bar already has a row in the grid's measured height. Otherwise
    // it sits just beyond the viewport and shares the board's scroll offset.
    fun restOffset(pinned: Boolean) = if (pinned) 0 else travel
    fun lift(progress: Float, pinned: Boolean) = (restOffset(pinned) * progress).roundToInt()

    fun begin(x: Float, y: Float, fraction: Float) {
        this.x = x
        this.y = y
        start = fraction
        this.fraction = start
        eligible = true
        active = false
    }

    fun move(x: Float, y: Float): Boolean {
        if (!eligible) return false
        val up = this.y - y
        if (!active) {
            val across = abs(x - this.x)
            if (maxOf(across, abs(up)) <= slop) return false
            if (abs(up) < across * 1.2f || (start == 0f && up < 0f) || (start == 1f && up > 0f)) {
                eligible = false
                return false
            }
            active = true
        }
        val delta = if (up > 0) (up - slop).coerceAtLeast(0f) else (up + slop).coerceAtMost(0f)
        fraction = (start + delta / travel).coerceIn(0f, 1f)
        return true
    }

    fun finish(cancel: Boolean): Boolean {
        active = false
        eligible = false
        return if (cancel) start >= .5f else fraction >= .5f
    }
}
