package com.metrostart.launcher

import kotlin.random.Random

private fun Tile.transposed() = copy(size = TileGrid.sizeCode(rows, cols), x = y, y = x)

private fun verifyGrid(grid: BoardGrid, tiles: List<Tile>) {
    check(grid.normalize(tiles) == tiles)
    for ((i, t) in tiles.withIndex()) {
        check(t.x >= 0 && t.y >= 0)
        check(if (grid.horizontal) t.end <= grid.lanes else t.x + t.cols <= grid.lanes)
        check((0 until i).none { t.overlaps(tiles[it]) })
    }
}

fun main() {
    val landscape = BoardGrid(10, horizontal = true)
    val tiles = listOf(Tile("wide", "w"), Tile("small", "s"), Tile("large", "6x6"), Tile("next", "m"))
    val packed = landscape.normalize(tiles)
    check(packed == listOf(Tile("wide", "w", 0, 0), Tile("small", "s", 0, 2),
        Tile("large", "6x6", 0, 3), Tile("next", "m", 4, 0)))
    val edge = Tile("edge", "s", 17, 9)
    check(landscape.resize(Tile("new"), 4, 2) == Tile("new", "w"))
    check(landscape.resize(edge, 8, 7) == edge.copy(size = "6x1"))
    check(landscape.resize(edge, 4, 2, anchor = false) == edge.copy(size = "w", y = 8))
    check(landscape.clamp(Tile("a", "w", -2, 30)) == Tile("a", "w", 0, 8))
    check(landscape.normalize(listOf(Tile("a", "m", 3, 9), edge, edge)) ==
        listOf(Tile("a", "m", 0, 0), edge))
    val moved = landscape.place(packed + edge, edge.copy(x = 0, y = 0))
    check(moved == listOf(edge.copy(x = 0, y = 0), packed[1], packed[2],
        packed[0].copy(x = 1), packed[3].copy(x = 5)))
    check(landscape.normalize(packed + edge, compact = true).single { it.id == "edge" } == edge.copy(x = 0))

    // Splitting a group or resolving duplicate aliases must keep its distant column.
    val folder = TileGrid.group("folder:apps", "apps", listOf("one", "two"), edge)!!
    val unique = TileRules { it }.unique(listOf(folder, Tile("one")), grid = landscape)
    check(unique == listOf(folder))
    check(landscape.split(unique, folder) == listOf(Tile("two", "m", 0, 0), edge.copy(id = "one")))

    // Both axes must make equivalent decisions even across bit 31 and bit 63 of a lane mask.
    val random = Random(1703)
    for (lanes in listOf(6, 9, 12, 33, 64)) {
        val vertical = BoardGrid(lanes)
        val horizontal = BoardGrid(lanes, horizontal = true)
        val line = List(lanes + 1) { Tile("cell$it", "s") }
        check(vertical.normalize(line) == line.mapIndexed { i, t -> t.copy(x = i % lanes, y = i / lanes) })
        check(horizontal.normalize(line) == line.mapIndexed { i, t -> t.copy(x = i / lanes, y = i % lanes) })
        var board = vertical.normalize(List(28) { Tile("tile$it") })
        repeat(400) { i ->
            val original = board.random(random)
            val w = random.nextInt(-1, 9)
            val h = random.nextInt(-1, 9)
            val anchor = i % 2 == 0
            val sized = vertical.resize(original, w, h, anchor)
            check(sized.transposed() == horizontal.resize(original.transposed(), h, w, anchor))
            if (anchor) check(sized.x == original.x && sized.y == original.y)
            val change = sized.copy(x = random.nextInt(-3, lanes + 3), y = random.nextInt(-3, 65))
            val next = vertical.place(board, change)
            val rotated = horizontal.place(board.map { it.transposed() }, change.transposed())
            check(next.size == board.size && vertical.clamp(change) in next)
            check(next.map { it.transposed() } == rotated)
            verifyGrid(vertical, next)
            verifyGrid(horizontal, rotated)
            board = if (i % 25 == 0) vertical.normalize(next, compact = true) else next
        }
    }
    println("PASS: portrait and landscape grids, free slots, group positions and 2,000 paired edits across 6–64 lanes.")
}
