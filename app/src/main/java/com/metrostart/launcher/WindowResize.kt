package com.metrostart.launcher

/** The view holds the latest bounds. Only one display operation may be in flight. */
internal object WindowResize {
    // Measure travel on the screen, not in a grip whose origin also moves.
    // Sum absolute distances so a reversal is one burst. The short timeout
    // lets a finger held still expose the updated app without waiting for UP.
    class DividerMotion(private val density: Float, private var previous: Float, start: Long) {
        private var since = start
        private var last = start
        private var distance = 0f
        private var fastUntil = 0L

        fun move(position: Float, time: Long) {
            if (time - last > 80L) {
                since = time
                distance = 0f
            }
            distance += kotlin.math.abs(position - previous) / density
            previous = position
            last = time
            val duration = (time - since).coerceAtLeast(32L)
            val threshold = if (fast(time)) .11f else .16f // dp/ms
            if (distance >= duration * threshold) fastUntil = time + 115L
            if (duration >= 48L) {
                since = time
                distance = 0f
            }
        }

        fun fast(time: Long) = time < fastUntil
        fun remaining(time: Long) = (fastUntil - time).coerceIn(0L, 115L)
    }

    // The display switch may latch one old frame before a burst of system
    // animation frames. Bound the wait for continuous video and static apps.
    fun revealDelay(now: Long, committed: Long, firstFrame: Long?, lastFrame: Long?): Long {
        // On ColorOS a reversal can start the transition well after the first
        // buffer. A quiet gap in those initial frames is not yet the final layout.
        val limit = committed + 650L
        val ready = if (firstFrame == null || lastFrame == null) limit
            else maxOf(committed + 390L, firstFrame + 275L, lastFrame + 110L)
        return (minOf(ready, limit) - now).coerceAtLeast(0L)
    }

    fun changesAxes(previous: WindowSizing.Buffer?, next: WindowSizing.Buffer) =
        previous != null && (previous.width > previous.height) != (next.width > next.height)

    fun widthScale(width: Int, bufferWidth: Int) = width / bufferWidth.coerceAtLeast(1).toFloat()

    // Only rows change during an IME transition. Derive the scale from the
    // normal pane, never a full-height host paired with a still-short buffer.
    fun stageScale(width: Int, fullHeight: Int, full: WindowSizing.Buffer) =
        scale(width, fullHeight, full.width, full.height, false)

    // Near square, a few keyboard pixels can trigger a full Android rotation
    // and a letterboxed rotation screenshot (e.g. Vivo 1260 x 1252). Keep a
    // portrait display within a 4dp tolerance. The keyboard covers the excess
    // bottom padding, without changing the pane width, DPI or touch mapping.
    fun stageSize(width: Int, height: Int, inset: Int, full: WindowSizing.Buffer): WindowSizing.Buffer {
        if (inset <= 0 || height <= inset) return full
        val short = stackSize(width, height - inset, full) ?: return full
        val portrait = full.width + 1
        return if (full.height >= portrait && portrait - short.height in 1..(full.dpi / 40))
            short.copy(height = portrait) else short
    }

    // Android centres a rotated H x W activity in the landscape W x H
    // surface. Reducing H for the keyboard would shrink the visible width
    // quadratically (H² / W). Shorten the logical height instead, stopping
    // one pixel before square so the app never switches orientation.
    fun rotatedStageSize(height: Int, inset: Int, full: WindowSizing.Buffer): WindowSizing.Buffer {
        if (inset <= 0 || height <= 0 || full.width <= full.height) return full
        val rows = kotlin.math.ceil(full.width.toDouble() * (height - inset) / height).toInt()
        return full.copy(width = rows.coerceIn(full.height + 1, full.width))
    }

    fun stackSize(width: Int, height: Int, limit: WindowSizing.Buffer): WindowSizing.Buffer? {
        if (minOf(width, height) < 32) return null
        val rows = kotlin.math.ceil(limit.width.toDouble() * height / width).toInt()
        return limit.copy(height = rows.coerceIn(64, limit.height))
    }

    // The grip moves at display cadence. Give apps time to render between
    // configuration changes, always sampling the latest bounds at dispatch.
    fun delay(dragging: Boolean, now: Long, last: Long, divider: Boolean = false,
              waitingForFrame: Boolean = false): Long {
        if (!dragging) return 0L
        val elapsed = (now - last).coerceAtLeast(0L)
        val interval = if (divider) 50L else 90L
        if (elapsed < interval) return interval - elapsed
        // A resize IPC can finish long before the compositor presents anything.
        // Give a slow pane another frame without holding up its neighbours.
        // A static or paused producer must never stall a continuous drag.
        if (divider && waitingForFrame) return (150L - elapsed).coerceIn(0L, 16L)
        return 0L
    }

    // A divider changes the clip, not the magnification of the last submitted
    // frame. PixelCopy may downsample that frame, so preserve its *displayed*
    // width until the app has rendered into the replacement buffer.
    fun tabletScale(width: Int, height: Int, sourceWidth: Int, sourceHeight: Int,
                    portrait: Boolean, heldWidth: Float): Float =
        if (heldWidth > 0f) heldWidth / sourceWidth.coerceAtLeast(1)
        else scale(width, height, sourceWidth, sourceHeight, portrait)

    // DisplayManager reports the new physical mode before WindowManager
    // removes the previous rotation. Only a *new* quarter turn is a request
    // by the app. Interpreting the old turn twice causes a resize loop.
    class Orientation {
        var rotated = false
            private set
        var portrait = false
            private set
        fun update(turned: Boolean, landscapeMode: Boolean): Boolean {
            if (turned == rotated) return false
            rotated = turned
            if (!turned || portrait == landscapeMode) return false
            portrait = landscapeMode
            return true
        }
    }

    // When Android rotates an app inside a fixed landscape surface it fits
    // H x W into W x H. The usable width then decreases as the pane grows.
    // Keep the short edge and use the widest possible portrait viewport.
    // Make the buffer itself portrait: a narrow drag and the next wide
    // drag then stay in one orientation, without a system rotation movie.
    fun portraitBuffer(short: Int, dpi: Int): WindowSizing.Buffer? {
        val size = WindowSizing.buffer(short, short + 1, dpi, split = true) ?: return null
        // The pixel budget can round both dimensions to 1600 on a large tablet.
        return if (size.width < size.height) size else size.copy(width = size.height - 1)
    }

    // The logical axes are swapped for either quarter turn (Surface rotation).
    fun swappedAxes(rotation: Int) = rotation == 1 || rotation == 3

    // The compositor keeps this projection upright and centres it. Inject
    // coordinates in the logical display, excluding the two inactive margins.
    class Projection(width: Int, height: Int) {
        private val logicalWidth = height.toFloat()
        private val logicalHeight = width.toFloat()
        val scale = minOf(width / logicalWidth, height / logicalHeight)
        val left = (width - logicalWidth * scale) / 2f
        val top = (height - logicalHeight * scale) / 2f
        fun contains(x: Float, y: Float) = x >= left && x < left + logicalWidth * scale &&
            y >= top && y < top + logicalHeight * scale
    }

    // While Android relays the new configuration, keep each dp of the old frame
    // at the intended size. Filling a taller pane by height would zoom the text.
    fun splitScale(width: Int, height: Int, from: WindowSizing.Buffer, to: WindowSizing.Buffer): Float {
        val finalScale = scale(width, height, to.width, to.height, false)
        return finalScale * to.dpi / from.dpi
    }

    // A thumbnail must show the whole app.
    fun scale(width: Int, height: Int, bufferWidth: Int, bufferHeight: Int, thumbnail: Boolean): Float {
        val x = width / bufferWidth.coerceAtLeast(1).toFloat()
        val y = height / bufferHeight.coerceAtLeast(1).toFloat()
        return if (thumbnail) minOf(x, y) else maxOf(x, y)
    }
}
