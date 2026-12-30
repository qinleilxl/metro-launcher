package com.metrostart.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.view.PixelCopy
import android.view.View
import android.view.Window
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A mode change can reverse a display's aspect ratio. A successful resize
 * transaction doesn't mean the app has drawn the new layout yet. Slide the
 * last composed frame over that handoff, without scaling live TextureViews. */
internal class SplitTransition(
    private val window: Window, private val root: FrameLayout, private val board: View
) {
    private var generation = 0
    private var animator: ValueAnimator? = null
    private var layer: ImageView? = null
    private var incoming: WindowCanvas? = null
    private var pending: (() -> Unit)? = null
    val exchanging get() = incoming != null
    var running = false
        private set

    fun start(direction: Int, change: () -> Unit) = animate(direction, null, null, change)

    // Never capture a half-turned page as the next application's outgoing
    // frame. Coalesce rapid selections and resolve the slot again at rest.
    fun select(action: () -> Unit) {
        if (!running) action() else if (exchanging) pending = action
    }

    fun exchange(main: View, next: WindowCanvas, change: () -> Unit) = animate(0, main, next, change)

    fun completeExchange() {
        if (incoming != null && animator != null && !board.isLayoutRequested) finish()
    }

    private fun advance() {
        val selected = pending
        finish()
        selected?.invoke()
    }

    private fun animate(direction: Int, main: View?, next: WindowCanvas?, change: () -> Unit) {
        if (running) return
        val context = root.context
        val time = MotionTempo(context, "pageSpeed").duration(if (main != null) 285L else 390L, true)
        val width = main?.width ?: (root.width - root.paddingLeft - root.paddingRight)
        val height = main?.height ?: (root.height - root.paddingTop - root.paddingBottom)
        if (time <= 0L || !ValueAnimator.areAnimatorsEnabled() || !root.isHardwareAccelerated ||
            (main != null && board.translationY != 0f) ||
            minOf(width, height) <= 0 || context.getSharedPreferences("metro.v1", 0)
                .getBoolean("reduceMotion", false)) return change()

        running = true
        incoming = next
        val ticket = ++generation
        // Copy just this activity's content, never system bars or other windows.
        // Cap the temporary layer at 6 MiB and discard it at the end of the turn.
        val scale = minOf(1.0, sqrt(1_500_000.0 / width / height))
        val frame = Bitmap.createBitmap((width * scale).roundToInt().coerceAtLeast(1),
            (height * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val location = IntArray(2)
        root.getLocationInWindow(location)
        val originX = if (main != null) board.left + main.left else root.paddingLeft
        val originY = if (main != null) board.top + main.top else root.paddingTop
        val bounds = Rect(0, 0, width, height).apply {
            offset(location[0] + originX, location[1] + originY)
        }
        fun begin(copied: Boolean) {
            if (ticket != generation) return
            ++generation
            if (main != null && !copied) {
                change()
                advance()
                return
            }
            if (next != null) {
                next.turn(frame, 0f)
            } else if (copied) {
                layer = ImageView(context).apply {
                    scaleType = ImageView.ScaleType.FIT_XY
                    setImageBitmap(frame)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    root.addView(this, FrameLayout.LayoutParams(width, height).apply {
                        leftMargin = originX - root.paddingLeft
                        topMargin = originY - root.paddingTop
                    })
                }
            }
            change()
            val offset = context.dp(24) * direction
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = time
                // Spend more of the turn with both pages visible as they recede.
                interpolator = if (next != null) PathInterpolator(.14f, 0f, .86f, 1f) else LinearInterpolator()
                addUpdateListener {
                    val progress = it.animatedValue as Float
                    if (next != null) {
                        next.turn(frame, progress)
                    } else {
                        val t = ((progress - .4f) / .6f).coerceIn(0f, 1f)
                        val reveal = t * t * (3f - 2f * t)
                        layer?.translationX = -offset * progress * progress
                        layer?.alpha = 1f - reveal
                        board.translationX = offset * (1f - reveal)
                        if (!copied) board.alpha = reveal
                    }
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) = advance()
                })
                start()
            }
        }
        // The next choreographer tick still precedes drawing. Wait until the
        // menu-free frame is submitted, so the dismissed buttons never reappear.
        fun copyFrame() {
            if (ticket != generation) return
            try {
                PixelCopy.request(window, bounds, frame, { begin(it == PixelCopy.SUCCESS) }, root.handler)
            } catch (_: IllegalArgumentException) {
                begin(false)
            }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            root.viewTreeObserver.registerFrameCommitCallback { copyFrame() }
            root.invalidate()
        } else root.postOnAnimation { copyFrame() }
        root.postDelayed({ begin(false) }, 125L)
    }

    fun finish() {
        if (!running) return
        ++generation
        running = false
        pending = null
        incoming?.turn(null, 1f)
        incoming = null
        animator?.removeAllListeners()
        animator?.cancel()
        animator = null
        layer?.let { root.removeView(it) }
        layer = null
        board.alpha = 1f
        board.translationX = 0f
    }
}
