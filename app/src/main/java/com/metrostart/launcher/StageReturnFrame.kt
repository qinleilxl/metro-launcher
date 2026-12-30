package com.metrostart.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.PixelCopy
import android.view.Surface
import android.view.TextureView
import android.view.View
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One transient, downsampled frame of this pane's non-secure display. Never
 * save it in the activity state, a tile, or the system's recent-task history. */
internal class StageReturnFrame(private val host: View) {
    private var frame: Bitmap? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val bounds = RectF()
    private var ticket = 0
    private var verified = false
    private var presented = false
    private var detachedTimestamp = 0L
    private val expire = Runnable { clear() }
    var showing = false
        private set

    fun capture(texture: TextureView, rail: Boolean) {
        if (showing) return
        clear()
        val source = texture.surfaceTexture ?: return
        val handler = host.handler ?: return
        val w = texture.width
        val h = texture.height
        if (minOf(w, h) <= 0) return
        // Less than 5 MiB total for a main pane and seven cards.
        val scale = minOf(1.0, sqrt((if (rail) 80_000.0 else 600_000.0) / w / h))
        val bitmap = Bitmap.createBitmap((w * scale).roundToInt().coerceAtLeast(1),
            (h * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val request = ticket
        val surface = Surface(source)
        try {
            PixelCopy.request(surface, bitmap, { result ->
                surface.release()
                if (request == ticket && result == PixelCopy.SUCCESS) frame = bitmap
                else bitmap.recycle()
            }, handler)
        } catch (_: IllegalArgumentException) {
            surface.release()
            bitmap.recycle()
        }
    }

    fun show(texture: TextureView) {
        ++ticket
        if (frame == null) return
        // A retained SurfaceTexture can send a layer update for the last
        // buffer it held before detach. That update isn't the new producer.
        detachedTimestamp = texture.surfaceTexture?.timestamp ?: 0L
        showing = true
        verified = false
        presented = false
        host.removeCallbacks(expire)
        host.postDelayed(expire, 5500L)
        host.invalidate()
    }

    fun confirmed(waitForFrame: Boolean) {
        if (!showing) return
        verified = true
        if (!waitForFrame || presented) return clear()
        // The activity can be ready well before a resumed virtual display
        // posts its first frame. This timeout only covers a stalled producer.
        host.removeCallbacks(expire)
        host.postDelayed(expire, 2000L)
    }

    fun presented(timestamp: Long) {
        if (!showing || presented) return
        if (timestamp == 0L || timestamp == detachedTimestamp) return
        presented = true
        if (verified) clear()
    }

    fun draw(canvas: Canvas, texture: TextureView) {
        if (!showing) return
        val image = frame ?: return
        val w = texture.width * texture.scaleX
        val left = texture.translationX
        bounds.set(left, 0f, left + w, w * image.height / image.width)
        canvas.drawBitmap(image, null, bounds, paint)
    }

    fun clear() {
        ++ticket
        host.removeCallbacks(expire)
        frame = null
        verified = false
        presented = false
        if (showing) host.invalidate()
        showing = false
    }
}
