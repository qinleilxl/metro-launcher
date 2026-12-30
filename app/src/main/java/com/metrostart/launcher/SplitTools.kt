package com.metrostart.launcher

import android.content.Context
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlin.math.abs
import kotlin.math.roundToInt

/** One reversible motion for the divider, pane actions and scrim. All bars
 * keep their final layout throughout, including the mirrored stage button. */
internal class SplitTools(context: Context) : FrameLayout(context) {
    private val motion = FloatingMotion(context, "pageSpeed", ::frame)
    private var open = false
    private var progress = 0f
    private val travel = context.dp(14).toFloat()

    // Move the actual rounded background and its outline together. A clip
    // over the final pill would cut off the stroke as its ends travelled.
    private class Capsule(private val pill: Drawable) : DrawableWrapper(pill) {
        var folded = 1f
            set(value) {
                field = value
                onBoundsChange(bounds)
                invalidateSelf()
            }

        override fun onBoundsChange(bounds: Rect) {
            val difference = bounds.width() - bounds.height()
            val inset = (abs(difference) * .5f * folded).roundToInt()
            val x = if (difference > 0) inset else 0
            val y = if (difference < 0) inset else 0
            pill.setBounds(bounds.left + x, bounds.top + y, bounds.right - x, bounds.bottom - y)
        }
    }

    init {
        visibility = GONE
        setBackgroundColor(android.graphics.Color.BLACK)
        setOnClickListener { dismiss() }
    }

    fun show() {
        if (childCount == 0) return
        val divider = getChildAt(0)
        divider.background = Capsule(divider.background)
        open = true
        motion.set(0f)
        visibility = VISIBLE
        motion.move(1f, 220L)
    }

    fun dismiss() {
        if (!open) return
        open = false
        motion.move(0f, 135L) { reset() }
    }

    // A layout change or PixelCopy for the next transition must see a clean board.
    fun reset() {
        open = false
        motion.cancel()
        visibility = GONE
        removeAllViews()
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean =
        !open || progress < .68f || super.onInterceptTouchEvent(event)

    private fun frame(value: Float) {
        progress = value
        background.alpha = (77 * value).roundToInt()
        val divider = getChildAt(0) as? LinearLayout ?: return
        val across = divider.orientation == LinearLayout.HORIZONTAL
        val origin = divider.layoutParams as LayoutParams
        val centreX = origin.leftMargin + origin.width * .5f
        val centreY = origin.topMargin + origin.height * .5f
        val folded = (1f - value) * (1f - value)
        (divider.background as Capsule).folded = folded
        divider.invalidateOutline()
        divider.alpha = (value * 2.5f).coerceAtMost(1f)
        divider.scaleX = .92f + .08f * value
        divider.scaleY = divider.scaleX
        // Each icon tracks its position within the growing pill. Icons
        // near the ends wait until there is room between their neighbours.
        val length = if (across) origin.width - divider.paddingLeft - divider.paddingRight
            else origin.height - divider.paddingTop - divider.paddingBottom
        val step = length.toFloat() / divider.childCount
        val middle = (divider.childCount - 1) * .5f
        for (i in 0 until divider.childCount) {
            val button = divider.getChildAt(i)
            val distance = middle - i
            button.alpha = phase(value, .20f + .26f * abs(distance) / middle.coerceAtLeast(1f))
            val offset = step * distance * folded
            if (across) button.translationX = offset else button.translationY = offset
        }
        for (i in 1 until childCount) {
            val bar = getChildAt(i)
            val box = bar.layoutParams as LayoutParams
            val dx = centreX - (box.leftMargin + box.width * .5f)
            val dy = centreY - (box.topMargin + box.height * .5f)
            // The closest pane joins first. Don't stretch the stagger on long rails.
            val along = if (across) abs(dx) else abs(dy)
            val t = phase(value, .20f + .16f * (along / (12f * travel)).coerceAtMost(1f))
            bar.alpha = t
            bar.scaleX = .90f + .10f * t
            bar.scaleY = bar.scaleX
            if (across) bar.translationY = dy.coerceIn(-travel, travel) * (1f - t)
            else bar.translationX = dx.coerceIn(-travel, travel) * (1f - t)
        }
    }

    private fun phase(value: Float, start: Float) = ((value - start) / (1f - start)).coerceIn(0f, 1f)
}
