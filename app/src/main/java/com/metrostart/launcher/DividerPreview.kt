package com.metrostart.launcher

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.View
import kotlin.math.roundToInt

/** One opaque preview per changing pane. No app screenshots or per-MOVE copies. */
internal class DividerPreview(private val host: View, component: String) {
    private val icon = SplitIcon(host.context).apply {
        copy = AppInstance.secondary(component)
        setImageResource(R.drawable.g_apps)
    }
    private var opacity = 0f
    private val light = Paint()
    private val fade = FloatingMotion(host.context, "pageSpeed") {
        opacity = it
        host.invalidate()
    }
    private var committed: Long? = null
    private var previousFrame: Long? = null
    private var firstFrame: Long? = null
    private var lastFrame: Long? = null
    val visible get() = opacity > 0f

    fun bind(image: Drawable) {
        icon.setImageDrawable(image)
        if (visible) host.invalidate()
    }

    fun show() {
        if (committed != null) {
            host.removeCallbacks(reveal)
            committed = null
        }
        if (opacity != 1f || fade.running) fade.set(1f)
    }

    fun submitted(timestamp: Long) {
        if (!visible || committed != null) return
        previousFrame = timestamp
        firstFrame = null
        lastFrame = null
    }

    fun presented(timestamp: Long) {
        if (previousFrame == null || timestamp <= 0L || previousFrame == timestamp) return
        previousFrame = timestamp
        lastFrame = SystemClock.uptimeMillis()
        if (firstFrame != null) return
        firstFrame = lastFrame
        // Replace the static-producer timeout as soon as we see new pixels.
        if (committed != null && !fade.running) {
            host.removeCallbacks(reveal)
            reveal.run()
        }
    }

    // Called once the latest resize returns, or if a reversal undoes the
    // entire gesture. An uninterrupted slow drag must never restart this wait.
    fun ready() {
        if (!visible || committed != null) return
        committed = SystemClock.uptimeMillis()
        reveal.run()
    }

    private val reveal = object : Runnable {
        override fun run() {
            val start = committed ?: return
            val delay = if (previousFrame == null) 0L
                else WindowResize.revealDelay(SystemClock.uptimeMillis(), start, firstFrame, lastFrame)
            if (delay > 0) host.postDelayed(this, delay)
            else fade.turn(0f, 125L) { reset() }
        }
    }

    fun clear() {
        if (visible || fade.running) fade.set(0f)
        reset()
    }

    private fun reset() {
        host.removeCallbacks(reveal)
        committed = null
        previousFrame = null
        firstFrame = null
        lastFrame = null
    }

    fun draw(canvas: Canvas) {
        if (!visible) return
        val alpha = (opacity * 255f).roundToInt()
        canvas.drawARGB(alpha, 25, 27, 30)
        val side = minOf(host.context.dp(52), minOf(host.width, host.height) / 2)
        if (side <= 0) return
        if (icon.width != side || icon.isLayoutRequested) {
            val spec = View.MeasureSpec.makeMeasureSpec(side, View.MeasureSpec.EXACTLY)
            icon.measure(spec, spec)
            icon.layout(0, 0, side, side)
            // Separate dark artwork from the surrounding charcoal surface.
            light.shader = RadialGradient(side * .5f, side * .5f, side * 1.35f,
                0x38ffffff, 0x00ffffff, Shader.TileMode.CLAMP)
        }
        val saved = canvas.save()
        canvas.translate((host.width - side) * .5f, (host.height - side) * .5f)
        light.alpha = alpha
        canvas.drawCircle(side * .5f, side * .5f, side * 1.35f, light)
        if (alpha < 255) canvas.saveLayerAlpha(0f, 0f, side.toFloat(), side.toFloat(), alpha)
        icon.draw(canvas)
        canvas.restoreToCount(saved)
    }
}
