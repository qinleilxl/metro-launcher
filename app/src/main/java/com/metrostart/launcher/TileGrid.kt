package com.metrostart.launcher

/** Coordinates refer to the upper left cell. (-1, -1) requests the first free slot. */
data class Tile(val id: String, val size: String = "m", val x: Int = -1, val y: Int = -1,
                val members: List<String> = emptyList(), val title: String = "",
                val workspace: StagePreset? = null) {
    val folder get() = id.startsWith("folder:")
    val stack get() = id.startsWith("stack:")
    val simple get() = !folder && !stack && !id.startsWith("widget:") && !id.startsWith("workspace:")
    val appTile get() = simple && id.isNotBlank() && id !in nonAppTiles
    private companion object {
        val nonAppTiles = setOf("weather", "note", "battery", "theme")
    }
    fun includes(key: String) = id == key || key in members
    fun accepts(item: Tile) = item.appTile && item.id != id && (appTile || (folder && item.id !in members))
    // Legacy s/m/w entries continue to load. All other sizes use a grid span, e.g. 3x2.
    private val custom = size.length == 3 && size[1] == 'x' &&
        size[0] in '1'..'6' && size[2] in '1'..'6'
    val cols = when { custom -> size[0] - '0'; size == "s" -> 1; size == "w" -> 4; else -> 2 }
    val rows = when { custom -> size[2] - '0'; size == "s" -> 1; else -> 2 }
    val canPreview get() = cols >= 2 && rows >= 2 && (stack || simple)
    val end get() = y + rows
    fun overlaps(o: Tile) = x < o.x + o.cols && o.x < x + cols && y < o.end && o.y < end
}

/** Vertical boards fill one row at a time, horizontal boards one column at a time.
 * Only the traversal changes. Tile coordinates and spans always use physical X/Y. */
internal open class BoardGrid(val lanes: Int = TileGrid.COLUMNS, val horizontal: Boolean = false) {
    init {
        require(lanes in TileGrid.COLUMNS..Long.SIZE_BITS)
    }

    private val Tile.lane get() = if (horizontal) y else x
    private val Tile.span get() = if (horizontal) rows else cols
    private val Tile.start get() = if (horizontal) x else y
    private val Tile.length get() = if (horizontal) cols else rows
    private fun Tile.at(lane: Int, start: Int) =
        if (horizontal) copy(x = start, y = lane) else copy(x = lane, y = start)

    fun clamp(t: Tile) = t.at(t.lane.coerceIn(0, lanes - t.span), t.start.coerceAtLeast(0))

    fun resize(t: Tile, cols: Int, rows: Int, anchor: Boolean = true): Tile {
        val available = lanes - t.lane.coerceIn(0, lanes - 1)
        val maxCols = if (anchor && !horizontal) minOf(available, TileGrid.COLUMNS) else TileGrid.COLUMNS
        val maxRows = if (anchor && horizontal) minOf(available, TileGrid.MAX_ROWS) else TileGrid.MAX_ROWS
        val resized = t.copy(size = TileGrid.sizeCode(cols.coerceIn(1, maxCols), rows.coerceIn(1, maxRows)))
        // An unplaced tile still requests the first vacancy, even after a size change.
        return if (t.x == -1 && t.y == -1) resized else clamp(resized)
    }
    private val order = compareBy<Tile>({ it.start }, { it.lane })

    private inner class Cells {
        private val masks = HashMap<Int, Long>()

        fun fits(t: Tile, lane: Int, start: Int): Boolean {
            val mask = ((1L shl t.span) - 1) shl lane
            for (index in start until start + t.length) {
                if (((masks[index] ?: 0L) and mask) != 0L) return false
            }
            return true
        }

        fun occupy(t: Tile) {
            val mask = ((1L shl t.span) - 1) shl t.lane
            for (index in t.start until t.start + t.length) masks[index] = (masks[index] ?: 0L) or mask
        }

        fun vacancy(t: Tile): Tile {
            var start = 0
            while (true) {
                for (lane in 0..lanes - t.span) {
                    if (fits(t, lane, start)) return t.at(lane, start)
                }
                start++
            }
        }
    }

    fun normalize(input: List<Tile>, compact: Boolean = false): List<Tile> {
        val result = ArrayList<Tile>()
        val auto = ArrayList<Tile>()
        val seen = HashSet<String>()
        val cells = Cells()
        for (source in input) {
            if (source.id.isBlank() || !seen.add(source.id)) continue
            val code = TileGrid.sizeCode(source.cols, source.rows)
            val t = if (source.size == code) source else source.copy(size = code)
            if (!compact && t.lane in 0..lanes - t.span && t.start in 0..10000 && cells.fits(t, t.lane, t.start)) {
                cells.occupy(t)
                result.add(t)
            } else {
                auto.add(t)
            }
        }
        // Explicit positions have priority over newly pinned or malformed entries.
        for (t in auto) {
            val spot = cells.vacancy(t)
            cells.occupy(spot)
            result.add(spot)
        }
        return result.sortedWith(order)
    }

    fun split(input: List<Tile>, group: Tile): List<Tile> {
        if (group !in input || group.members.isEmpty()) return input
        val others = input.filterNot { it == group }
        val restore = group.members.filter { key -> key.isNotBlank() && others.none { it.includes(key) } }
        return normalize(others + restore.mapIndexed { i, key ->
            if (i == 0) Tile(key, group.size, group.x, group.y) else Tile(key)
        })
    }

    fun place(input: List<Tile>, change: Tile): List<Tile> {
        val target = clamp(change)
        val cells = Cells()
        val result = ArrayList<Tile>()
        result.add(target)
        cells.occupy(target)
        // Push only overlapping neighbours along the scrolling axis. Preserve every other gap.
        for (t in input.sortedWith(order)) {
            if (t.id == target.id) continue
            var start = t.start
            while (!cells.fits(t, t.lane, start)) start++
            val final = if (start == t.start) t else t.at(t.lane, start)
            cells.occupy(final)
            result.add(final)
        }
        return result.sortedWith(order)
    }
}

/** Default phone layout and operations independent of board dimensions. */
internal object TileGrid : BoardGrid() {
    const val FACE_COUNT = 6
    const val COLUMNS = 6
    const val MAX_ROWS = 6
    fun sizeCode(cols: Int, rows: Int) = when {
        cols == 1 && rows == 1 -> "s"
        cols == 2 && rows == 2 -> "m"
        cols == 4 && rows == 2 -> "w"
        else -> "${cols}x$rows"
    }

    fun group(id: String, title: String, items: List<String>, original: Tile? = null, legacy: Boolean = false): Tile? {
        val base = (original ?: Tile(id)).copy(id = id)
        if (!base.stack && !base.folder) return null
        // Old groups can contain local tools. Restore those separately during migration.
        if (!legacy && items.any { it.isNotBlank() && !Tile(it).appTile }) return null
        // 0.3.7 saved the five visible directions. The new back face is appended.
        val padded = if (base.stack && items.size == FACE_COUNT-1) items + "" else items
        val members = padded.map { if (it.isNotBlank() && Tile(it).simple) it else "" }
        val used = members.filter(String::isNotEmpty).distinct()
        if (used.size < 2) return null
        if (base.stack && (members.size != FACE_COUNT || members[0].isEmpty() ||
                used.size != members.count(String::isNotEmpty))) return null
        return base.copy(members = if (base.stack) members else used,
            title = title.trim().ifBlank { if (base.stack) "聚合磁贴" else "文件夹" })
    }

    /** Reorder the draft only. A front moved to an empty position must not be
     * promoted straight back by regroup() when the layout is saved. */
    fun moveFace(slots: List<String>, from: Int, to: Int): List<String> {
        if (slots.size != FACE_COUNT || from !in slots.indices || to !in slots.indices ||
            from == to || slots[from].isBlank()) return slots
        val moved = slots.toMutableList()
        java.util.Collections.swap(moved, from, to)
        if (from == 0 && moved[0].isBlank()) {
            val next = moved.indices.firstOrNull { it != to && moved[it].isNotBlank() }
            if (next != null) java.util.Collections.swap(moved, 0, next)
        }
        return moved
    }

    /** Preserve the other face positions. Promote a single surviving neighbor only
     * if the front was removed. A singleton inherits the grid footprint. */
    fun regroup(original: Tile, slots: List<String>): Tile? {
        if (!original.stack && !original.folder) return null
        if (original.stack && slots.size != FACE_COUNT) return null
        val remaining = slots.filter(String::isNotBlank)
        if (remaining.isEmpty() || remaining.any { !Tile(it).appTile } ||
            remaining.distinct().size != remaining.size) return null
        if (remaining.size == 1) return Tile(remaining.first(), original.size, original.x, original.y)
        if (original.folder) return original.copy(members = remaining)
        val faces = slots.toMutableList()
        if (faces[0].isBlank()) {
            val first = faces.indexOfFirst(String::isNotBlank)
            faces[0] = faces[first]
            faces[first] = ""
        }
        return original.copy(members = faces)
    }

    fun removeFace(stack: Tile, app: String): Tile? {
        if (!stack.stack || app.isBlank() || app !in stack.members) return null
        // The live cube can be rotated. Match the app in the saved arrangement.
        return regroup(stack, stack.members.map { if (it == app) "" else it })
    }

    fun merge(input: List<Tile>, source: Tile, dest: Tile, newId: String): List<Tile> {
        if (source !in input || dest !in input || !dest.accepts(source)) return input
        val folder = if (dest.folder) dest.copy(members = dest.members + source.id)
            else group(newId, "文件夹", listOf(dest.id, source.id), dest) ?: return input
        return input.filterNot { it == source }.map { if (it == dest) folder else it }
    }
}
