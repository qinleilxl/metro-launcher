package com.metrostart.launcher

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

internal enum class TileMenuAction { SPLIT, FLOAT, SHORTCUT }

/** The reveal clock is linear so neighbouring buttons actually leave at different times. */
internal object TileMenuMotion {
    // Start with the leading edge of the arc. Keep the full cascade under 60 ms.
    fun enter(time: Float, slot: Int, count: Int): Float {
        val delay = minOf(.085f, .22f / (count - 1)) * slot
        val t = ((time - delay) / (1f - delay)).coerceIn(0f, 1f)
        // A single, small overshoot, not a repeating spring.
        val u = t - 1f
        return (1f + u * u * (2f * u + 1f)).coerceAtLeast(0f)
    }

    fun exit(time: Float, slot: Int): Float {
        val delay = minOf(.18f, slot * .065f)
        val t = ((time - delay) / (1f - delay)).coerceIn(0f, 1f)
        return (1f - t) * (1f - t)
    }
}

/** All actions share one cyclic list. Scroll one position at a time. */
internal class WindowRingMenu(private val count: Int) {
    private var first = 0
    fun canTurn(capacity: Int) = capacity in 1 until count
    // Slots 0 and 1 lead the arc. App shortcuts always append after them.
    fun slot(index: Int): Int = Math.floorMod(index + first, count)
    fun turn(step: Int) { first = slot(step) }
    fun snap(distance: Float) = when {
        distance >= .38f -> 1
        distance <= -.38f -> -1
        else -> 0
    }
}

internal data class RingPoint(val x: Float, val y: Float) {
    private fun distanceSquared(px: Float, py: Float): Float {
        val dx = x - px
        val dy = y - py
        return dx * dx + dy * dy
    }
    fun near(px: Float, py: Float, radius: Float) = distanceSquared(px, py) < radius * radius

    // The centre of a 1x1 cover-screen tile can fall inside a handle. Reserve
    // only the small central patch closer to that tile than to the handle.
    fun acceptsHandle(px: Float, py: Float, radius: Float, tile: RingPoint? = null): Boolean {
        if (!near(px, py, radius)) return false
        return tile == null || !tile.near(px, py, radius * .45f) ||
            distanceSquared(px, py) <= tile.distanceSquared(px, py)
    }
}

internal data class RingBounds(val left: Float, val top: Float, val right: Float, val bottom: Float)

/** One arc per hold. Keep it anchored in content coordinates until dismissed. */
internal class TileWindowRing private constructor(
    val pivot: RingPoint, val capacity: Int, private val start: Float, private val step: Float,
    private val radius: Float, private val bounds: RingBounds
) {
    fun slide(from: RingPoint, to: RingPoint): Float {
        val ax = from.x - pivot.x
        val ay = from.y - pivot.y
        val bx = to.x - pivot.x
        val by = to.y - pivot.y
        return -atan2(ax * by - ay * bx, ax * bx + ay * by) / step
    }

    fun point(slot: Float, reveal: Float = 1f): RingPoint {
        val angle = start + step * (slot - (1f - reveal) * .9f)
        val length = (.42f + .58f * reveal) * radius
        return RingPoint((pivot.x + cos(angle) * length).coerceIn(bounds.left + EDGE, bounds.right - EDGE),
            (pivot.y + sin(angle) * length).coerceIn(bounds.top + EDGE, bounds.bottom - EDGE))
    }

    companion object {
        const val DIAMETER = 54
        const val FOLDER_BODY_DP = 140
        const val DISMISS_SCROLL_DP = 24
        private const val EDGE = DIAMETER / 2f + 2f
        private class Arc(val radius: Float, val degrees: Int, val delta: Int) {
            val step = Math.toRadians(delta.toDouble()).toFloat()
            val start = Math.toRadians(degrees.toDouble()).toFloat()
            val points = List(minOf(7, 360 / kotlin.math.abs(delta))) {
                val angle = start + step * it
                RingPoint(radius * cos(angle), radius * sin(angle))
            }
        }
        private val arcs = buildList {
            // A 60–62 dp chord keeps the tappable circles apart at all radii.
            for ((r, delta) in listOf(64f to 56, 80f to 44, 96f to 37, 112f to 32, 132f to 27)) {
                for (angle in -135 until 225 step 10) add(Arc(r, angle, -delta))
            }
        }
        // Match shorter arcs to single-row folders. At a corner three buttons
        // fit in a quarter turn, with additional shortcuts reached by sliding.
        private val folderArcs by lazy {
            buildList {
                for ((r, delta) in listOf(64f to 55, 70f to 48, 74f to 45, 80f to 42, 86f to 39,
                    91f to 36, 98f to 34, 106f to 32)) {
                    for (angle in 0 until 360 step 3) add(Arc(r, angle, -delta))
                }
            }
        }

        fun forFolder(bounds: RingBounds, l: Float, t: Float, r: Float, b: Float,
                      outside: TileWindowRing?): TileWindowRing? {
            if (l >= bounds.right || t >= bounds.bottom || r <= bounds.left || b <= bounds.top ||
                bounds.right - bounds.left < EDGE * 2 || bounds.bottom - bounds.top < EDGE * 2) return null
            val pivot = RingPoint((l + r) / 2, (t + b) / 2)
            // Keep the leading pair aligned with the same 1x1 tile on Start.
            val clockwise = outside == null || outside.step > 0f
            val target = if (outside != null) {
                val a = outside.point(0f)
                val z = outside.point(1f)
                atan2(a.y + z.y - 2 * pivot.y, a.x + z.x - 2 * pivot.x)
            } else Math.toRadians(135.0).toFloat()

            fun fits(x: Float, y: Float): Boolean {
                if (x < bounds.left + EDGE || x > bounds.right - EDGE ||
                    y < bounds.top + EDGE || y > bounds.bottom - EDGE) return false
                val dx = x - x.coerceIn(l, r)
                val dy = y - y.coerceIn(t, b)
                return dx * dx + dy * dy >= EDGE * EDGE
            }
            if (outside != null && outside.pivot == pivot && outside.radius <= 106f &&
                outside.capacity >= 3 && (0 until outside.capacity).all {
                    val p = outside.point(it.toFloat())
                    fits(p.x, p.y)
                }) {
                return TileWindowRing(pivot, outside.capacity, outside.start, outside.step, outside.radius, bounds)
            }
            var best: TileWindowRing? = null
            var score = Float.NEGATIVE_INFINITY
            for (arc in folderArcs) {
                var size = 0
                for (offset in arc.points) {
                    if (!fits(pivot.x + offset.x, pivot.y + offset.y)) break
                    size++
                }
                if (size < 2) continue
                // The compact candidates are stored counterclockwise. Reverse
                // the entire arc, including the motion and swipe mapping.
                val start = if (clockwise) arc.start + arc.step * (size - 1) else arc.start
                val step = if (clockwise) -arc.step else arc.step
                val middle = start + step * .5f
                val quality = minOf(size, 3) * 96 + size * 12 - arc.radius + 24f * cos(middle - target)
                if (quality <= score) continue
                score = quality
                best = TileWindowRing(pivot, size, start, step, arc.radius, bounds)
            }
            return best
        }

        fun place(width: Float, top: Float, bottom: Float,
                  l: Float, t: Float, r: Float, b: Float,
                  remove: RingPoint? = null, resize: RingPoint? = null, small: Boolean = false): TileWindowRing? {
            if (l >= width || r <= 0f || t >= bottom || b <= top ||
                width < EDGE * 2 || bottom - top < EDGE * 2) return null
            fun fits(x: Float, y: Float, allowInside: Boolean): Boolean {
                if (x < EDGE || x > width - EDGE || y < top + EDGE || y > bottom - EDGE) return false
                if (remove?.near(x, y, 51f) == true || resize?.near(x, y, 51f) == true) return false
                return allowInside || x <= l - 27 || x >= r + 27 || y <= t - 27 || y >= b + 27
            }
            // Prefer both visible left corners. If the tile occupies the whole
            // viewport, use the visible edge but keep the two original handles clear.
            for (inside in listOf(false, true)) {
                var best: TileWindowRing? = null
                var score = Float.NEGATIVE_INFINITY
                // On a 1x1 tile the whole tile can serve as the pivot. Leave
                // enough radius to wrap around all sides without clipping it.
                for (corner in (if (small) -1 else 0)..3) {
                    val sx = if (corner < 2) -1 else 1
                    val sy = if (corner % 2 == 0) -1 else 1
                    val x = if (corner < 0) (l + r) / 2 else if (sx < 0) l else r
                    val y = if (corner < 0) (t + b) / 2 else if (sy < 0) t else b
                    val px = x.coerceIn(0f, width)
                    val py = y.coerceIn(top, bottom)
                    val cost = corner * 12 + if (x != px || y != py) 80 else 0
                    for (arc in arcs) {
                        if (corner < 0 && arc.radius < 80f) continue
                        var size = 0
                        for (offset in arc.points) {
                            if (!fits(px + sx * offset.x, py + sy * offset.y, inside)) break
                            size++
                        }
                        if (size < 2) continue
                        val deviation = kotlin.math.abs(arc.degrees + arc.delta * .5f - 45)
                        // Prefer a thumb-sized arc to filling all slots far away from
                        // a small tile. Overflow stays reachable by rotating the ring.
                        val stretch = (arc.radius - 96f).coerceAtLeast(0f)
                        val penalty = stretch * 1.6f
                        val quality = minOf(5, size) * 16 + size * 10 - cost -
                            arc.radius * .65f - penalty - deviation * .27f
                        if (quality <= score) continue
                        score = quality
                        val first = arc.points.first()
                        best = TileWindowRing(RingPoint(px, py), size,
                            atan2(first.y * sy, first.x * sx), arc.step * sx * sy, arc.radius,
                            RingBounds(0f, top, width, bottom))
                    }
                }
                if (best != null) return best
            }
            return null
        }
    }
}
