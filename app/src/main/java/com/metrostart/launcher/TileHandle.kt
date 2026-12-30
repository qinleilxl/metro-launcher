package com.metrostart.launcher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View

/** Shared corner controls. The hit target extends beyond the visible circle. */
internal class TileHandle(private val home: HomeActivity, private val action: Action,
                          private val roundHit: Boolean = false) : View(home) {
    enum class Action { REMOVE, RESIZE, SETTINGS }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 1.5f
    }
    private val gear = if (action == Action.SETTINGS) home.getDrawable(R.drawable.g_settings)?.mutate() else null
    var tileCenter: RingPoint? = null

    init { isFocusable = true }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        // Test the circle only at DOWN. Once captured, a resize
        // gesture can travel freely outside the original circle.
        if (roundHit && event.actionMasked == MotionEvent.ACTION_DOWN &&
            !RingPoint(left + width * .5f, top + height * .5f).acceptsHandle(
                left + event.x, top + event.y, minOf(width, height) * .5f, tileCenter)) return false
        return super.dispatchTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        val diameter = home.dp(33)
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(diameter / 24f, diameter / 24f)
        ink.style = Paint.Style.FILL
        ink.color = if (isPressed) home.accent else Color.BLACK
        canvas.drawCircle(0f, 0f, 11f, ink)
        ink.style = Paint.Style.STROKE
        ink.color = Color.WHITE
        canvas.drawCircle(0f, 0f, 11f, ink)
        if (action == Action.SETTINGS) {
            // Draw the vector at device resolution.
            canvas.restore()
            val radius = home.dp(9)
            gear?.setBounds(width/2-radius, height/2-radius, width/2+radius, height/2+radius)
            gear?.draw(canvas)
            return
        }
        canvas.drawLine(-4.5f, -4.5f, 4.5f, 4.5f, ink)
        if (action == Action.REMOVE) canvas.drawLine(4.5f, -4.5f, -4.5f, 4.5f, ink)
        else repeat(2) {
            canvas.drawLine(-5f, -5f, -5f, 0f, ink)
            canvas.drawLine(-5f, -5f, 0f, -5f, ink)
            canvas.rotate(180f)
        }
        canvas.restore()
    }
}
