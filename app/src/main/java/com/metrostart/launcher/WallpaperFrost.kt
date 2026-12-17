package com.metrostart.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.roundToInt

/** Prepare once per wallpaper on the I/O worker. Nothing here receives contact images. */
internal class WallpaperFrost(private val home: HomeActivity) {
    private var source: Bitmap? = null
    private var requested = false
    private var layers: Array<Bitmap>? = null

    fun source(image: Bitmap?) {
        if (image === source) return
        source = image
        requested = false
        layers = null
    }

    fun levels(): Array<Bitmap>? {
        val image = source ?: return null
        if (requested || home.isDestroyed) return layers
        requested = true
        home.io.execute {
            val result = runCatching { build(image) }.getOrNull() ?: return@execute
            home.runOnUiThread {
                if (source === image && !home.isDestroyed) {
                    layers = result
                    home.invalidateFaces()
                }
            }
        }
        return null
    }

    private fun build(image: Bitmap): Array<Bitmap> {
        val ratio = minOf(1f, 448f / maxOf(image.width, image.height))
        val w = maxOf(1, (image.width * ratio).roundToInt())
        val h = maxOf(1, (image.height * ratio).roundToInt())
        val small = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(small).drawBitmap(image, null, RectF(0f,0f,w.toFloat(),h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        val pixels = IntArray(w*h)
        val scratch = IntArray(w*h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        small.recycle()
        // Cumulative radii soften edges gradually and avoid seams between neighbouring cells.
        return Array(FrostBlur.radii.size) { index ->
            FrostBlur.soften(pixels, scratch, w, h, FrostBlur.radii[index])
            Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        }
    }
}
