package com.metrostart.launcher

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Only the resting height is reserved by the board. The expanded area floats over it. */
internal data class StageStripLayout(
    val closed: Int, val row: Int, val search: Int, val grip: Int,
    val columns: Int, val cell: Int, val searchColumn: Int
) {
    val open get() = row * 2 + (if (searchColumn > 0) 0 else search) + grip

    companion object {
        fun fit(width: Int, height: Int, ime: Int, density: Float): StageStripLayout {
            fun dp(n: Int) = (n * density).roundToInt().coerceAtLeast(1)
            val w = width.coerceAtLeast(1)
            val h = height.coerceAtLeast(1)
            val compact = h < dp(480)
            val closed = minOf(dp(if (compact) 54 else 64), (h / 4).coerceAtLeast(1))
            val room = (h - ime.coerceIn(0, h)).coerceAtLeast(1)
            // A landscape IME can leave less than 100 dp. Give search its own column
            // instead of squeezing three vertically stacked tap targets into that space.
            val side = if (room < dp(126) && w >= dp(320) && ime > 0)
                (w * .39f).roundToInt().coerceIn(dp(160), dp(320)) else 0
            val columns = ((w - side) / dp(if (compact) 44 else 48)).coerceAtLeast(1)
            val grip = minOf(dp(if (compact) 14 else 16), closed / 3, room / 6)
            val field = dp(if (compact) 42 else 48)
            val reserve = if (side > 0) 0 else minOf(field, (room - grip) / 2)
            val row = minOf(closed - grip, (room - grip - reserve) / 2)
            val search = if (side > 0) minOf(field, row * 2) else reserve
            return StageStripLayout(closed, row, search, grip, columns, (w - side) / columns, side)
        }

        fun settle(progress: Float, velocityDp: Float, wasOpen: Boolean): Boolean {
            if (abs(velocityDp) >= 540f) return velocityDp > 0f
            return progress >= if (wasOpen) .62f else .38f
        }
    }
}

/** Row-major within each viewport. Keep the previously visible row at the same horizontal
 * position while unfolding the next row, even if the user had scrolled to mid-page. */
internal class StageStripRows(count: Int, columns: Int, anchor: Int, val double: Boolean) {
    private val order: IntArray
    val rows = if (double) 2 else 1
    val startColumn: Int
    val width get() = order.size / rows

    init {
        val first = anchor.coerceIn(0, (count - columns).coerceAtLeast(0))
        if (!double) {
            order = IntArray(count) { it }
            startColumn = first
        } else {
            // Pack the partial page before the old anchor tightly, keeping the
            // previous row intact after it. A short final page keeps reading order.
            startColumn = (first + 1) / 2
            val rest = count - first
            val tail = rest % (2 * columns)
            order = IntArray((startColumn + rest / (2 * columns) * columns + minOf(tail, columns)) * 2) { -1 }
            fun block(begin: Int, end: Int, start: Int, pitch: Int) {
                for (i in begin until end) {
                    val n = i - begin
                    order[2 * (start + n % pitch) + n / pitch] = i
                }
            }
            var index = 0
            while (index < first) {
                val end = minOf(index + 2 * columns, first)
                block(index, end, index / 2, (end - index + 1) / 2)
                index = end
            }
            while (index < count) {
                val end = minOf(index + 2 * columns, count)
                block(index, end, startColumn + (index - first) / 2, columns)
                index = end
            }
        }
    }

    fun index(column: Int, row: Int = 0) = order.getOrNull(column * rows + row) ?: -1
}

internal fun stripKey(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKC)
    .lowercase(Locale.ROOT).filterNot { it.isWhitespace() }

internal class StageStripMatch(name: String, packageName: String, private val instance: String = packageName) {
    private val label = stripKey(name)
    private val pkg = stripKey(packageName)
    fun matches(query: String, used: Set<String> = emptySet()) =
        instance !in used && (query.isEmpty() || query in label || query in pkg)
}

/** Activity-local picks only. Restoring a window, rendering a preview or polling
 * the system's task list must never count as another use. */
internal class StageStripOrder {
    private val picks = ArrayDeque<String>()

    fun select(component: String) {
        picks.addFirst(component.substringBefore('/'))
        if (picks.size > WINDOW) picks.removeLast()
    }

    fun <T> rank(apps: List<T>, tasks: List<String>, drawer: List<String>, instance: (T) -> String): List<T> {
        if (tasks.isEmpty() && drawer.isEmpty() && picks.isEmpty()) return apps
        // Both lists are newest first. Keep the better rank for overlaps and
        // prefer the foreground task at equal rank. Retain the profile prefix.
        val scores = HashMap<String, Int>()
        fun recent(ids: List<String>, offset: Int) {
            ids.asSequence().map { it.substringBefore('/') }.distinct().take(WINDOW).forEachIndexed { i, id ->
                scores[id] = maxOf(scores[id] ?: 0, 2 * (WINDOW - i) + offset)
            }
        }
        recent(tasks, 0)
        recent(drawer, -1)
        // More recent choices weigh more, and repeated choices accumulate.
        picks.forEachIndexed { i, id -> scores[id] = (scores[id] ?: 0) + 2 * (WINDOW - i) + 1 }
        return apps.sortedByDescending { scores[instance(it)] ?: 0 }
    }

    private companion object { const val WINDOW = 24 }
}

/** At the leading edge a new top suggestion should be visible immediately.
 * Elsewhere follow the first visible icon, including its fractional offset. */
internal fun <T> stageStripAnchor(anchor: Float, old: List<T>, next: List<T>): Float {
    if (anchor <= 0f) return 0f
    val first = anchor.toInt()
    val item = old.getOrNull(first) ?: return anchor
    val index = next.indexOf(item)
    return if (index < 0) anchor else (index + (anchor - first))
}
