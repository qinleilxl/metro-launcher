package com.metrostart.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.roundToLong

/** Interrupt a turn at its current angle. A cancelled turn never runs its completion. */
internal class FloatingMotion(
    private val context: Context, private val speed: String, private val frame: (Float) -> Unit
) {
    private var clock: ValueAnimator? = null
    private var value = 0f
    val running get() = clock != null

    fun cancel() {
        clock?.apply { removeAllListeners(); cancel() }
        clock = null
    }

    fun set(v: Float) {
        cancel()
        applyFrame(v)
    }

    private fun applyFrame(v: Float) {
        value = v
        frame(v)
    }

    fun turn(target: Float, ms: Long, done: () -> Unit = {}) = animate(target, ms, false, done)

    fun move(target: Float, ms: Long, done: () -> Unit = {}) = animate(target, ms, true, done)

    private fun animate(target: Float, ms: Long, reversible: Boolean, done: () -> Unit) {
        cancel()
        val still = context.getSharedPreferences("metro.v1", Context.MODE_PRIVATE).getBoolean("reduceMotion", false)
        val time = if (still) 0L else MotionTempo(context, speed).duration(
            (ms * abs(target - value)).roundToLong(), true)
        if (time == 0L || value == target) {
            applyFrame(target)
            done()
            return
        }
        val animation = ValueAnimator.ofFloat(value, target).apply {
            duration = time
            interpolator = when {
                reversible -> PathInterpolator(.24f, .44f, .28f, 1f)
                target > value -> PathInterpolator(.16f, .72f, .26f, 1f)
                else -> PathInterpolator(.46f, 0f, .78f, .42f)
            }
            addUpdateListener { applyFrame(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    clock = null
                    done()
                }
            })
        }
        clock = animation
        animation.start()
    }
}

/** Keep the split-pane actions in a compact capsule over the live app. */
internal class FloatingMenu(context: Context) : FrameLayout(context) {
    private val bar = context.windowToolbar()
    private val motion = FloatingMotion(context, "pageSpeed") { value ->
        alpha = value
        bar.translationY = context.dp(6) * (1f - value)
        bar.scaleX = .91f + .09f * value
        bar.scaleY = bar.scaleX
    }
    private var open = false

    init {
        visibility = GONE
        setBackgroundColor(0x26000000)
        setOnClickListener { hide() }
        addView(bar, LayoutParams(AUTO, context.dp(44), Gravity.CENTER).apply {
            setMargins(context.dp(6), 0, context.dp(6), 0)
        })
        style()
    }

    fun action(icon: WindowIcon, run: () -> Unit): WindowButton {
        val button = WindowButton(context, icon) {
            if (open) {
                hide()
                run()
            }
        }
        bar.addView(button, android.widget.LinearLayout.LayoutParams(context.dp(41), FILL, 1f))
        return button
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        style()
    }

    private fun style() {
        bar.layoutParams = (bar.layoutParams as LayoutParams).apply {
            height = context.dp(44)
            setMargins(context.dp(6), 0, context.dp(6), 0)
        }
        bar.pad(2, 0)
        bar.elevation = context.dp(7).toFloat()
        (bar.background as? GradientDrawable)?.apply {
            setColor(0xf719191c.toInt())
            cornerRadius = context.dp(22).toFloat()
            setStroke(context.dp(1), 0x4dffffff)
        }
        repeat(bar.childCount) { index ->
            val button = bar.getChildAt(index)
            button.layoutParams = button.layoutParams.apply { width = context.dp(41) }
        }
    }

    fun toggle() {
        if (open) return hide()
        open = true
        visibility = VISIBLE
        motion.move(1f, 185L)
    }

    fun hide() {
        if (!open) return
        open = false
        motion.move(0f, 115L) { visibility = GONE }
    }

    fun reset() {
        open = false
        motion.set(0f)
        visibility = GONE
    }
}
