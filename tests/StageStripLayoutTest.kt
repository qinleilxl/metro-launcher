package com.metrostart.launcher

fun main() {
    for (density in listOf(1f, 1.5f, 2f, 2.625f, 3.5f)) {
        for ((w, h) in listOf(320 to 568, 240 to 280, 365 to 820, 812 to 331, 960 to 720, 1400 to 940)) {
            val width = (w * density).toInt()
            val height = (h * density).toInt()
            val full = StageStripLayout.fit(width, height, 0, density)
            check(full.closed <= height / 3 && full.closed < full.open)
            check(full.cell * full.columns <= width)
            check(full.cell / density >= 43)
            for (ime in listOf(0, height / 3, height * 2 / 3, height - 30)) {
                val panel = StageStripLayout.fit(width, height, ime, density)
                check(panel.closed == full.closed)
                check(panel.open <= height - ime)
                check(panel.columns * panel.cell + panel.searchColumn <= width)
                if (panel.searchColumn == 0) check(panel.columns == full.columns && panel.cell == full.cell)
                else check(panel.search <= panel.row * 2 && panel.columns >= 3)
            }
        }
    }

    val landscapeIme = StageStripLayout.fit(1492, 528, 358, 2f)
    check(landscapeIme.searchColumn >= 320 && landscapeIme.row >= 68 && landscapeIme.open <= 170)
    for (columns in listOf(1, 5, 8, 14, 27)) {
        for (count in listOf(0, 1, 2, 6, 12, 17, 27, 32, 213)) {
            for (anchor in 0..count) {
                val grid = StageStripRows(count, columns, anchor, true)
                val indices = (0 until grid.width).flatMap { listOf(grid.index(it), grid.index(it, 1)) }
                check(indices.filter { it >= 0 }.sorted() == (0 until count).toList())
                val first = anchor.coerceAtMost((count - columns).coerceAtLeast(0))
                for (i in 0 until minOf(count, columns)) check(grid.index(grid.startColumn + i) == first + i)
                val single = StageStripRows(count, columns, first, false)
                check(single.startColumn == first && single.width == count)
            }
        }
    }

    check(StageStripLayout.settle(.40f, 0f, false))
    check(!StageStripLayout.settle(.20f, 0f, false))
    check(StageStripLayout.settle(.80f, 0f, true))
    check(!StageStripLayout.settle(.52f, 0f, true))
    check(StageStripLayout.settle(.10f, 780f, false))
    check(!StageStripLayout.settle(.81f, -620f, true))
    val key = StageStripMatch("Ｂ 站 关注", "tv.danmaku.bili")
    check(key.matches(stripKey(" b  站 ")) && key.matches(stripKey("DANMAKU")))
    check(!key.matches(stripKey("other")))
    val original = "com.tencent.mm"
    val copy = AppInstance.id(original, 999L)
    val entries = listOf(StageStripMatch("微信", original), StageStripMatch("Ⅱ · 微信", original, copy))
    for (query in listOf("", "微信", "tencent.mm")) {
        fun visible(vararg used: String) = entries.indices.filter { entries[it].matches(query, used.toSet()) }
        check(visible(original) == listOf(1))
        check(visible(copy) == listOf(0))
        check(visible(original, copy).isEmpty())
        check(visible() == listOf(0, 1))
    }
    val order = StageStripOrder()
    val catalog = listOf("a", "b", original, copy, "z")
    fun rank(tasks: List<String> = emptyList(), history: List<String> = emptyList()) =
        order.rank(catalog, tasks, history) { it }
    check(rank() == catalog)
    // A clone's launcher aliases and its owner's profile must never share a score.
    check(rank(history = listOf("$copy/.OldAlias")) == listOf(copy, "a", "b", original, "z"))
    val tasks = listOf("z", copy, copy, "b")
    val recent = listOf("$original/.Main", "$copy/.Main")
    val expected = listOf("z", original, copy, "b", "a")
    repeat(4) { check(rank(tasks, recent) == expected) } // refreshing cannot increment frequency
    check(rank() == catalog)
    order.select("$copy/.Main")
    order.select("z/.Main")
    check(rank().take(2) == listOf("z", copy))
    order.select("$copy/.NewAlias")
    order.select("b/.Main")
    check(rank().take(3) == listOf(copy, "b", "z"))
    check(rank().filter { it == original || it == copy } == listOf(copy, original))
    repeat(24) { order.select("a/.Main") }
    check(rank() == catalog) // older choices have aged out
    check(stageStripAnchor(0f, catalog, expected) == 0f)
    check(stageStripAnchor(2.75f, catalog, expected) == 1.75f)
    check(stageStripAnchor(1.25f, catalog, catalog - "b") == 1.25f)
    println("PASS: stage search, recent and frequent apps, profile isolation, anchors, drag, fold and IME")
}
