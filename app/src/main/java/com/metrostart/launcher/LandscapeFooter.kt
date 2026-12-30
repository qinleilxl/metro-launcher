package com.metrostart.launcher

import android.animation.ValueAnimator
import android.os.Build
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout

internal const val PIN_FOOTER = "landscapeFooterPinned"

/** The last row of the landscape board. Both buttons stay fixed horizontally. */
internal class LandscapeFooter(private val home: HomeActivity, travel: Int,
                               private val liftBoard: (Int) -> Unit) : FrameLayout(home) {
    private val pull = FooterPull(ViewConfiguration.get(home).scaledTouchSlop, travel)
    private val accessibility = home.getSystemService(AccessibilityManager::class.java)
    private var motion: ValueAnimator? = null
    private var fraction = 0f
    private val timeout = Runnable { dismiss() }
    var pinned = false
        private set

    init { configure() }

    fun configure() {
        pinned = home.prefs.getBoolean(PIN_FOOTER, false) || accessibility.isTouchExplorationEnabled
        translationY = pull.restOffset(pinned).toFloat()
        isClickable = !pinned
        reset()
    }

    private fun place(value: Float) {
        fraction = value
        liftBoard(pull.lift(value, pinned))
        visibility = if (value == 0f) INVISIBLE else VISIBLE
    }

    fun reset() {
        removeCallbacks(timeout)
        motion?.cancel()
        pull.finish(cancel = true)
        place(if (pinned) 1f else 0f)
    }

    private fun scheduleHide() {
        removeCallbacks(timeout)
        if (pinned || hasFocus() || pull.active) return
        val delay = if (Build.VERSION.SDK_INT >= 29)
            accessibility.getRecommendedTimeoutMillis(4000, AccessibilityManager.FLAG_CONTENT_CONTROLS)
        else 4000
        postDelayed(timeout, delay.toLong())
    }

    private fun settle(show: Boolean) {
        removeCallbacks(timeout)
        motion?.cancel()
        val target = if (show) 1f else 0f
        if (fraction == target || home.reducedMotion()) place(target)
        else motion = ValueAnimator.ofFloat(fraction, target).apply {
            duration = home.pageMotionDuration(if (show) 185L else 155L)
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { place(it.animatedValue as Float) }
            start()
        }
        if (show) scheduleHide()
    }

    fun dismiss(): Boolean {
        if (pinned || fraction == 0f) return false
        settle(false)
        return true
    }

    fun intercept(event: MotionEvent, eligible: Boolean): Boolean {
        if (pinned) return false
        if (!eligible || event.pointerCount != 1) {
            pull.finish(cancel = true)
            return false
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> pull.begin(event.x, event.y, fraction)
            MotionEvent.ACTION_MOVE -> if (pull.move(event.x, event.y)) {
                removeCallbacks(timeout)
                motion?.cancel()
                parent.requestDisallowInterceptTouchEvent(true)
                place(pull.fraction)
                return true
            }
        }
        return false
    }

    fun handle(event: MotionEvent): Boolean {
        if (!pull.active) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                pull.move(event.x, event.y)
                place(pull.fraction)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.actionMasked == MotionEvent.ACTION_UP) pull.move(event.x, event.y)
                settle(pull.finish(cancel = event.actionMasked != MotionEvent.ACTION_UP))
            }
        }
        return true
    }

    // An auto-hide must not move a tile out from under a held finger. Pause
    // settling at DOWN as well, so a reversal starts at that exact fraction.
    fun touch(action: Int) {
        if (pinned) return
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                removeCallbacks(timeout)
                motion?.pause()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                motion?.resume()
                if (fraction > 0f) scheduleHide()
            }
        }
    }
}
