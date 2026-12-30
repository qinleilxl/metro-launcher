package com.metrostart.launcher

import android.view.HapticFeedbackConstants
import android.view.View

/** One timer for both desktop tiles and folder members. Releasing after the tick
 * cancels just the transition, leaving the menu available for the next tap. */
internal class TileHold(
    private val view: View,
    private val valid: (afterPreview: Boolean) -> Boolean,
    private val preview: () -> Boolean
) : Runnable {
    var held = false
        private set

    override fun run() {
        if (!view.isShown || !view.hasWindowFocus() || !valid(held)) return
        if (!held) {
            held = true
            view.parent.requestDisallowInterceptTouchEvent(true)
            if (preview()) {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                view.postDelayed(this, TilePress.CONTINUE_TO_EDIT_MS)
                return
            }
        }
        // A handled performLongClick already supplies Android's LONG_PRESS feedback.
        view.performLongClick()
    }

    fun cancel() {
        view.removeCallbacks(this)
        held = false
    }
}
