package com.metrostart.launcher

/**
 * A transient break in the board, expressed in cells along the scrolling axis.
 * The saved tile coordinates never include the space occupied by an open folder.
 */
internal class FolderLayout(tiles: List<Tile>, folder: Tile, lanes: Int, val horizontal: Boolean) {
    private fun Tile.start() = if (horizontal) x else y
    private fun Tile.stop() = if (horizontal) x + cols else end
    private fun Tile.lanes() = if (horizontal) y until end else x until x + cols

    val cut: Int
    val shifts = HashMap<String, Int>()
    val extra: Int
    init {
        // Prefer the next complete row if a neighbour extends slightly past the folder.
        val edge = folder.stop()
        cut = (edge..edge + 1).firstOrNull { line -> tiles.none { it.start() < line && it.stop() > line } } ?: edge
        val occupied = IntArray(lanes) { cut }
        val last = tiles.maxOf { it.stop() }
        for (t in tiles.sortedBy { it.start() }) {
            if (t.stop() <= cut) continue
            val start = maxOf(t.start(), t.lanes().maxOf { occupied[it] })
            shifts[t.id] = start - t.start()
            for (i in t.lanes()) occupied[i] = start + t.stop() - t.start()
        }
        extra = maxOf(0, occupied.max() - last)
    }
}

internal fun Tile.reorderMember(id: String, position: Int): Tile {
    val from = members.indexOf(id)
    if (!folder || from < 0 || position !in members.indices || from == position) return this
    return copy(members = members.toMutableList().apply { add(position, removeAt(from)) })
}

/** A folder of two dissolves into the remaining tile at the original coordinates. */
internal fun BoardGrid.takeMember(tiles: List<Tile>, group: Tile, id: String, pin: Tile?): List<Tile> {
    if (!group.folder || group !in tiles || id !in group.members || (pin != null && pin.id != id)) return tiles
    val remaining = TileGrid.regroup(group, group.members - id) ?: return tiles
    val layout = tiles.map { if (it == group) remaining else it }
    return when {
        pin == null -> layout
        pin.x < 0 || pin.y < 0 -> normalize(layout + pin)
        else -> place(layout, pin)
    }
}

/** A vertical grid fills rows. The sideways strip grows only when it runs
 * out of space underneath the header, keeping its actions reachable. */
internal class FolderCells(count: Int, lanes: Int, sideways: Boolean = false, minColumns: Int = 1) {
    private val across = maxOf(1, lanes)
    val columns = if (sideways) maxOf(1, minColumns, (count + across - 1) / across) else across
    val rows = (count + columns - 1) / columns
}
