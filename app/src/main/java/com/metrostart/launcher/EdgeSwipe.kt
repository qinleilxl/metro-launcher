package com.metrostart.launcher

import kotlin.math.abs

internal enum class SwipeEdge { LEFT, RIGHT, BOTTOM }
internal enum class SwipeAction { BACK, HOME, RECENTS }

/** One pointer, from DOWN to UP. Offsets are relative to DOWN in screen pixels. */
internal class EdgeSwipe(val edge: SwipeEdge, val distance: Float, val holdMs: Long) {
    private var ended = false
    private var reached = false
    private var peak = 0f
    private var anchorX = 0f
    private var anchorY = 0f
    private var deadline: Long? = null

    /** Uses the same uptime clock as MotionEvent.eventTime and Handler.postAtTime. */
    fun readyAt(): Long? = if (ended) null else deadline

    fun move(dx: Float, dy: Float, timeMs: Long) {
        if (ended) return
        val inward = when (edge) {
            SwipeEdge.LEFT -> dx
            SwipeEdge.RIGHT -> -dx
            SwipeEdge.BOTTOM -> -dy
        }
        val across = abs(if (edge == SwipeEdge.BOTTOM) dx else dy)
        // Allow a little initial wobble. Scrolling along the edge or deliberately
        // pulling back cancels the whole stroke, even if it later turns inward.
        if (!inward.isFinite() || !across.isFinite() || inward < -distance * .25f ||
            across > maxOf(distance * .35f, inward * .67f) || peak - inward >= distance * .5f) {
            ended = true
            return
        }
        peak = maxOf(peak, inward)
        reached = inward >= distance
        if (!reached || edge != SwipeEdge.BOTTOM) {
            deadline = null
            return
        }

        // Measure a pause from a fixed position. Small consecutive moves add up,
        // so a long, continuous swipe does not count as holding still.
        val x = dx - anchorX
        val y = dy - anchorY
        val slop = distance * .12f
        if (deadline == null || x * x + y * y > slop * slop) {
            anchorX = dx
            anchorY = dy
            deadline = timeMs + holdMs
        }
    }

    fun release(dx: Float, dy: Float, timeMs: Long): SwipeAction? {
        move(dx, dy, timeMs)
        if (ended) return null
        ended = true
        return when {
            !reached -> null
            edge != SwipeEdge.BOTTOM -> SwipeAction.BACK
            timeMs >= (deadline ?: Long.MAX_VALUE) -> SwipeAction.RECENTS
            else -> SwipeAction.HOME
        }
    }
}
