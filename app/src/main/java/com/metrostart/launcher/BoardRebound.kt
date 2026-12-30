package com.metrostart.launcher

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sign

/** Pixels measured along the current scrolling axis, after system insets. */
internal object BoardRebound {
    fun limit(viewport: Int, density: Float) =
        minOf(viewport * .085f, density * 68f).coerceAtLeast(0f)

    // Signed like the native scroll offset: negative at the top/left, positive at the bottom/right.
    data class Pull(val nativeDelta: Int, val distance: Float)

    fun pull(distance: Float, delta: Int, offset: Int, end: Int, limit: Float): Pull {
        if (limit <= 0f || end <= 0) return Pull(delta, 0f)
        if (delta == 0) return Pull(0, distance)
        var remaining = delta
        var previous = abs(distance)
        // Reverse through the visible displacement first, then scroll normally.
        if (distance * delta < 0f) {
            if (abs(delta) <= previous) return Pull(0, distance + delta)
            remaining += distance.roundToInt()
            previous = 0f
        }
        val excess = remaining - remaining.coerceIn(-offset, end - offset)
        if (excess == 0) return Pull(remaining, 0f)
        // Incremental resistance gives the same result for one long MOVE or many small ones.
        val travel = limit - (limit - previous) * exp(-.48f * abs(excess) / limit)
        return Pull(remaining, travel * excess.sign)
    }

    fun impact(speed: Float, density: Float, limit: Float): Float {
        if (speed <= 0f || density <= 0f) return 0f
        return limit * .72f * speed / (speed + 1900f * density)
    }

    // A released pull starts at rest. A fling arrives with velocity, peaks
    // one sixth of the way through, then settles without crossing the edge.
    fun fraction(t: Float, impact: Boolean): Float {
        val r = 1f - t.coerceIn(0f, 1f)
        val fourth = r * r * r * r
        return if (impact) 14.92992f * (1f - r) * fourth * r else (5f - 4f * r) * fourth
    }
}
