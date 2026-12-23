package com.metrostart.launcher

import kotlin.random.Random

fun main() {
    // Same six apps: two rows of normal tiles in a page, one row when expanded.
    check(FolderCells(6, 3).rows == 2 && FolderCells(6, 6).rows == 1)
    check(FolderCells(7, 6).rows == 2)
    for (count in 2..240) for (lanes in 1..15) {
        val strip = FolderCells(count, lanes, sideways = true, minColumns = 5)
        check(strip.rows <= lanes && strip.columns >= 5 && strip.columns * strip.rows >= count)
        val vertical = FolderCells(count, lanes)
        check(vertical.columns == lanes && vertical.rows * lanes >= count && (vertical.rows - 1) * lanes < count)
    }
    val folder = Tile("folder:demo", "m", 0, 0, listOf("one", "two", "three"), "work")
    check(folder.reorderMember("one", 2).members == listOf("two", "three", "one"))
    check(folder.reorderMember("three", 1).members == listOf("one", "three", "two"))
    check(folder.reorderMember("other", 1) == folder && folder.reorderMember("one", -1) == folder)
    val pair = folder.copy(members = folder.members.take(2))
    val base = listOf(pair, Tile("app", "m", 2, 0))
    val extracted = TileGrid.takeMember(base, pair, "one", Tile("one", "m", 2, 0))
    check(extracted.first { it.id == "two" } == Tile("two", "m", 0, 0))
    check(extracted.first { it.id == "app" }.y == 2)
    check(TileGrid.takeMember(base, pair, "unknown", null) == base)
    check(TileGrid.takeMember(base, pair, "two", null).none { it.includes("two") })
    val rng = Random(187)
    for (landscape in listOf(false, true)) repeat(160) {
        val board = BoardGrid(if (landscape) 9 else 6, landscape)
        val input = board.normalize(listOf(folder) + List(14) { i ->
            Tile("app:$i", TileGrid.sizeCode(rng.nextInt(1, 5), rng.nextInt(1, 6)))
        })
        val group = input.first { it.folder }
        val saved = input.toList()
        val plan = FolderLayout(input, group, board.lanes, landscape)
        fun start(t: Tile) = if (landscape) t.x else t.y
        fun stop(t: Tile) = if (landscape) t.x + t.cols else t.end
        check(stop(group) <= plan.cut && group.id !in plan.shifts)
        val expanded = input.map { tile ->
            val d = plan.shifts[tile.id] ?: return@map tile
            if (landscape) tile.copy(x = tile.x + d + 5) else tile.copy(y = tile.y + d + 5)
        }
        for (tile in expanded) {
            check(stop(tile) <= plan.cut || start(tile) >= plan.cut + 5)
            check(expanded.none { other -> other !== tile && other.overlaps(tile) })
        }
        check(expanded.maxOf(::stop) <= input.maxOf(::stop) + plan.extra + 5)
        check(saved == input)
        val moved = board.takeMember(input, group, "two", Tile("two"))
        check(moved.count { it.includes("two") } == 1 && moved.any { it.id == "two" })
        check(moved.first { it.folder }.members == listOf("one", "three"))
    }
    println("PASS: 320 inline folder layouts, ordering, dropping onto Start and dissolving pairs.")
}
