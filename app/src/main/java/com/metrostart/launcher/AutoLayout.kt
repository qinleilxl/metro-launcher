package com.metrostart.launcher

import kotlin.math.abs

/** One band spans six phone cells. M = medium, W = wide, Q = four small tiles,
 * V = a vertical pair and R = a single row of six small tiles. Each pattern
 * has a separate square-only composition for boards without live content. */
internal enum class LayoutTemplate(bands: String, squares: String, tail: String, wide: String) {
    CLASSIC("MQM WM MQM MMM WM MMM", "MQM MMM MQM MMM MQM MMM",
        "QMM MMM MMQ MQM MMM", "calendar photo weather music"),
    WEAVE("WM MVMV MW MQM WM", "MMM MVMV MMM VMVM MQM",
        "MMQ MVMV MMM QMM MQM", "photo calendar weather music"),
    STRIPE("MW R MMM VWV WM", "MMM R MMM VMVM MMM",
        "MMM QMM MMM R MMM MMQ MMM MQM", "calendar weather photo music"),
    ALTERNATING("MW QMM MW WM QW", "MMQ QMM MMM MMQ QMM",
        "MMQ MMM QMM MMM MMM", "weather calendar photo music"),
    COMPACT("QMM MMM MQM MMM MMM", "QMM MMM MQM MMM MMM",
        "MMQ MMM QMQ MMM QMM MQM", ""),
    FOCUS("QQM MW WM MW MMM", "QQM MMM QMM MMM MMQ",
        "QMM MMM MMQ MMM QQM MMM", "photo music calendar weather");

    private val opening = bands.split(' ')
    private val plain = squares.split(' ')
    private val repeat = tail.split(' ')
    val highlights = wide.split(' ').filter { it.isNotEmpty() }

    fun band(index: Int, hasWide: Boolean): String = when {
        index >= opening.size -> repeat[(index - opening.size) % repeat.size]
        hasWide -> opening[index]
        else -> plain[index]
    }
}

private fun Tile.canReflow() = simple && (size == "s" || size == "m" || size == "w")

internal data class LayoutPlan(val template: LayoutTemplate, val tiles: List<Tile>, val cost: Int) {
    fun preserves(original: List<Tile>): Boolean {
        if (tiles.size != original.size) return false
        val remaining = original.associateByTo(HashMap()) { it.id }
        return tiles.all { t ->
            val old = remaining.remove(t.id) ?: return@all false
            old.members == t.members && old.title == t.title &&
                (old.size == t.size || old.canReflow() && t.canReflow())
        }
    }
}

/** The input is a snapshot of top-level pins. Positions, sizes and preview
 * order are the only things a proposal can change. No catalog or Android I/O. */
internal object AutoLayout {
    private val live = setOf("calendar", "photo", "weather", "music")
    private val primary = setOf("phone", "sms", "mail", "people")

    // Feed the board in reading order. The bottom halves of Q/V come after
    // the other tiles on the top line so that a square stays a square.
    private class Band(val code: String) {
        val sizes = buildList {
            var bottom = 0
            for (part in code) when (part) {
                'W' -> add("w")
                'M' -> add("m")
                'Q' -> { add("s"); add("s"); bottom += 2 }
                'V' -> { add("s"); bottom++ }
                'R' -> repeat(6) { add("s") }
            }
            repeat(bottom) { add("s") }
        }
        val wide = if ('W' in code) 1 else 0
    }
    private val full = "MMM WM MW MQM QMM MMQ MVMV VMVM VWV QW WQ R QQM QMQ MQQ"
        .split(' ').associateWith(::Band)
    private val endings = mapOf(1 to Band("M"), 2 to Band("MM"), 4 to Band("MMV"), 5 to Band("MVV"))

    private data class Tail(val cost: Int, val band: Band, val next: Tail?)

    /** Keep the signature opening whenever possible. Search only a bounded
     * suffix so even hundreds of pins need no deep recursion or random retries. */
    private fun sizes(template: LayoutTemplate, count: Int, wideCount: Int): List<String> {
        val sizes = ArrayList<String>(count)
        var index = 0
        var available = minOf(wideCount, 4)
        while (count - sizes.size > 24) {
            val band = full.getValue(template.band(index++, available > 0))
            sizes.addAll(band.sizes)
            available -= band.wide
        }
        val memo = HashMap<Triple<Int, Int, Int>, Tail>()
        fun finish(n: Int, row: Int, wide: Int): Tail {
            val key = Triple(n, row, wide)
            memo[key]?.let { return it }
            val ideal = full.getValue(template.band(row, wide > 0))
            // Losing a signature wide tile is worse than a slightly short
            // last band, but a lone trailing tile should still be avoided.
            var best = endings[n]?.let { Tail(when (n) { 1 -> 100; 4 -> 18; else -> 26 }, it, null) }
            fun tryBand(b: Band, penalty: Int) {
                if (b.wide > wide || b.sizes.size > n || penalty >= (best?.cost ?: Int.MAX_VALUE)) return
                val rest = if (n == b.sizes.size) null else finish(n - b.sizes.size, row + 1, wide - b.wide)
                val cost = penalty + (rest?.cost ?: 0)
                if (cost < (best?.cost ?: Int.MAX_VALUE)) best = Tail(cost, b, rest)
            }
            tryBand(ideal, 0)
            if (best?.cost != 0) for (other in full.values) {
                if (other == ideal || other.code == "R") continue
                val change = when (row) { 0 -> 44; 1 -> 28; 2 -> 16; else -> 8 }
                tryBand(other, change + abs(other.sizes.size - ideal.sizes.size) +
                    (if (other.sizes.size > 6) 8 else 0) + (if (other.wide != ideal.wide) 3 else 0))
            }
            return requireNotNull(best).also { memo[key] = it }
        }
        if (sizes.size < count) {
            var tail: Tail? = finish(count - sizes.size, index, available)
            while (tail != null) {
                sizes.addAll(tail.band.sizes)
                tail = tail.next
            }
        }
        return sizes
    }

    fun proposals(input: List<Tile>, grid: BoardGrid, notices: Set<String> = emptySet()): List<LayoutPlan> {
        if (input.isEmpty()) return emptyList()
        val movable = input.filter { it.canReflow() }
        val wide = movable.filter { it.id in live || it.id in notices || it.size == "w" }
        val order = input.mapIndexed { i, t -> t.id to i }.toMap()
        val plans = LayoutTemplate.entries.map { template ->
            val shapes = sizes(template, movable.size, if (template.highlights.isEmpty()) 0 else wide.size)
            val featured = wide.sortedBy { t ->
                template.highlights.indexOf(t.id).takeIf { it >= 0 } ?: if (t.size == "w") 4 else 5
            }.take(shapes.count { it == "w" })
            val used = featured.mapTo(HashSet()) { it.id }
            val others = movable.filterNot { it.id in used }
            // Reserve legible faces for live content and existing small slots
            // for shortcuts. Equally ranked applications keep their input order.
            val medium = shapes.count { it == "m" }
            fun priority(t: Tile) = when {
                t.id in live -> 3
                t.id in primary || t.id in notices || t.size == "w" -> 2
                t.size == "s" -> 0
                else -> 1
            }
            val reserved = others.filter { priority(it) >= 2 }.sortedByDescending(::priority).take(medium)
                .mapTo(HashSet()) { it.id }
            val tiny = others.filter { priority(it) == 0 }.take(others.size - medium).mapTo(HashSet()) { it.id }
            val mids = others.filter { it.id in reserved }.iterator()
            val smalls = others.filter { it.id in tiny }.iterator()
            val rest = others.filter { it.id !in reserved && it.id !in tiny }.iterator()
            val highlights = featured.iterator()
            val slots = shapes.iterator()
            val ordered = input.map pin@{ original ->
                if (!original.canReflow()) return@pin original
                val size = slots.next()
                val t = when {
                    size == "w" -> highlights.next()
                    size == "m" && mids.hasNext() -> mids.next()
                    size == "s" && smalls.hasNext() -> smalls.next()
                    else -> rest.next()
                }
                if (t.size == size) t else t.copy(size = size)
            }
            val tiles = grid.normalize(ordered, compact = true)
            val length = tiles.maxOf { if (grid.horizontal) it.x + it.cols else it.end }
            val gaps = grid.lanes * length - tiles.sumOf { it.cols * it.rows }
            val movement = tiles.withIndex().sumOf { (i, t) -> minOf(8, abs(i - order.getValue(t.id))) }
            val targetWide = minOf(wide.size, (movable.size + 3) / 6, 4)
            val targetSmall = movable.size * (if (wide.isEmpty() || movable.size > 32) 5 else 4) / 10
            val cost = gaps * 12 + abs(targetWide - featured.size) * 14 +
                abs(targetSmall - shapes.count { it == "s" }) * 3 + movement / maxOf(1, input.size / 4)
            LayoutPlan(template, tiles, cost)
        }
        // Very short or entirely fixed-size boards may fit just one shape.
        // Give them a different leading pin without resizing special items.
        if (input.size > 1 && plans.all { it.tiles == plans.first().tiles }) {
            return plans.mapIndexed { index, plan ->
                val shift = index % input.size
                val pins = plan.tiles.drop(shift) + plan.tiles.take(shift)
                plan.copy(tiles = grid.normalize(pins, compact = true))
            }.sortedBy { it.tiles == input }
        }
        // A board of medium apps often gives several equally good fits.
        // Break ties consistently for this set of pins instead of always
        // preferring the first template in the enum.
        val first = Math.floorMod(input.sumOf { it.id.hashCode() }, plans.size)
        return (plans.drop(first) + plans.take(first)).sortedWith(compareBy({ it.tiles == input }, { it.cost }))
    }

    /** Do not spend a tap on the user's existing layout or another identical preview. */
    fun alternatives(plans: List<LayoutPlan>, original: List<Tile>) =
        plans.filter { it.tiles != original }.distinctBy { it.tiles }

    /** A manually selected template can be outside the rotation. */
    fun next(plans: List<LayoutPlan>, current: LayoutPlan): LayoutPlan? {
        if (plans.isEmpty()) return null
        val index = plans.indexOfFirst { it.tiles == current.tiles }
        return plans[(index + 1) % plans.size].takeIf { it.tiles != current.tiles }
    }
}
