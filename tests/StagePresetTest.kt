package com.metrostart.launcher

fun main() {
    val apps = listOf("clock/.Clock", "photos/.Photos", "settings/.Main")
    val studio = StagePreset(apps, .35f, 1.25f)
    check(studio.resolve(apps.reversed()) == apps)
    check(studio.resolve(listOf("settings/.Main", "photos/.New")) == listOf("photos/.New", "settings/.Main"))
    check(studio.resolve(listOf("photos/.A", "photos/.B", "profile:2:clock/.Clock")).isEmpty())
    check(studio.resolve(apps + "photos/.Other") == apps)
    check(studio.resolve(emptyList()).isEmpty())

    val tile = studio.tile("first", "Studio").copy(x = 2, y = 3, size = "w")
    val ordinary = Tile(apps.first(), x = 0, y = 0)
    check(!tile.simple && !tile.appTile && !tile.accepts(ordinary) && !ordinary.accepts(tile))
    val placed = BoardGrid().normalize(StagePreset.merge(listOf(ordinary), tile))
    check(placed == listOf(ordinary, tile))
    check(!studio.railOnRight)
    val resized = studio.copy(railWidth = .24f, railPosition = 0f, railOnRight = true)
    val updated = StagePreset.merge(placed, resized.tile("second", "Studio"))
    check(updated == listOf(ordinary, tile.copy(workspace = resized)))
    check(StagePreset.merge(updated, resized.tile("second", "Studio")) == updated)
    check(StagePreset.merge(updated, studio.tile("third", "Separate")).size == 3)
    check(StagePreset.merge(updated, StagePreset(apps.reversed(), .25f, 0f).tile("fourth", "Studio")).size == 3)
    val inner = tile.copy(x = 6, y = 0, size = "3x2")
    check(updated.withPlacements(listOf(inner)).first() == inner.copy(workspace = resized))
    check(BoardGrid(12, true).normalize(updated.withPlacements(emptyList())).any { it.workspace == resized })

    // A live edit targets an exact ID, even when two saved workspaces
    // have converged on the same name and app list.
    val second = studio.tile("second", tile.title).copy(size = "l", x = 0, y = 10)
    val pinned = placed + second
    val pin = StagePin()
    val edits = mutableMapOf<String, StagePreset>()
    fun observe(value: StagePreset?) = pin.changed(value) { id, next -> edits[id] = next }
    observe(resized) // ordinary unpinned workspace
    pin.bind(tile.id, studio)
    observe(studio)
    observe(null) // last pane closed or switching boards
    check(edits.isEmpty())
    val changed = resized.copy(apps = listOf("photos/.Photos", "clock/.Clock", "files/.Main"))
    observe(changed)
    observe(null)
    check(edits == mapOf(tile.id to changed))
    pin.bind(second.id, studio)
    observe(studio.copy(railOnRight = true))
    val reordered = studio.copy(apps = apps.reversed(), railPosition = .5f, railOnRight = true)
    observe(reordered)
    pin.bind(tile.id, changed)
    observe(changed)
    val saved = StagePreset.update(pinned, edits)
    check(saved == listOf(ordinary, tile.copy(workspace = changed), second.copy(workspace = reordered)))
    check(StagePreset.update(saved, edits) == saved)
    check(StagePreset.update(placed, mapOf(second.id to changed, ordinary.id to changed)) == placed)
    check(StagePreset.update(emptyList(), edits).isEmpty())
    check(StagePreset.merge(pinned, second.copy(workspace = resized)) == placed + second.copy(workspace = resized))
    for (layout in BoardLayout.entries) {
        val placement = if (layout == BoardLayout.PHONE) tile else inner
        check(saved.withPlacements(listOf(placement)).first() == placement.copy(workspace = changed))
    }
    edits.clear()
    pin.bind(null, null)
    observe(studio)
    check(pin.id == null && edits.isEmpty())

    val maximum = List(WindowSizing.MAX_WINDOWS) { "app$it/.Main" }
    val released = mutableListOf<String>()
    val sessions = StageSessions<String> { released.add(it) }
    val three = listOf("clock/.Clock", "files/.Main", "profile:4:clock/.Clock")
    val seven = listOf("files/.Main") + maximum.take(6)
    sessions.remember("small", three.reversed())
    sessions.remember("large", seven.drop(1) + seven.first())
    check(sessions.order("small", three) == three.reversed())
    check(sessions.order("large", seven).first() == maximum.first())
    check(sessions.order("other", three) == three)
    check(sessions.order("small", three.take(2)) == three.take(2)) // missing primary choice
    check(sessions.order("small", three.drop(1)) == three.drop(1).reversed())
    check(sessions.order(null, three) == three)
    // Nine distinct instances across two tiles. The shared task stays active.
    var active = seven
    var opened = seven.size
    repeat(8) { i ->
        val target = if (i % 2 == 0) three else seven
        val next = target.map { app ->
            active.find { it == app } ?: sessions.take(app) ?: app.also { opened++ }
        }
        (active - target.toSet()).forEach { sessions.park(it, it) }
        check(next == target)
        active = next
    }
    check(opened == 9 && released.isEmpty())
    check(sessions.take("clock/.Other") == null && released == listOf(three.first()))
    check(sessions.take(three.last()) == three.last())
    check(sessions.take(three.last()) == null)
    maximum.forEach { sessions.park(it, it) }
    sessions.park("extra/.Main", "extra")
    check(released.last() == maximum.first())
    sessions.releaseParked()
    check(released.size == maximum.size + 2 && released.last() == "extra")
    check(WindowSizing.canOpenDisplay(15, 7))
    check(!WindowSizing.canOpenDisplay(16, 7) && !WindowSizing.canOpenDisplay(8, 8))
    check(studio.copy(apps = maximum).apps.size == WindowSizing.MAX_WINDOWS)
    val twins = studio.copy(apps = listOf("clock/.Clock", "profile:4:clock/.Clock"))
    check(twins.resolve(twins.apps.reversed()) == twins.apps)
    check(twins.resolve(listOf("profile:4:clock/.New")) == listOf("profile:4:clock/.New"))
    check(twins.resolve(listOf("profile:5:clock/.Clock", "clock/.Clock")) == listOf("clock/.Clock"))
    check(AppInstance.serial(twins.apps.last()) == 4L)
    check(AppInstance.component(twins.apps.last()) == twins.apps.first())
    for (invalid in listOf(emptyList(), maximum + "x/.Other", apps + "clock/.Other", listOf("a/b/c"),
        listOf("/b"), listOf("bad/"), listOf("widget:7"), twins.apps + "profile:4:clock/.Other",
        listOf("profile:04:clock/.Clock"), listOf("profile:-1:clock/.Clock"), listOf("profile:4:/a"),
        listOf("profile:4:profile:1:clock/.Clock"), listOf("profile:clock/.Clock"), listOf("a/\nb"))) {
        check(runCatching { studio.copy(apps = invalid) }.isFailure)
    }
    for (bad in listOf(-1f, 9f, Float.NaN, Float.POSITIVE_INFINITY)) {
        check(runCatching { studio.copy(railWidth = bad) }.isFailure)
        check(runCatching { studio.copy(railPosition = bad) }.isFailure)
    }
    println("PASS: workspace pins, named updates, fold layouts, invalid data and app resolution")
}
