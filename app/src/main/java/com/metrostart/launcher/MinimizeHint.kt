package com.metrostart.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.widget.FrameLayout
import android.widget.TextView

/** A live preview of the window shrinking towards its docking edge. */
internal class MinimizeHint(context: Context) : FrameLayout(context) {
    private val pull = WindowSizing.MinimizePull()
    private val scrim = Paint()
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private var accent = context.windowAccent
    private var progress = 0f
    private var active = false
    private var ready = 0f
    private var reduce = false
    private var onPull: (Float) -> Unit = {}
    private val instruction = caption(tr("继续内拖可最小化"))
    private val confirmation = caption(tr("松手最小化"))
    private val motion = FloatingMotion(context, "pageSpeed") {
        alpha = it
        applyPull()
    }
    private val confirm = FloatingMotion(context, "pageSpeed") {
        ready = it
        instruction.alpha = 1f - it
        confirmation.alpha = it
        val dy = context.dp(5) * if (reduce) 0f else 1f
        instruction.translationY = -dy * it
        confirmation.translationY = dy * (1f - it)
        invalidate()
    }
    private val arm = Runnable { if (active && isAttachedToWindow) update(progress) }
    val armed get() = pull.armed
    var dockLeft = false

    init {
        setWillNotDraw(false)
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        visibility = GONE
        motion.set(0f)
        confirm.set(0f)
        style()
    }

    fun setOnPull(listener: (Float) -> Unit) { onPull = listener }

    private fun caption(value: String) = TextView(context).also {
        it.text = value
        it.setTextColor(Color.WHITE)
        it.gravity = Gravity.CENTER
        it.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        it.fitLine(10, 14)
        addView(it)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        style()
    }

    private fun style() {
        for (label in listOf(instruction, confirmation)) {
            label.layoutParams = LayoutParams(FILL, context.dp(30), Gravity.CENTER).apply {
                setMargins(context.dp(6), 0, context.dp(6), 0)
            }
            label.setShadowLayer(context.dp(4).toFloat(), 0f, 1f, 0x99000000.toInt())
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val offset = minOf(context.dp(36), height / 4)
        instruction.offsetTopAndBottom(offset)
        confirmation.offsetTopAndBottom(offset)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        scrim.shader = RadialGradient(w * .5f, h * .5f, maxOf(w, h, 1) * .63f,
            0xe411161d.toInt(), 0x600a0e14, Shader.TileMode.CLAMP)
    }

    private fun applyPull() {
        onPull(if (reduce) 0f else progress * alpha)
        invalidate()
    }

    fun update(value: Float) {
        if (value <= 0f) return reset()
        removeCallbacks(arm)
        val wasArmed = armed
        progress = value.coerceIn(0f, 1f)
        val wait = pull.update(progress, SystemClock.uptimeMillis())
        if (wait > 0L) postDelayed(arm, wait)
        if (!active) {
            reduce = !ValueAnimator.areAnimatorsEnabled() ||
                context.getSharedPreferences("metro.v1", Context.MODE_PRIVATE).getBoolean("reduceMotion", false)
            accent = context.windowAccent.takeIf { Color.luminance(it) > .16f } ?: 0xff62c8ff.toInt()
            visibility = VISIBLE
            motion.move(1f, 145L)
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        if (!active || armed != wasArmed) {
            contentDescription = if (armed) confirmation.text else instruction.text
            confirm.move(if (armed) 1f else 0f, 135L)
            if (armed) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
        active = true
        applyPull()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrim)
        val d = minOf(resources.displayMetrics.density, width / 80f, height / 108f)
        val p = progress + (1f - progress) * ready
        canvas.save()
        canvas.translate(width * .5f, height * .5f - 13f * d)
        canvas.scale(d, d)
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = 2.25f
        ink.color = 0x40ffffff
        canvas.drawCircle(0f, 0f, 30f, ink)
        ink.color = accent
        canvas.drawArc(-30f, -30f, 30f, 30f, -90f, 360f * p, false, ink)

        // The miniature glides to the same edge as the actual live thumbnail.
        val side = if (dockLeft) -1f else 1f
        val x = side * 8f * p
        val w = 10f - 4f * p
        val h = 15f - 6f * p
        ink.strokeWidth = 1.8f
        ink.color = Color.WHITE
        ink.alpha = (160f * p).toInt()
        canvas.drawLine(side * 18f, -11f, side * 18f, 11f, ink)
        ink.color = Color.WHITE
        canvas.drawRoundRect(x - w, -h, x + w, h, 2.6f, 2.6f, ink)
        ink.style = Paint.Style.FILL
        ink.color = accent
        ink.alpha = (255f * ready).toInt()
        canvas.drawRoundRect(x - w + 1f, -h + 1f, x + w - 1f, h - 1f, 1.6f, 1.6f, ink)
        ink.color = Color.WHITE
        ink.strokeWidth = 1.6f
        canvas.drawLine(x - w * .38f, -h + 4f, x + w * .38f, -h + 4f, ink)
        canvas.restore()
    }

    fun reset(immediate: Boolean = false) {
        removeCallbacks(arm)
        pull.update(0f, 0L)
        if (!active && !immediate) return
        active = false
        fun finish() {
            progress = 0f
            visibility = GONE
            confirm.set(0f)
        }
        if (immediate) {
            motion.set(0f)
            finish()
        } else motion.move(0f, 135L, ::finish)
    }

    override fun onDetachedFromWindow() {
        reset(immediate = true)
        super.onDetachedFromWindow()
    }
}
