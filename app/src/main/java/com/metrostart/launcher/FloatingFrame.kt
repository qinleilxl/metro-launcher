package com.metrostart.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout

/** Two independent outlines. The app's top corners start below the grip,
 * then meet the outside corners as the grip disappears into the thumbnail. */
internal class FloatingFrame(context: Context) : FrameLayout(context) {
    private val shell = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var radius = 0f
    private var inner = 0f
    private var density = resources.displayMetrics.density

    val content = FrameLayout(context).apply {
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(view.paddingLeft, view.paddingTop, view.width - view.paddingRight,
                    view.height - view.paddingBottom, inner)
            }
        }
    }

    init {
        isMotionEventSplittingEnabled = false
        setWillNotDraw(false)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
        addView(content, LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
    }

    fun style(area: WindowSizing.Area) {
        density = area.density
        content.setPadding(area.edge, area.rail, area.edge, area.edge)
        shell.shader = LinearGradient(0f, 0f, 0f, area.rail * 1.2f,
            0xff28292d.toInt(), 0xff17181b.toInt(), Shader.TileMode.CLAMP)
        elevation = 12f * density
        invalidate()
    }

    // The frame and app are transformed separately. Keep the rim thin and
    // the corner radii legible even when the live surface is scaled way down.
    fun round(progress: Float, appScale: Float) {
        val screenRadius = (12f - 4f * progress) * density
        radius = screenRadius / minOf(scaleX, scaleY)
        inner = (screenRadius - content.paddingLeft) / appScale
        rim.strokeWidth = ((.9f - .18f * progress) * density).coerceAtLeast(1f) / minOf(scaleX, scaleY)
        invalidateOutline()
        content.invalidateOutline()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rim.shader = LinearGradient(0f, 0f, 0f, h.coerceAtLeast(1).toFloat(),
            0x78ffffff, 0x42ffffff, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, shell)
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val inset = rim.strokeWidth * .5f
        canvas.drawRoundRect(inset, inset, width - inset, height - inset, radius - inset, radius - inset, rim)
    }
}
