package com.metrostart.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.SweepGradient
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.graphics.drawable.LayerDrawable
import android.util.LruCache
import kotlin.math.roundToInt

/** Measure once, then draw the original artwork at the actual size of each view. */
private fun measureIcon(source: Drawable, viewport: IconLayout?): IconLayout? {
    val size = 96
    val frame = viewport?.frame?.run { ImageFrame(left * size, top * size, width * size, height * size) }
        ?: ImageCrop().frame(source.intrinsicWidth.takeIf { it > 0 } ?: size,
        source.intrinsicHeight.takeIf { it > 0 } ?: size, size, size, fit = true)
    val old = source.copyBounds()
    val sample = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    try {
        source.setBounds(frame.left.roundToInt(), frame.top.roundToInt(),
            (frame.left + frame.width).roundToInt(), (frame.top + frame.height).roundToInt())
        source.draw(Canvas(sample))
        val pixels = IntArray(size * size)
        sample.getPixels(pixels, 0, size, 0, 0, size, size)
        if (pixels.all { it ushr 24 == 255 }) return viewport ?: IconLayout()
        return legacyIconLayout(pixels, size, frame)
    } finally {
        source.bounds = old
        sample.recycle()
    }
}

/** Round native icon plates while preserving the silhouette of transparent artwork. */
internal class AppSourceIcon private constructor(
    source: Drawable, val percent: Int, private val layout: IconLayout?
) : DrawableWrapper(source) {
    private val mask = if (layout?.hasPlate == true) Path() else null
    // Keep the contour visible when a white (or black) plate blends into the list.
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x40808080
    }
    private val backing = layout?.rim?.takeIf { it.isNotEmpty() }?.let { Paint().apply { color = it.first() } }
    private val intrinsicSide = maxOf(source.intrinsicWidth, source.intrinsicHeight, 96)
    private var iconAlpha = 255

    override fun getIntrinsicWidth() = intrinsicSide
    override fun getIntrinsicHeight() = intrinsicSide
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    // LayerDrawable reports the alpha of its first layer, which may be a fully
    // transparent adaptive background. Fade the composed icon as a whole.
    override fun getAlpha() = iconAlpha
    override fun setAlpha(alpha: Int) {
        if (iconAlpha == alpha) return
        iconAlpha = alpha
        invalidateSelf()
    }

    override fun onBoundsChange(bounds: Rect) {
        if (layout == null) return super.onBoundsChange(bounds)
        val side = minOf(bounds.width(), bounds.height()).toFloat()
        val x = bounds.exactCenterX() - side / 2
        val y = bounds.exactCenterY() - side / 2
        mask?.apply {
            val radius = side * .12f
            // The outer half of the stroke is clipped by the same mask.
            edge.strokeWidth = 2f * maxOf(1f, side * .012f)
            rewind()
            addRoundRect(x, y, x + side, y + side, radius, radius, Path.Direction.CW)
        }
        if (layout.rim.size > 1) {
            backing?.shader = SweepGradient(bounds.exactCenterX(), bounds.exactCenterY(), layout.rim.toIntArray(), null)
        }
        with(layout.frame) {
            drawable?.setBounds((x + left * side).roundToInt(), (y + top * side).roundToInt(),
                (x + (left + width) * side).roundToInt(), (y + (top + height) * side).roundToInt())
        }
    }

    override fun draw(canvas: Canvas) {
        if (iconAlpha == 0) return
        val save = if (iconAlpha == 255) canvas.save() else with(bounds) {
            canvas.saveLayerAlpha(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(), iconAlpha)
        }
        try {
            if (mask != null) canvas.clipPath(mask) else if (layout != null) canvas.clipRect(bounds)
            backing?.let {
                it.colorFilter = drawable?.colorFilter
                canvas.drawRect(bounds, it)
            }
            super.draw(canvas)
            if (mask != null) canvas.drawPath(mask, edge)
        } finally {
            canvas.restoreToCount(save)
        }
    }

    companion object {
        private val viewport = AdaptiveIconDrawable.getExtraInsetFraction().let { inset ->
            val extent = 1f + 2f * inset
            IconLayout(ImageFrame(-inset, -inset, extent, extent))
        }

        fun create(source: Drawable, percent: Int = 100, cache: LruCache<String, IconLayout>? = null,
                   key: String = ""): AppSourceIcon {
            if (source is AppSourceIcon) return source
            val adaptive = source as? AdaptiveIconDrawable
            val layers = adaptive?.let { runCatching { unmaskedLayers(it) }.getOrNull() }
            val artwork = layers ?: source
            val original = if (layers != null) viewport else null
            // Many adaptive icons ship a transparent background and a pre-masked
            // foreground. Only an opaque color layer guarantees filled corners.
            val layout = if (layers != null && (adaptive?.background as? ColorDrawable)?.alpha == 255) viewport
                else cache?.get(key) ?: runCatching { measureIcon(artwork, original) }.getOrNull()
                    ?.also { cache?.put(key, it) }
            return AppSourceIcon(artwork, percent, layout ?: original ?: IconLayout())
        }

        // Apply the system profile badge after masking so its corners are never cut off.
        fun badged(icon: AppSourceIcon, badge: Drawable): AppSourceIcon =
            if (badge === icon) icon else AppSourceIcon(badge, icon.percent, null)

        // Draw both layers in Android's native viewport, before the device's
        // circle/squircle mask. Cropping a masked bitmap cannot recover corners.
        private fun unmaskedLayers(icon: AdaptiveIconDrawable): LayerDrawable? {
            val parts = listOfNotNull(icon.background, icon.foreground)
            if (parts.isEmpty()) return null
            return LayerDrawable(parts.toTypedArray()).apply {
                paddingMode = LayerDrawable.PADDING_MODE_STACK
            }
        }
    }
}

internal fun Drawable?.scaledIconSide(base: Float, limit: Float, custom: Boolean = false) =
    if (this is AppSourceIcon) IconLibrary.scaledSide(base, percent, limit, custom) else base
