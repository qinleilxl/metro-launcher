package com.metrostart.launcher

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import kotlin.math.abs
import kotlin.math.exp

/** Non-touchable, fixed-size corner surface. Only its painted radius changes. */
internal class FloatingCornerTarget(context: Context, private val manager: WindowManager) : View(context) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tint = ArgbEvaluator()
    private var accent = context.windowAccent
    private var close = false
    private var zone: WindowHandleGesture? = null
    private var reveal = 0f
    private var focus = 0f
    private var proximity = 0f
    private var lastFrame = 0L
    private var immediate = false
    private val visibilityMotion = FloatingMotion(context, "pageSpeed") { reveal = it; invalidate() }
    private val focusMotion = FloatingMotion(context, "pageSpeed") { focus = it; invalidate() }

    fun show(target: WindowHandleGesture) {
        clear()
        close = target.close
        val params = LayoutParams(target.size, target.size, LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE or
                LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            if (Build.VERSION.SDK_INT >= 30) {
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                flags = flags or LayoutParams.FLAG_LAYOUT_NO_LIMITS
                if (Build.VERSION.SDK_INT >= 28)
                    layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            x = target.left
            y = target.top
            title = if (close) "Metro Launcher · Close" else "Metro Launcher · Split"
        }
        val color = if (close) 0xffe34036.toInt() else context.windowAccent
        // Keep the white split symbol readable even on light custom accents.
        accent = if (Color.luminance(color) <= .32f) color else
            tint.evaluate(.32f, color, Color.BLACK) as Int
        immediate = !ValueAnimator.areAnimatorsEnabled() ||
            context.getSharedPreferences("metro.v1", Context.MODE_PRIVATE).getBoolean("reduceMotion", false)
        isSelected = false
        lastFrame = 0L
        proximity = 0f
        runCatching { manager.addView(this, params) }.onSuccess {
            zone = target
            visibilityMotion.turn(1f, 155L)
        }
    }

    fun drag(x: Float, y: Float) {
        val target = zone ?: return
        target.drag(x, y)
        if (proximity != target.proximity) invalidate()
        if (target.armed == isSelected) return
        isSelected = target.armed
        if (isSelected) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        focusMotion.move(if (isSelected) 1f else 0f, 105L)
    }

    fun release(x: Float, y: Float): Boolean {
        val accepted = zone?.drop(x, y) == true
        zone = null
        if (parent != null) visibilityMotion.move(0f, if (accepted) 185L else 125L, ::clear)
        return accepted
    }

    fun clear() {
        zone = null
        visibilityMotion.set(0f)
        focusMotion.set(0f)
        if (parent != null) runCatching { manager.removeViewImmediate(this) }
    }

    override fun onDraw(canvas: Canvas) {
        // Track the latest pointer once per frame, preserving position on reversal.
        // Hit testing above always uses the raw finger position.
        val goal = zone?.proximity ?: proximity
        val now = drawingTime
        val dt = (now - lastFrame).coerceIn(1L, 32L)
        proximity = if (immediate || lastFrame == 0L || abs(goal - proximity) < .001f) goal
            else goal + (proximity - goal) * exp(-dt / 22f)
        lastFrame = now
        if (proximity != goal) postInvalidateOnAnimation()

        val radius = width * WindowHandleGesture.radius(proximity) * reveal
        if (radius <= 0f) return
        val unit = minOf(width / 96f, resources.displayMetrics.density)
        val symbol = WindowHandleGesture.glyph(proximity) * reveal
        val cx = if (close) 0f else width.toFloat()
        ink.style = Paint.Style.FILL
        ink.color = tint.evaluate(.20f + .24f * proximity + .56f * focus, 0xff10151b.toInt(), accent) as Int
        ink.alpha = ((226f + 29f * focus) * reveal).toInt()
        canvas.drawCircle(cx, 0f, radius, ink)
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = unit
        ink.color = Color.WHITE
        ink.alpha = (82f * reveal).toInt()
        canvas.drawCircle(cx, 0f, (radius - unit * .5f).coerceAtLeast(0f), ink)
        if (symbol <= 0f) return

        val center = WindowHandleGesture.glyphCenter(radius)
        canvas.save()
        canvas.translate(if (close) center else cx - center, center)
        val scale = WindowHandleGesture.glyphScale(radius, unit * (.72f + .28f * symbol + .08f * focus) * reveal)
        canvas.scale(scale, scale)
        ink.alpha = (255f * symbol).toInt()
        ink.strokeWidth = 1.9f
        val halfHeight = 11f + focus
        if (close) {
            ink.strokeCap = Paint.Cap.ROUND
            canvas.drawRoundRect(-9f, -5.5f + .5f * focus, 9f, halfHeight, 2f, 2f, ink)
            canvas.drawLine(-3f, -1f, -3f, 7f, ink)
            canvas.drawLine(3f, -1f, 3f, 7f, ink)
            // Tilt around the lid's midpoint so the bin stays centred while opening.
            canvas.translate(0f, -.55f * focus)
            canvas.rotate(-9f * focus, 0f, -8f)
            canvas.drawLine(-12f, -8f, 12f, -8f, ink)
            canvas.drawLine(-3f, -11f, 3f, -11f, ink)
        } else {
            val gap = 1.75f + 1.25f * focus
            canvas.drawRoundRect(-12f, -halfHeight, 12f, -gap, 1.5f, 1.5f, ink)
            canvas.drawRoundRect(-12f, gap, 12f, halfHeight, 1.5f, 1.5f, ink)
        }
        canvas.restore()
    }
}
