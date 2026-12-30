package com.metrostart.launcher

import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** Capture the state at DOWN. Only a stationary hold can transfer edit focus. */
internal enum class TilePress {
    NORMAL, SELECTED, WAIT_FOR_FOCUS;

    val capturesDown get() = this == SELECTED
    fun canTap(held: Boolean, exitOnNeighbour: Boolean = true) =
        !held && (this != WAIT_FOR_FOCUS || exitOnNeighbour)
    fun canDrag(held: Boolean) = held || capturesDown
    fun delay(normal: Long) = if (this == WAIT_FOR_FOCUS) 220L else normal

    companion object {
        const val CONTINUE_TO_EDIT_MS = 400L
        fun firstDelay(timeout: Int) = timeout.toLong().coerceIn(350L, 500L)

        fun begin(editing: Boolean, selected: Boolean) = when {
            !editing -> NORMAL
            selected -> SELECTED
            else -> WAIT_FOR_FOCUS
        }
    }
}

/** Leave from the pose already on screen, including a partially completed entry. */
internal class EditExit(
    private val start: Float, private val barFrom: Float, private val barTo: Float,
    private val scrollFrom: Int, normalMaxScroll: Int
) {
    private val scrollTo = scrollFrom.coerceAtMost(normalMaxScroll)
    var fraction = 0f
    val progress get() = start * (1f - fraction)
    val barPosition get() = barFrom + (barTo - barFrom) * fraction
    val barAlpha get() = start * (1f - fraction * fraction)
    val scroll get() = scrollFrom + ((scrollTo - scrollFrom) * fraction).roundToInt()
}

/** The gesture deadline follows the system long-press timeout, even at non-default animation speeds. */
internal class EditPress {
    private var start = 0L
    private var end = 0L
    private var returning = false
    private var from = 0f
    var active = false
        private set

    fun begin(down: Long, timeout: Long) {
        start = down + 85L
        end = (down + timeout).coerceAtLeast(start + 1)
        returning = false
        active = true
    }

    fun cancel() { active = false }

    fun release(now: Long, duration: Long) {
        if (!active || returning) return
        from = depth(now)
        if (from <= 0f || duration <= 0L) return cancel()
        returning = true
        start = now
        end = now + duration
    }

    fun changing(now: Long) = active && now < end

    fun depth(now: Long): Float {
        if (!active) return 0f
        val t = ((now - start).toFloat() / (end - start)).coerceIn(0f, 1f)
        if (!returning) return t * t * (3f - 2f * t)
        if (t == 1f) cancel()
        return from * (1f - t) * (1f - t)
    }
}

/** Independent, continuous paths in dp. Choose all coefficients once per tile. */
internal class TileDrift(id: String) {
    private val random = Random(id.hashCode())
    private val phaseX = random.nextDouble() * 2 * PI
    private val phaseY = random.nextDouble() * 2 * PI
    private val speedX = 2 * PI / random.nextDouble(4.6, 7.6)
    private val speedY = 2 * PI / random.nextDouble(3.8, 6.1)
    private val width = random.nextDouble(.9, 1.8)
    private val height = random.nextDouble(1.45, 2.4)

    fun x(seconds: Double) = (width * (.8 * sin(seconds * speedX + phaseX) +
        .2 * sin(seconds * speedY * .63 + phaseY))).toFloat()
    fun y(seconds: Double) = (height * (.82 * sin(seconds * speedY + phaseY) +
        .18 * sin(seconds * speedX * 1.42 + phaseX))).toFloat()
}
