package com.metrostart.launcher

import android.graphics.Canvas
import android.graphics.Matrix
import kotlin.math.cos
import kotlin.math.sin

/** METROV liveTileAnimationType names. Both the chooser and the real tiles use this renderer. */
internal val liveStyles by Localized { linkedMapOf(
    "flip" to tr("翻转"), "flipHorizontal" to tr("水平翻转"),
    "peekUp" to tr("向上探出"), "peekDown" to tr("向下探出"),
    "peekLeft" to tr("向左探出"), "peekRight" to tr("向右探出"),
    "fade" to tr("淡变"), "zoom" to tr("缩放"), "cardSlide" to tr("卡片滑动"), "none" to tr("无动画")
) }

/** Operates only on the tile's contents. The wallpaper and the holder's 3D gesture stay in place. */
internal class LiveTransition {
    private val projection = Matrix()
    private val values = FloatArray(9)
    private fun ease(t: Float) = t * t * (3f - 2f * t)

    // Project a plane about its centre. At the edge switch faces without mirroring the text.
    private fun turn(c: Canvas, w: Float, h: Float, horizontal: Boolean, angle: Float) {
        val depth = sin(angle) / (maxOf(w, h) * 2.9f)
        val scale = cos(angle)
        values[0] = if (horizontal) scale else 1f
        values[4] = if (horizontal) 1f else scale
        values[6] = if (horizontal) depth else 0f
        values[7] = if (horizontal) 0f else -depth
        values[8] = 1f
        projection.setValues(values)
        c.translate(w / 2, h / 2)
        c.concat(projection)
        c.translate(-w / 2, -h / 2)
    }

    /** Draw the old face (false), new face (true), or both where a transition needs them. */
    fun draw(c: Canvas, w: Float, h: Float, style: String, fraction: Float, face: (Boolean) -> Unit) {
        if (fraction >= 1f || style == "none") return face(true)
        if (fraction <= 0f) return face(false)
        val t = ease(fraction)
        val save = c.save()
        c.clipRect(0f, 0f, w, h)
        when (style) {
            "peekUp", "peekDown", "peekLeft", "peekRight" -> {
                val x = when (style) { "peekLeft" -> -w; "peekRight" -> w; else -> 0f }
                val y = when (style) { "peekUp" -> -h; "peekDown" -> h; else -> 0f }
                for (i in 0..1) {
                    c.save()
                    c.translate((t - i) * x, (t - i) * y)
                    c.clipRect(0f, 0f, w, h)
                    face(i == 1)
                    c.restore()
                }
            }
            "fade", "zoom" -> {
                for (i in 0..1) {
                    val alpha = if (i == 1) t else 1f - t
                    val size = if (style == "zoom") .7f + .3f * alpha else 1f
                    c.saveLayerAlpha(0f, 0f, w, h, (alpha * 255).toInt())
                    if (size != 1f) c.scale(size, size, w/2, h/2)
                    face(i == 1)
                    c.restore()
                }
            }
            "cardSlide" -> {
                c.save()
                c.clipRect(0f, (1f - t) * h, w, h)
                val size = .86f + .14f * t
                c.scale(size, size, w/2, h/2)
                face(true)
                c.restore()
                c.translate(0f, -h * t)
                c.clipRect(0f, 0f, w, h)
                face(false)
            }
            else -> {
                val next = fraction >= .5f
                val angle = (if (next) 1f - t else -t) * Math.PI.toFloat()
                if (kotlin.math.abs(angle) < 1.5707f) {
                    turn(c, w, h, style == "flipHorizontal", angle)
                    face(next)
                }
            }
        }
        c.restoreToCount(save)
    }

    companion object {
        fun duration(style: String) = when (style) {
            "flip", "flipHorizontal" -> 560L
            "zoom", "fade" -> 370L
            "none" -> 0L
            else -> 460L
        }
    }
}
