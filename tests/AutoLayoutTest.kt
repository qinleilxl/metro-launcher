package com.metrostart.launcher

fun main() {
    val grid = BoardGrid()
    fun apps(n: Int) = grid.normalize(List(n) { Tile("app$it") })
    fun checkBoard(pins: List<Tile>, board: BoardGrid, notices: Set<String> = emptySet()): List<LayoutPlan> {
        val plans = AutoLayout.proposals(pins, board, notices)
        check(plans.map { it.template }.toSet() == LayoutTemplate.entries.toSet())
        for (plan in plans) {
            val output = plan.tiles
            check(plan.preserves(pins))
            check(output.map { it.id }.sorted() == pins.map { it.id }.sorted())
            check(output == board.normalize(output))
            for ((i, t) in output.withIndex()) {
                check(t.x >= 0 && t.y >= 0 && (if (board.horizontal) t.end else t.x + t.cols) <= board.lanes)
                check((0 until i).none { t.overlaps(output[it]) })
                val source = pins.single { it.id == t.id }
                check(source.title == t.title && source.members == t.members)
                if (!source.simple || "x" in source.size) check(t.size == source.size)
            }
            val next = AutoLayout.next(plans.distinctBy { it.tiles }, plan)
            if (plans.any { it.tiles != output }) check(next != null && next.tiles != output)
            else check(next == null)
        }
        return plans
    }

    check(AutoLayout.proposals(emptyList(), grid).isEmpty())
    for (n in 1..100) {
        val pins = apps(n)
        val original = pins.toList()
        val plans = checkBoard(pins, grid)
        check(pins == original)
        check(plans.all { p -> p.tiles.all { it.size == "s" || it.size == "m" } })
        if (n > 1) check(plans.first().tiles != pins)
        val unique = plans.map { it.tiles }.distinct().size
        if (n >= 11) check(unique == 6) { "Repeated app layout for $n pins" }
        val alternatives = AutoLayout.alternatives(plans, pins)
        check(alternatives.none { it.tiles == pins })
        if (alternatives.size > 1) {
            var plan = alternatives.first()
            val seen = mutableSetOf<List<Tile>>()
            repeat(alternatives.size) {
                check(seen.add(plan.tiles))
                plan = requireNotNull(AutoLayout.next(alternatives, plan))
            }
            check(plan == alternatives.first())
        }
        for (plan in plans.filter { it.tiles == pins })
            check(AutoLayout.next(alternatives, plan) == alternatives.firstOrNull())
    }
    val medium = apps(24)
    val plain = AutoLayout.proposals(medium, grid).associate { it.template to it.tiles }
    fun List<Tile>.at(x: Int, y: Int) = first { it.x == x && it.y == y }
    val classic = plain.getValue(LayoutTemplate.CLASSIC)
    check(classic.at(0, 0).size == "m" && classic.at(4, 0).size == "m")
    for (y in 0..1) for (x in 2..3) check(classic.at(x, y).size == "s")
    val row = plain.getValue(LayoutTemplate.STRIPE)
    for (x in 0..5) check(row.at(x, 2).size == "s")
    val top = plain.getValue(LayoutTemplate.FOCUS)
    for (y in 0..1) for (x in 0..3) check(top.at(x, y).size == "s")
    check(plain.getValue(LayoutTemplate.WEAVE).at(2, 2).size == "s")
    check(plain.getValue(LayoutTemplate.ALTERNATING).at(4, 0).size == "s")
    check(plain.getValue(LayoutTemplate.COMPACT).at(0, 0).size == "s")
    val notice = checkBoard(medium, grid, setOf("app13"))
    check(notice.any { plan -> plan.tiles.any { it.size == "w" } })
    check(notice.all { plan -> plan.tiles.none { it.size == "w" && it.id != "app13" } })
    val initial = grid.normalize("phone sms people mail calendar photo camera web store settings weather music clock calc note battery files theme"
        .split(' ').mapIndexed { i, id -> Tile(id, when (i) { 4, 5, 10 -> "w"; in 6..9, in 12..17 -> "s"; else -> "m" }) })
    val live = checkBoard(initial, grid)
    check(live == AutoLayout.proposals(initial, grid))
    check(live.map { it.tiles }.distinct().size == 6)
    check(live.single { it.template == LayoutTemplate.WEAVE }.tiles.at(0, 0).id == "photo")
    check(live.single { it.template == LayoutTemplate.COMPACT }.tiles.none { it.size == "w" })
    val fixed = listOf(
        Tile("widget:1", "5x3"), Tile("widget:2", "w"), Tile("widget:3", "6x6"),
        Tile("folder:1", members = listOf("a", "b"), title = "Work"),
        Tile("stack:1", "s", members = listOf("c", "d", "", "e", "", "f"), title = "Friends"),
        Tile("custom", "3x2"), Tile("large", "4x4"))
    for (lanes in listOf(6, 7, 9, 12, 64)) for (horizontal in listOf(false, true)) {
        val board = BoardGrid(lanes, horizontal)
        checkBoard(board.normalize(fixed), board)
        for (n in listOf(1, 2, 5, 11, 16, 18, 30, 75)) {
            checkBoard(board.normalize((fixed + initial + apps(n)).shuffled(kotlin.random.Random(n))), board)
        }
    }
    val snapshot = grid.normalize(fixed)
    val plan = AutoLayout.proposals(snapshot, grid).first()
    val widget = plan.tiles.single { it.id == "widget:2" }
    check(!plan.preserves(snapshot.filter { it != snapshot.first() }))
    check(!plan.preserves(snapshot.map { if (it.id == widget.id) it.copy(size = "m") else it }))
    check(!plan.preserves(snapshot.map { if (it.stack) it.copy(members = it.members.reversed()) else it }))
    check(!plan.preserves(snapshot.map { if (it.folder) it.copy(title = "Renamed") else it }))
    check(!plan.copy(tiles = List(snapshot.size) { widget }).preserves(snapshot))
    println("PASS: six layout templates, all-medium apps, notifications, special tiles, groups and both grid axes.")
}
