package com.metrostart.launcher

import kotlin.random.Random

private fun verifySnapshot(tiles: List<Tile>) {
    check(tiles.distinctBy { it.id }.size == tiles.size)
    for ((i,t) in tiles.withIndex()) {
        check(t.x >= 0 && t.y >= 0 && t.x + t.cols <= 6)
        check(tiles.drop(i + 1).none { t.overlaps(it) })
    }
}

fun main() {
    val sizes = listOf("m","m","m","m","w","w","s","s","s","s","w","m","s","s","s","s","s","s")
    val initial = TileGrid.normalize(sizes.mapIndexed { i, s -> Tile(i.toString(), s) })
    verifySnapshot(initial)
    check(initial.maxOf { it.end } == 9)
    val withoutMail = initial.filterNot { it.id == "3" }
    val shifted = TileGrid.place(withoutMail, Tile("0","m",0,2))
    check(shifted.filterNot { it.id == "0" } == withoutMail.filterNot { it.id == "0" })
    val displaced = TileGrid.place(initial, Tile("1","m",4,0))
    check(displaced.single { it.id == "2" } == Tile("2","m",4,2))
    check(initial[1].x == 2 && initial[1].y == 0)
    check(TileGrid.place(initial, Tile("2","w",4,0)).single { it.id == "2" }.x == 2)
    val invalid = TileGrid.normalize(listOf(Tile("1","f",Int.MAX_VALUE,Int.MAX_VALUE), Tile(""), Tile("2","s",0,0), Tile("2")))
    verifySnapshot(invalid)
    check(invalid.size == 2)
    check(invalid.first().id == "2")
    val group = TileGrid.merge(initial, initial[0], initial[1], "folder:a")
    check(group.first() == initial[1].copy(id="folder:a",members=listOf("1","0"),title="文件夹"))
    check(group.drop(1) == initial.drop(2))
    val expanded = TileGrid.merge(group,group[1],group.first(),"folder:a")
    check(expanded.first().members == listOf("1","0","2"))
    check(group.first().members.size == 2 && initial.first().members.isEmpty())
    val split = TileGrid.split(expanded,expanded.first())
    verifySnapshot(split)
    check(split.map { it.id }.toSet() == initial.map { it.id }.toSet())
    check(!group.first().accepts(Tile("widget:2")) && !group.first().accepts(Tile("0")))
    check(!group.first().accepts(Tile("folder:b")))
    val invalidGroup=TileGrid.group("stack:x","",listOf("0","1","","","1"))
    check(invalidGroup == null && TileGrid.group("folder:x","",listOf("widget:2","0")) == null)
    val stack=TileGrid.group("stack:x","",listOf("0","1","2","3","4"),initial[0])!!
    for (d in 1..4) {
        val side = Edge.entries.single { it.slot == d }
        val cube = StackCube(stack.members)
        check(cube.turn(side).front == d.toString() && cube.turn(side).turn(side.opposite).front == "0")
        check(TileGrid.resize(stack,d,d).members == stack.members)
    }
    check(StackCube(listOf("0","","2","","","")).turn(Edge.RIGHT).front == "0")
    check(!stack.accepts(Tile("2")) && !initial[1].accepts(stack))
    println("PASS: merge, append, split, all four directions, repeat, unassigned, isolation.")
    var samples = initial
    val random = Random(3276)
    var free = 0
    repeat(10_000) { n ->
        if (n % 47 == 0) samples = TileGrid.normalize(samples, compact = true)
        val source = samples.random(random)
        val next = source.copy(size = listOf("s","m","w").random(random), x = random.nextInt(8) - 1, y = random.nextInt(24) - 1)
        val result = TileGrid.place(samples, next)
        verifySnapshot(result)
        check(result.size == samples.size)
        if (next.x >= 0 && next.y >= 0 && next.x + next.cols <= 6 && samples.none { it.id != next.id && it.overlaps(next) }) {
            check(result.contains(next))
            check(result.filterNot { it.id == source.id } == samples.filterNot { it.id == source.id })
            free++
        }
        check(TileGrid.normalize(result) == result)
        samples = result
    }
    for (w in 1..6) for (h in 1..6) {
        val changed = TileGrid.resize(initial.first(), w, h)
        check(changed.cols == w && changed.rows == h)
        val list = TileGrid.place(initial, changed)
        check(changed == list.first() && list == TileGrid.normalize(list))
        verifySnapshot(list)
    }
    val edge = initial.first { it.x == 5 }
    check(TileGrid.resize(edge, 9, 12) == edge.copy(size = "1x6"))
    check(TileGrid.resize(edge, 4, 2, false) == edge.copy(size = "w", x = 2))
    check(TileGrid.resize(edge, 0, 0) == edge.copy(size = "s"))
    check(TileGrid.normalize(listOf(edge.copy(size = "7x9"))).single().size == "m")
    repeat(10_000) { n ->
        if (n % 51 == 0) samples = initial
        val original = samples.random(random)
        val w = random.nextInt(-2, 9)
        val h = random.nextInt(-2, 9)
        val change = TileGrid.resize(original, w, h)
        check(change.x == original.x && change.y == original.y)
        check(change.cols == w.coerceIn(1, 6 - original.x) && change.rows == h.coerceIn(1, 6))
        val next = TileGrid.place(samples, change)
        if (samples.none { it.id != change.id && it.overlaps(change) }) {
            check(next.filterNot { it.id == change.id } == samples.filterNot { it.id == change.id })
        }
        check(next.contains(change) && TileGrid.normalize(next) == next)
        verifySnapshot(next)
        samples = next
    }
    println("PASS: all 36 spans, 10k drag resizes with fixed origin, persistence and collision checks.")
    println("PASS: 10k moves incl. " + free + " free placements, zero overlap. Initial, migration, preservation, shift and clamp assertions passed.")
}
