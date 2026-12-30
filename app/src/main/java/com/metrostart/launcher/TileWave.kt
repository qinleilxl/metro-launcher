package com.metrostart.launcher

import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

/** Shared timing and camera for the visible portion of the Start screen. */
internal object TileWave {
    private const val EXIT_MS = 164L
    private const val RETURN_MS = 268L
    private const val LAST_MS = 108L
    private const val HOLD_MS = 12L
    private const val PREVIEW_MS = 560f
    const val PREVIEW_LIMIT_MS = 76f

    enum class Style { WAVE, FLIP, ZOOM, FADE }

    /** Only a second HOME within the same paused UI turn belongs to this gesture. */
    class GestureReturn {
        private enum class State { IDLE, ENTERING, PAUSED, DUPLICATE }
        private var state = State.IDLE
        val active get() = state == State.ENTERING

        fun begin() { state = State.ENTERING }
        fun pause(): Boolean {
            if (!active) return false
            state = State.PAUSED
            return true
        }
        fun duplicate(home: Boolean): Boolean {
            if (!home || state != State.PAUSED) return false
            state = State.DUPLICATE
            return true
        }
        fun resumeDuplicate(): Boolean {
            if (state != State.DUPLICATE) return false
            state = State.ENTERING
            return true
        }
        fun endPause(): Boolean {
            if (state != State.PAUSED && state != State.DUPLICATE) return false
            state = State.IDLE
            return true
        }
        fun complete() { if (active) state = State.IDLE }
    }

    // Overview can fully stop HOME and deliver the same MAIN/HOME intent as
    // an app return. Only an actual launch from this Home arms the next wave.
    class Entry {
        private var sentAt: Long? = null
        private var pending = false

        fun launched(now: Long) { sentAt = now }

        fun paused(now: Long, dispatched: Boolean) {
            // A successful launcher API call may leave Home in front, e.g. on
            // another display. Don't let that arm an unrelated future stop.
            pending = dispatched || sentAt?.let { now - it in 0L..2500L } == true
            sentAt = null
        }

        fun consume(away: Boolean): Boolean {
            val play = away && pending
            pending = false
            sentAt = null
            return play
        }
    }

    /** Exists only after the launch was sent. A fresh touch after a focus
     * round trip can end the handoff even if Home never left RESUMED. */
    class Handoff {
        var paused = false
        private var lostFocusAt = Long.MAX_VALUE
        fun lostFocus(now: Long) { lostFocusAt = now }
        fun acceptsDown(downTime: Long) = !paused && downTime >= lostFocusAt
    }

    /** A single timeline spans the system handoff and the visible wave. */
    class Return(val total: Float, duration: Long, private val startedAt: Long) {
        private val rate = total / duration.coerceAtLeast(1)
        private var gestureStart = -1L
        private var gesture = false
        // The app has already shrunk before the first frame can be seen.
        // Start partway into the first row so the handoff is never an empty board.
        private val firstRow = minOf(PREVIEW_LIMIT_MS, total * .25f)
        fun waitForGesture(): Float {
            gesture = true
            return firstRow
        }
        // Focus and enter-complete can lag the visible window independently.
        // A fast transition should not spend most of its time waiting either.
        private val maxWait = minOf(120L, duration / 3)
        private val limit = minOf(PREVIEW_LIMIT_MS, total * .25f)
        private var released = -1f
        private var base = 0f
        private var speed = 0f
        var held = false
            private set

        fun advance(frameMs: Long, visible: Boolean, entered: Boolean): Float {
            val sinceStart = (frameMs - startedAt).coerceAtLeast(0)
            if (gesture) {
                if (gestureStart < 0L) {
                    if (!entered && sinceStart < 1000L) return firstRow
                    gestureStart = frameMs
                }
                return minOf(total, firstRow + (frameMs - gestureStart).coerceAtLeast(0) * rate)
            }
            val t = sinceStart * rate
            if (released < 0f) {
                // A swipe may expose Home before it receives focus. Ease out
                // toward a bounded pose while the other window still covers it.
                val left = 1f - (t / PREVIEW_MS).coerceAtMost(1f)
                base = limit * (1f - left * left * left)
                val ready = visible && (entered || sinceStart >= maxWait)
                held = !ready && left == 0f
                if (!ready) return base
                released = t
                speed = 3f * limit * left * left / PREVIEW_MS
            }
            // Match the incoming velocity, ramp to cruise, and still finish
            // in exactly the remaining logical duration at the user's speed.
            val elapsed = t - released
            val remaining = total - base
            if (elapsed >= remaining) return total
            val ramp = minOf(72f, remaining * .5f)
            val cruise = (remaining - speed * ramp * .5f) / (remaining - ramp * .5f)
            val blend = minOf(elapsed, ramp)
            return base + cruise * elapsed - (cruise - speed) * blend * (1f - .5f * blend / ramp)
        }
    }

    // ValueAnimator already applies the platform factor. Compensate once in
    // manual mode. View animations need the effective duration directly.
    fun duration(ms: Long, system: Float, sync: Boolean, speed: Int, categorySpeed: Int,
                 valueAnimator: Boolean = true): Long {
        if (system <= 0f || !system.isFinite()) return 0
        val overall = if (sync) system else 100f / speed.coerceIn(50, 200)
        val target = ms * overall * 100f / categorySpeed.coerceIn(50, 200)
        return (if (valueAnimator) target / system else target).roundToLong().coerceAtLeast(1L)
    }

    // Use twice the center coordinates so that a wide tile and a small tile
    // aligned on the same row still have well-defined, integral positions.
    data class Cell(val column: Int, val row: Int, val cols: Int = 1, val rows: Int = 1) {
        fun rank(exit: Boolean): Int {
            val x = column * 2 + cols
            val y = row * 2 + rows
            return 3 * y + if (exit) x else -x
        }
    }

    data class Turn(val index: Int, val delay: Long, val duration: Long, val selected: Boolean = false) {
        fun progress(ms: Float) = ((ms - delay) / duration).coerceIn(0f, 1f)
    }

    fun plan(cells: List<Cell>, exit: Boolean, tapped: Int = -1, style: Style = Style.WAVE): List<Turn> {
        if (style == Style.FADE) return cells.indices.map { Turn(it, 0, 143) }
        if (exit && style == Style.ZOOM) return cells.indices.map { Turn(it, 0, 265) }
        if (exit && style == Style.FLIP && tapped in cells.indices) {
            return cells.indices.map { i ->
                if (i == tapped) Turn(i, 24, 264, selected = true) else Turn(i, 0, 188)
            }
        }
        val last = if (exit && tapped in cells.indices) tapped else -1
        val others = cells.indices.filter { it != last }.sortedByDescending { cells[it].rank(exit) }
        val turns = ArrayList<Turn>(cells.size)
        if (others.isNotEmpty()) {
            // The lower right folds away first. On return the lower left
            // leads, with a smaller horizontal offset than the row delay.
            val first = cells[others.first()].rank(exit)
            val range = first - cells[others.last()].rank(exit)
            val span = if (exit) minOf(116L, 2L * range) else minOf(136L, 3L * range)
            for (index in others) {
                val offset = first - cells[index].rank(exit)
                val delay = (span * offset + range / 2) / range.coerceAtLeast(1)
                turns.add(Turn(index, delay, if (exit) EXIT_MS else RETURN_MS))
            }
        }
        if (last >= 0) {
            val delay = turns.lastOrNull()?.let { it.delay + it.duration + HOLD_MS } ?: 0L
            turns.add(Turn(last, delay, LAST_MS, selected = true))
        }
        return turns
    }

    // Keep the wallpaper and glyph solid through most of the swing.
    fun opacity(face: Float): Float {
        val a = (face / .54f).coerceIn(0f, 1f)
        return a * a * (3f - 2f * a)
    }

    // A light canvas can briefly fill the whole screen before the tiles arrive.
    // Balance the missing tile contrast over just the exposed canvas. The accent
    // approximates the tile color without sampling artwork or notification text.
    class Backdrop(accent: Int, private val viewport: Float, private val tiles: Float) {
        private val contrast = 255f - (.2126f * (accent shr 16 and 255) +
            .7152f * (accent shr 8 and 255) + .0722f * (accent and 255))

        fun level(visible: Float): Int {
            val missing = (tiles - visible).coerceAtLeast(0f)
            val exposed = (viewport - visible).coerceAtLeast(1f)
            // Bound the change on tightly packed grids with very dark accents.
            return 255 - (contrast * missing / exposed).roundToInt().coerceIn(0, 104)
        }
    }

    /**
     * Swing all tile centers around a vertical axis to the left of the panel.
     * Center depth on each tile so the far columns travel horizontally without
     * ballooning out of the viewport. The corners still have real depth.
     */
    class Projection(panelWidth: Int, centerY: Float, left: Int, top: Int, width: Int) {
        private val panel = panelWidth.coerceAtLeast(1).toFloat()
        private val cameraDistance = panel * 4.6f
        private val radius = left + panel * .26f
        private val dx = left - panel * .5f
        private val dy = top - centerY
        private val halfWidth = width * .5f
        val matrix = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

        /** The selected card turns about its own centre, never the board hinge. */
        fun setFlip(fraction: Float, halfHeight: Float) {
            val angle = Math.toRadians(90.0 * (1.0 - fraction))
            val scale = 1f + (1f - fraction) * .18f
            val x = cos(angle).toFloat() * scale
            val p = sin(angle).toFloat() * scale / cameraDistance
            matrix[0] = x - halfWidth * p
            matrix[2] = halfWidth * (1f - x + halfWidth * p)
            matrix[3] = -halfHeight * p
            matrix[4] = scale
            matrix[5] = halfHeight * (1f - scale + halfWidth * p)
            matrix[6] = -p
            matrix[8] = 1f + halfWidth * p
        }

        // Reuse the foreshortening for the backdrop's projected area estimate.
        fun setFace(fraction: Float): Float {
            val angle = Math.toRadians(68.0 * (1.0 - fraction))
            val c = cos(angle).toFloat()
            val p = sin(angle).toFloat() / cameraDistance
            // For local coordinate u, depth = (u - halfWidth) * sin(angle).
            // Normalize the perspective denominator to 1 at the local origin.
            val z0 = halfWidth * p
            val scale = 1f / (1f + z0)
            matrix[0] = (c + dx * p) * scale
            matrix[2] = (radius * (c - 1f) - dx * z0) * scale
            matrix[3] = dy * p * scale
            matrix[4] = scale
            matrix[5] = -dy * z0 * scale
            matrix[6] = -p * scale
            matrix[8] = 1f
            return c
        }
    }
}
