package com.metrostart.launcher

import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Window bounds are pixels. Use the current display density even after a cover-screen change. */
internal object WindowSizing {
    data class Buffer(val width: Int, val height: Int, val dpi: Int)

    const val MAX_WINDOWS = 8
    // A second board may retain tasks with their output surfaces disconnected.
    const val MAX_PARKED = MAX_WINDOWS

    fun canOpenDisplay(total: Int, attached: Int) =
        total < MAX_WINDOWS + MAX_PARKED && attached < MAX_WINDOWS

    // One real slot doubles as the add card until every slot holds an app.
    fun stageSlots(appCount: Int) = (appCount + 1).coerceIn(2, MAX_WINDOWS)

    fun buffer(w: Int, h: Int, deviceDpi: Int, split: Boolean = false): Buffer? {
        if (minOf(w, h) < 32) return null
        // Cap graphics memory per pane; keep the same aspect ratio and logical scale.
        val scale = minOf(1.0, 2560.0 / maxOf(w, h), sqrt(2_560_000.0 / w / h))
            .coerceAtLeast(160.0 / minOf(w, h))
        val width = (w * scale).roundToInt()
        val height = (h * scale).roundToInt()
        if (maxOf(width, height) > 4096) return null
        val dpi = minOf(deviceDpi * scale, width * 160.0 / 320,
            if (split) Double.MAX_VALUE else height * 160.0 / 240).roundToInt()
        return Buffer(width, height, dpi.coerceIn(80, 960))
    }

    const val STAGE_PIXELS = 10_240_000

    // Reserve rounding room for the last row. Changing only the visible height
    // must never move a running app across a density or pixel-budget threshold.
    fun stackLimit(w: Int, tallest: Int, deviceDpi: Int): Buffer? {
        if (minOf(w, tallest) < 64) return null
        val aspect = w.toDouble() / tallest
        val pixels = minOf(w, 2560, (2560 * aspect).toInt(),
            sqrt((2_560_000 - 2560) * aspect).toInt())
        val dpi = minOf(deviceDpi.toDouble() * pixels / w, pixels / 2.0).roundToInt().coerceIn(80, 960)
        if (pixels < 64) return null
        val rows = ceil(pixels.toDouble() * tallest / w).toInt()
        return Buffer(pixels, rows, dpi).takeIf { rows in 64..4096 }
    }

    // Reserve for the whole rail up front. Changing DPI on a running virtual
    // display makes some apps (including QQ) exit even if its logical dp size
    // hasn't changed. Estimate three RGBA buffers per pane at 1/48 of RAM
    // across the board, bounded by the previous eight- and three-pane limits.
    fun pixelsPerStageApp(totalRamBytes: Long): Int {
        val share = totalRamBytes / (48L * 3 * 4 * MAX_WINDOWS)
        return share.coerceIn((STAGE_PIXELS / MAX_WINDOWS).toLong(), (STAGE_PIXELS / 3).toLong()).toInt()
    }

    // The ordinary app viewport excludes the outer system bars and cutout.
    // Reduce pixel count and density together so the app sees the same dp size
    // in a floating window, the main pane and each live preview.
    data class Screen(val width: Int, val height: Int) {
        val aspect get() = width.coerceAtLeast(1).toFloat() / height.coerceAtLeast(1)
        fun buffer(deviceDpi: Int, budget: Int = 2_560_000): Buffer {
            val w = width.coerceAtLeast(1)
            val h = height.coerceAtLeast(1)
            val scale = minOf(1.0, 4096.0 / maxOf(w, h), sqrt(budget.toDouble() / w / h))
            return Buffer((w * scale).toInt().coerceIn(64, 4096),
                (h * scale).toInt().coerceIn(64, 4096), (deviceDpi * scale).roundToInt().coerceIn(80, 960))
        }
    }

    data class InputBounds(val pan: Int, val height: Int)

    // On a short unfolded screen a landscape keyboard can cover almost the
    // whole board. Borrow only the header space needed to keep ~240 app dp
    // (the main pane is at 3/4 scale). Never change the width or rail ratio.
    fun stageInput(boardTop: Int, height: Int, keyboard: Int, density: Float, portraitWidth: Int = 0): InputBounds {
        val reserve = minOf(height, maxOf(portraitWidth, (180 * density).roundToInt()))
        val remaining = height - keyboard.coerceAtLeast(0)
        val needed = (reserve - remaining).coerceIn(0, boardTop.coerceAtLeast(0))
        // Don't strand part of the icon row above the editor.
        val lift = if (needed > 0 && boardTop <= keyboard && boardTop - needed < 64 * density)
            boardTop else needed
        return InputBounds(lift, (remaining + lift).coerceAtLeast(0))
    }

    // Move a lower pane up first. If even that cannot expose its bottom,
    // resize just this editor to the available space instead of hiding it.
    fun inputBounds(viewport: Int, keyboard: Int, top: Int, height: Int): InputBounds {
        val visible = (viewport - keyboard).coerceAtLeast(1)
        val fit = minOf(visible, height)
        return InputBounds((top + fit - visible).coerceIn(0, top.coerceAtLeast(0)), fit)
    }

    // Some wide inner screens have phone density. Require room for two
    // columns, and exclude narrow covers, 16:9 phones and windowed apps.
    // Not every ROM advertises the hinge, so allow a conservative 16:10
    // envelope without that feature. Classify before subtracting system bars.
    fun compactWide(width: Int, height: Int, density: Float, hinge: Boolean, windowed: Boolean): Boolean {
        val short = minOf(width, height)
        val long = maxOf(width, height)
        return !windowed && density > 0 && short >= 380 * density && short < 600 * density &&
            long >= 600 * density && long <= short * (if (hinge) 1.72f else 1.62f)
    }

    fun pattern(width: Int, height: Int, density: Float, large: SplitPattern,
                compactWide: Boolean = false): SplitPattern = when {
        minOf(width, height) >= 600 * density -> large
        compactWide && width > height && large != SplitPattern.TOP_BOTTOM -> SplitPattern.LEFT_RIGHT
        else -> SplitPattern.TOP_BOTTOM
    }

    data class Rect(val x: Int, val y: Int, val w: Int, val h: Int)
    data class Grip(val box: Rect, val pull: Float)

    // A fold can dispatch the new rotation, bounds and density in separate
    // frames. Project from the user's last gesture, never from a clamped or
    // rounded intermediate rectangle. A return to the same screen is exact.
    class FloatingPlacement(private val origin: Area, private val source: Rect,
                            private val minimized: Boolean = false) {
        var frame = source
            private set

        fun reflow(area: Area) {
            frame = if (area == origin) source else area.restore(origin, source, minimized = minimized)
        }
    }

    // Reaching the stop, passing it and releasing are separate decisions.
    // Give even a quick flick time to show the hint before it can commit.
    class MinimizePull {
        companion object { const val RELEASE_THRESHOLD = .80f }
        private var began: Long? = null
        var armed = false
            private set
        fun update(progress: Float, now: Long): Long {
            if (progress <= 0f) began = null
            else if (began == null) began = now
            if (progress < RELEASE_THRESHOLD) armed = false
            if (armed || progress < 1f) return 0L
            val remaining = (120L - (now - checkNotNull(began))).coerceAtLeast(0L)
            armed = remaining == 0L
            return remaining
        }
    }
    enum class ExitEdge(val x: Int, val y: Int) {
        LEFT(-1, 0), RIGHT(1, 0), TOP(0, -1), BOTTOM(0, 1)
    }

    // Keep the fading silhouette inside its overlay. Its centre travels a
    // little less than half the span lost to the retreat, leaving perspective room.
    class Close(val edge: ExitEdge, val width: Float, val height: Float) {
        fun dx(t: Float) = edge.x * width * .42f * t
        fun dy(t: Float) = edge.y * height * .42f * t
        fun scale(t: Float) = 1f - .90f * t
        fun alpha(t: Float) = 1f - t * t
        fun rotationX(t: Float) = -edge.y * 68f * t
        fun rotationY(t: Float) = edge.x * 68f * t
    }

    data class Area(val left: Int, val top: Int, val width: Int, val height: Int, val density: Float,
                    val screen: Screen = Screen(width, height)) {
        private fun dp(v: Int) = (v * density).roundToInt()
        val edge = dp(2)
        val rail = dp(19)
        private fun contentWidth(box: Rect) = (box.w - 2 * edge).coerceAtLeast(1)
        private fun contentHeight(box: Rect) = (box.h - rail - edge).coerceAtLeast(1)
        fun aspect(box: Rect) = contentWidth(box).toFloat() / contentHeight(box)

        fun close(x: Float, y: Float, w: Float, h: Float): Close {
            val cx = x + w * .5f - left
            val cy = y + h * .5f - top
            val edge = when (minOf(cx, width - cx, cy, height - cy)) {
                cx -> ExitEdge.LEFT
                width - cx -> ExitEdge.RIGHT
                cy -> ExitEdge.TOP
                else -> ExitEdge.BOTTOM
            }
            return Close(edge, w, h)
        }

        fun fit(x: Int, y: Int, requestedWidth: Int, requestedHeight: Int): Rect {
            val w = requestedWidth.coerceIn(minOf(dp(168), width), width)
            val h = requestedHeight.coerceIn(minOf(dp(174), height), height)
            return move(Rect(x, y, w, h), x, y)
        }

        // Use the app's aspect, excluding the fixed-height rail and three borders.
        // If a cover screen cannot fit both minima, keep the largest undistorted app.
        private fun maximum(ratio: Float) =
            minOf((width - 2 * edge) / ratio, (height - rail - edge).toFloat()).coerceAtLeast(0f)

        private fun minimum(ratio: Float) = minOf(maximum(ratio),
            maxOf((dp(168) - 2 * edge) / ratio, (dp(174) - rail - edge).toFloat()))

        private fun scaled(x: Int, y: Int, requestedHeight: Float, ratio: Float): Rect {
            val h = requestedHeight.coerceIn(minimum(ratio), maximum(ratio))
            val w = ((h * ratio).roundToInt() + 2 * edge).coerceIn(1, width)
            val heightPx = (h.roundToInt() + rail + edge).coerceIn(1, height)
            return move(Rect(x, y, w, heightPx), x, y)
        }

        fun resize(origin: Rect, dx: Int, dy: Int, ratio: Float) = grip(origin, dx, dy, ratio).box

        fun grip(origin: Rect, dx: Int, dy: Int, ratio: Float): Grip {
            if (dx == 0 && dy == 0) return Grip(origin, 0f)
            // Follow the larger movement along the aspect diagonal. At an edge
            // the other axis can still drive the grip. Opposing movements cancel.
            val horizontal = dx / ratio
            val vertical = dy.toFloat()
            val delta = maxOf(0f, horizontal, vertical) + minOf(0f, horizontal, vertical)
            // Measure excess *finger* travel. Measuring it in scaled app rows
            // made a horizontal 15dp movement sufficient on a tall phone.
            val requested = contentHeight(origin) + delta
            val excess = if (delta >= 0f) 0f else
                ((minimum(ratio) - requested) / -delta).coerceIn(0f, 1f) * maxOf(-dx, -dy, 0)
            val pull = ((excess - dp(6)) / dp(50).coerceAtLeast(1)).coerceIn(0f, 1f)
            return Grip(scaled(origin.x, origin.y, requested, ratio), pull)
        }

        // The rail disappears in a thumbnail. The outer rectangle changes aspect
        // during the transition, but the app itself must scale uniformly throughout.
        fun thumbnailScale(box: Rect, target: Rect): Float =
            minOf(contentWidth(target).toFloat() / contentWidth(box),
                (target.h - 2 * edge).coerceAtLeast(1).toFloat() / contentHeight(box))

        // A thumbnail is allowed to be smaller than a resizable app.
        fun move(rect: Rect, x: Int, y: Int) = rect.copy(
            x = x.coerceIn(left, left + width - rect.w), y = y.coerceIn(top, top + height - rect.h))

        fun thumbnail(window: Rect, ratio: Float): Rect {
            val border = 2 * edge
            val side = maxOf(dp(108).toFloat(), dp(48) * maxOf(ratio, 1f / ratio))
            val content = minOf(side * minOf(1f, ratio), (width - border).toFloat(),
                (height - border) * ratio).coerceAtLeast(1f)
            val w = (content.roundToInt() + border).coerceIn(1, width)
            val h = ((content / ratio).roundToInt() + border).coerceIn(1, height)
            val x = if (window.x - left < (width - window.w) / 2) left else left + width - w
            val y = window.y + (window.h - h) / 2
            return Rect(x, y.coerceIn(top, top + height - h), w, h)
        }

        fun initial(): Rect {
            val w = width * .76f
            val h = minOf((w - 2 * edge) / screen.aspect, height * .75f - rail - edge)
            val box = scaled(left, top, h, screen.aspect)
            return move(box, left + width - box.w - dp(12), top + (height - box.h) / 3)
        }

        fun restore(old: Area, previous: Rect, ratio: Float = screen.aspect, minimized: Boolean = false): Rect {
            val box = if (minimized) thumbnail(previous, ratio)
                else {
                    // Height in dp is not invariant under a quarter turn. Keep
                    // the fraction of the usable app viewport instead.
                    val fraction = old.contentHeight(previous) / old.maximum(old.screen.aspect).coerceAtLeast(1f)
                    scaled(left, top, maximum(ratio) * fraction, ratio)
                }
            fun position(start: Int, span: Int, offset: Int, previousSpan: Int) =
                start + (span * (offset / previousSpan.coerceAtLeast(1).toFloat())).roundToInt()
            return move(box, position(left, width - box.w, previous.x - old.left, old.width - previous.w),
                position(top, height - box.h, previous.y - old.top, old.height - previous.h))
        }
    }
}
