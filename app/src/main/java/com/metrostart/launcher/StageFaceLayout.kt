package com.metrostart.launcher

/** Tile design units. Keep the primary app and its rail on opposite sides of
 * the seam. A compact tile trades the last icon for an overflow count. */
internal class StageFaceLayout(cols: Int, rows: Int, count: Int, right: Boolean) {
    data class Icon(val x: Float, val y: Float, val size: Float)
    val width = 63f * cols - 7
    val height = 63f * rows - 7
    val titleSize = when {
        minOf(cols, rows) == 1 -> 0f
        minOf(cols, rows) >= 4 -> 18f
        cols >= 4 -> 16f
        else -> 14f
    }
    val body = if (titleSize > 0f) height - titleSize - 6f else height
    val divider: Float
    val line: Float
    val main: Icon
    val rail: List<Icon>
    val more: Int

    init {
        val compact = maxOf(cols, rows) <= 2 || cols == 1 || (rows == 1 && cols < 4)
        val n = if (compact) minOf(count - 1, 3) else count - 1
        more = if (n < count - 1) count - n else 0
        val split = when {
            compact -> .30f
            n <= 2 -> .36f
            width > body * 1.45f -> .51f
            n > 3 -> .44f
            else -> .38f
        }
        val side = width * split
        divider = if (right) width - side else side
        val cy = body / 2f
        val primary = minOf((width - side) * .76f, body * .74f)
        main = Icon(if (right) (width - side) / 2 else (width + side) / 2, cy, primary)

        // Maximise the smaller grid dimension. A wide tile can show a
        // horizontal row while a tall tile keeps a single vertical rail.
        val railWidth = side * .84f
        val railHeight = body * .84f
        val slots = n.coerceAtLeast(1)
        fun pitch(columns: Int) = minOf(railWidth / columns, railHeight / ((slots + columns - 1) / columns))
        val columns = if (compact) 1 else (1..slots).maxBy { cols ->
            // Avoid stranding a single icon in a third row when two
            // balanced rows on a wide tile are almost the same size.
            val orphan = cols > 2 && slots % cols == 1
            pitch(cols) * (if (orphan) .9f else 1f)
        }
        val lines = (slots + columns - 1) / columns
        val step = minOf(pitch(columns), primary * .72f)
        val cx = if (right) width - side / 2 else side / 2
        line = minOf(railHeight, maxOf(primary * 1.18f, step * lines))
        rail = List(slots) { index ->
            val row = index / columns
            val inRow = minOf(columns, slots - row * columns)
            // Preserve reading order on both sides and centre a partial row.
            Icon(cx + (index % columns - (inRow - 1) / 2f) * step,
                cy + (row - (lines - 1) / 2f) * step, step * .79f)
        }
    }
}
