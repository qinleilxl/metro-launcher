package com.metrostart.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.PixelCopy
import android.view.Surface
import android.view.TextureView
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Some window managers animate every virtual display size change with a
 * rotation screenshot. Even a correctly sized buffer then contains several
 * overlapping copies of the navigation bar. Cover discrete layout changes
 * and IME transitions, but never hide live reflows during a divider drag.
 */
internal class StageResizeFrame(private val texture: TextureView, private val invalidate: () -> Unit) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var frame: Bitmap? = null
    private var capturedWidth = 0f
    private var ticket = 0
    private var active = false
    private var target: WindowSizing.Buffer? = null
    private var growing = false
    private var pending: (() -> Unit)? = null
    val preparing get() = pending != null
    private val resume = Runnable {
        val update = pending
        pending = null
        update?.invoke()
    }
    private var waitingForIme = false
    private var previousTimestamp = 0L
    enum class Kind { IME, STACK, TABLET, PORTRAIT }
    private var kind = Kind.IME
    private val stacked get() = kind != Kind.IME
    private val tablet get() = kind == Kind.TABLET || kind == Kind.PORTRAIT
    private var readyAt = 0L
    private var hasNewFrame = false
    private var revealDeadline = 0L
    private val background = Paint().apply { color = 0xff171717.toInt() }
    private val release = Runnable { clear() }

    // Sample only the app's background on DOWN, before the first MOVE can
    // expose rows below the existing texture. No readback on the UI thread.
    fun sampleEdge() {
        if (active) return
        readEdge {
            background.color = it.getPixel(0, 14)
            invalidate()
        }
    }

    private fun readEdge(receive: (Bitmap) -> Unit) {
        val source = texture.surfaceTexture ?: return
        val surface = Surface(source)
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val request = ticket
        try {
            PixelCopy.request(surface, bitmap, { result ->
                surface.release()
                if (result == PixelCopy.SUCCESS && request == ticket) receive(bitmap)
                bitmap.recycle()
            }, texture.handler)
        } catch (_: IllegalArgumentException) {
            surface.release()
            bitmap.recycle()
        }
    }

    // Size changes must not replace the producer buffer before its
    // cover arrives. A failed or slow copy must never stall the display.
    fun prepare(size: WindowSizing.Buffer, kind: Kind, update: () -> Unit): Boolean {
        if (active && target == size && this.kind == kind) return !preparing
        // A reversal or UP can overtake the first display transaction. Reuse
        // its clean pre-drag frame rather than copying a system transition.
        val reuse = active && (frame != null || preparing)
        if (!reuse) clear()
        target = size
        this.kind = kind
        growing = size.height > texture.height
        previousTimestamp = texture.surfaceTexture?.timestamp ?: 0L
        hasNewFrame = false
        texture.removeCallbacks(settledFrame)
        texture.removeCallbacks(release)
        // A vendor IME can finish its inset callback before its surface
        // reaches the editor. On exit the compositor may leave the short
        // task over a fully drawn lower half for a second transaction.
        val now = SystemClock.uptimeMillis()
        readyAt = now + when {
            stacked -> 235L
            growing -> 320L
            else -> 260L
        }
        revealDeadline = now + 460L
        // Bound the wait even for a static app that submits no more frames.
        texture.postDelayed(release, when {
            tablet -> 1100L
            stacked -> 900L
            else -> 600L
        })
        if (!reuse) {
            pending = update
            texture.postDelayed(resume, 125L)
            capture()
        }
        return !preparing
    }

    private fun capture() {
        val source = texture.surfaceTexture
        val w = texture.width
        val h = texture.height
        if (source == null || minOf(w, h) <= 0) return clear()
        capturedWidth = w * texture.scaleX
        active = true
        val request = ++ticket
        // Copy only this non-secure virtual display, never the activity,
        // other slots or system UI. Limit temporary memory to about 6 MiB.
        val scale = minOf(1.0, sqrt(1_500_000.0 / w / h))
        val bitmap = Bitmap.createBitmap((w * scale).roundToInt().coerceAtLeast(1),
            (h * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val surface = Surface(source)
        try {
            PixelCopy.request(surface, bitmap, { result ->
                surface.release()
                if (ticket != request || !preparing) {
                    bitmap.recycle()
                    return@request
                }
                if (result == PixelCopy.SUCCESS) {
                    // A bottom input bar may have a different colour from the page.
                    val row = if (stacked) bitmap.height * 9 / 10 else bitmap.height * 2 / 3
                    background.color = bitmap.getPixel(bitmap.width / 32, row)
                    frame = bitmap
                    invalidate()
                } else bitmap.recycle()
                texture.removeCallbacks(resume)
                resume.run()
            }, texture.handler)
        } catch (_: IllegalArgumentException) {
            surface.release()
            bitmap.recycle()
            clear()
        }
    }

    fun keyboardMoving(moving: Boolean) {
        if (waitingForIme == moving) return
        waitingForIme = moving
        if (!active || stacked) return
        if (moving) texture.removeCallbacks(settledFrame)
        else if (hasNewFrame) checkImeFrame()
    }

    // A static app may finish repainting before the IME stops. Remember
    // that buffer instead of waiting for two additional frames after onEnd.
    fun presented(surface: SurfaceTexture) {
        if (!active || preparing || texture.height != target?.height || texture.width != target?.width) return
        if (stacked) {
            // The display compositor may animate multiple old, letterboxed
            // frames in a correctly sized buffer. Wait for the burst to end.
            // A first, still-short frame can precede that burst by several
            // hundred ms. A separate timeout covers video and static apps.
            val now = SystemClock.uptimeMillis()
            if (tablet) {
                val timestamp = surface.timestamp
                if (timestamp == 0L || timestamp == previousTimestamp) return
                previousTimestamp = timestamp
                // Four display transactions can queue behind a slow app.
                // Start the quiet period at the first latched frame, not at
                // the finger lift. Bound it for animated content and video.
                if (!hasNewFrame) {
                    hasNewFrame = true
                    readyAt = now + 340L
                    revealDeadline = now + 750L
                }
            }
            texture.removeCallbacks(settledFrame)
            val at = maxOf(readyAt, now + 145L)
            val reveal = if (tablet) minOf(at, revealDeadline) else at
            texture.postOnAnimationDelayed(settledFrame, (reveal - now).coerceAtLeast(0L))
        } else {
            val timestamp = surface.timestamp
            if (timestamp == 0L || timestamp == previousTimestamp) return
            if (hasNewFrame && !growing) return
            previousTimestamp = timestamp
            hasNewFrame = true
            if (!waitingForIme) checkImeFrame()
        }
    }

    private fun checkImeFrame() {
        texture.removeCallbacks(settledFrame)
        // A populated bottom edge alone doesn't mean the old, short task
        // has disappeared. Wait for the resize burst to finish, bounded for
        // a cursor, live video or another app that never goes idle.
        val now = SystemClock.uptimeMillis()
        val at = if (growing) maxOf(readyAt, minOf(now + 64L, revealDeadline)) else readyAt
        texture.postOnAnimationDelayed(settledFrame, (at - now).coerceAtLeast(0L))
    }

    private val settledFrame = Runnable {
        val expected = target
        val timestamp = previousTimestamp
        if (!stacked && waitingForIme) return@Runnable
        if (!stacked && !growing) clear()
        else if (background.color and 0xf0f0f0 == 0) clear()
        else readEdge { sample ->
            val stable = timestamp == previousTimestamp || SystemClock.uptimeMillis() >= revealDeadline
            if (expected == target && (stacked || !waitingForIme) && stable) {
                val bottom = (0..15).any { sample.getPixel(it, 15) and 0xf0f0f0 != 0 }
                val right = !tablet || (0..15).any { sample.getPixel(15, it) and 0xf0f0f0 != 0 }
                if (bottom && right) clear()
                else if (!stacked) hasNewFrame = false
            }
        }
    }

    // Swap in one frame. Blending two heights duplicates anchored controls
    // (notably the chat composer) and flashes when the body scrolls.
    fun draw(canvas: Canvas, width: Int, height: Int, fitHeight: Int? = null, liveDivider: Boolean = false) {
        val image = frame
        if (image == null) {
            if (liveDivider || kind == Kind.TABLET && active) {
                val right = texture.width * texture.scaleX
                if (right < width) canvas.drawRect(right, 0f, width.toFloat(), height.toFloat(), background)
            }
            if (liveDivider || preparing) {
                val edge = texture.height * texture.scaleY
                if (edge < height) canvas.drawRect(0f, edge, width.toFloat(), height.toFloat(), background)
            }
            return
        }
        // Match the live texture's preview transform across the resize IPC.
        val scale = when {
            fitHeight != null -> WindowResize.scale(width, fitHeight, image.width, image.height, true)
            tablet -> WindowResize.tabletScale(width, height, image.width, image.height,
                kind == Kind.PORTRAIT, capturedWidth)
            else -> WindowResize.widthScale(width, image.width)
        }
        if (kind == Kind.PORTRAIT || fitHeight != null) canvas.drawColor(0xff171717.toInt())
        else if (tablet) canvas.drawColor(background.color)
        else if (scale * image.height < height) {
            // The short frame ends at the old keyboard edge. Extend only its
            // background while the keyboard uncovers the newly exposed rows.
            canvas.drawRect(0f, scale * image.height, width.toFloat(), height.toFloat(), background)
        }
        canvas.save()
        if (kind != Kind.TABLET) canvas.translate((width - scale * image.width) * .5f, 0f)
        canvas.scale(scale, scale)
        canvas.drawBitmap(image, 0f, 0f, paint)
        canvas.restore()
    }

    fun clear() {
        texture.removeCallbacks(resume)
        texture.removeCallbacks(release)
        texture.removeCallbacks(settledFrame)
        pending = null
        kind = Kind.IME
        target = null
        if (!active) return
        ++ticket
        active = false
        frame = null
        invalidate()
    }
}
