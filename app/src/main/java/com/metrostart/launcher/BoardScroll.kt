package com.metrostart.launcher

import android.animation.ValueAnimator
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import kotlin.math.abs
import kotlin.math.sign

/** Observe the deltas the native scroller actually owns. Widgets, holds and
 * drawer swipes keep their normal interception and velocity tracking. */
internal class BoardScroll(private val home: HomeActivity, private val horizontal: Boolean,
                          private val enabled: () -> Boolean, private val shift: (Float) -> Unit) {
    val view: FrameLayout = (if (horizontal) Across() else Down()).apply {
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        clipToPadding = false
    }
    private val density get() = home.resources.displayMetrics.density
    private val limit get() = BoardRebound.limit(if (horizontal) view.width else view.height, density)
    private var distance = 0f
    private var motion: ValueAnimator? = null
    private var flingSpeed = 0
    private var lastFrame = 0L
    private var single = false

    fun touch(action: Int) {
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                flingSpeed = 0
                single = true
            }
            MotionEvent.ACTION_POINTER_DOWN -> reset()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                single = false
                if (motion == null && distance != 0f) settle(distance, false)
            }
        }
    }

    fun reset() {
        single = false
        flingSpeed = 0
        motion?.cancel()
        motion = null
        move(0f)
    }

    private fun move(amount: Float) {
        if (amount == distance) return
        distance = amount
        shift(-amount)
    }

    private fun settle(amplitude: Float, impact: Boolean) {
        motion?.cancel()
        if (abs(amplitude) < .5f || home.reducedMotion()) return reset()
        motion = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = home.pageMotionDuration(if (impact) 410L else 315L)
            interpolator = LinearInterpolator()
            addUpdateListener {
                val t = it.animatedValue as Float
                move(amplitude * BoardRebound.fraction(t, impact))
                if (t == 1f) motion = null
            }
            start()
        }
    }

    private fun fling(velocity: Int): Boolean {
        if (distance != 0f && motion == null) return false
        flingSpeed = if (single) velocity else 0
        lastFrame = SystemClock.uptimeMillis()
        return true
    }

    private fun delta(by: Int, offset: Int, end: Int, touch: Boolean): Int {
        if (end <= 0 || by == 0) return by
        val room = if (by > 0) end - offset else offset
        if (!touch) {
            if (flingSpeed.sign == by.sign) {
                val now = SystemClock.uptimeMillis()
                val elapsed = (now - lastFrame).coerceAtLeast(1L)
                lastFrame = now
                if (abs(by) >= room) {
                    val speed = minOf(abs(flingSpeed.toFloat()), abs(by) * 1000f / elapsed)
                    flingSpeed = 0
                    if (enabled()) settle(by.sign * BoardRebound.impact(speed, density, limit), true)
                }
            }
            return by
        }
        if (!single || (abs(by) <= room && distance == 0f) || !enabled() || home.reducedMotion()) return by
        motion?.cancel()
        motion = null
        val pull = BoardRebound.pull(distance, by, offset, end, limit)
        move(pull.distance)
        // Let Android clamp the physical offset and own the rest of the gesture.
        return pull.nativeDelta
    }

    private inner class Down : ScrollView(home) {
        override fun fling(velocityY: Int) {
            if (this@BoardScroll.fling(velocityY)) super.fling(velocityY)
        }
        override fun overScrollBy(dx: Int, dy: Int, x: Int, y: Int, rx: Int, ry: Int,
                                  mx: Int, my: Int, touch: Boolean) =
            super.overScrollBy(dx, delta(dy, y, ry, touch), x, y, rx, ry, mx, my, touch)
    }

    private inner class Across : HorizontalScrollView(home) {
        override fun fling(velocityX: Int) {
            if (this@BoardScroll.fling(velocityX)) super.fling(velocityX)
        }
        override fun overScrollBy(dx: Int, dy: Int, x: Int, y: Int, rx: Int, ry: Int,
                                  mx: Int, my: Int, touch: Boolean) =
            super.overScrollBy(delta(dx, x, rx, touch), dy, x, y, rx, ry, mx, my, touch)
    }
}
