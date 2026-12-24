package com.metrostart.launcher

import kotlin.math.roundToInt

fun main() {
    val phone = BoardFormat(393, 393, 751, false)
    check(!phone.tablet && !phone.horizontal && phone.lanes == 6)
    check(phone.metrics(1080, 2088, 2.75f).step == GridMetrics(1080).step)
    check(!BoardFormat(599, 920, 555, true).horizontal)
    check(!phone.allowRotation(0, false) && !phone.allowRotation(599, false))
    check(phone.allowRotation(411, true) && phone.lanes == 6)

    // Pixel Fold, Android 14. An inherited portrait lock constrains the opened
    // activity to 481dp even though the inner display's short side is 701dp.
    val cover = BoardFormat(411, 411, 731, false)
    val boxed = BoardFormat(481, 481, 613, false)
    val opened = BoardFormat(701, 841, 613, true)
    val stale = BoardFormat(411, 841, 613, true)
    check(!cover.allowRotation(411, false))
    check(boxed.allowRotation(701, false) && !boxed.tablet && boxed.lanes == 6)
    check(opened.allowRotation(701, false) && opened.horizontal && opened.lanes == 8)
    check(stale.horizontal && stale.lanes == opened.lanes)
    check(BoardFormat(411, 700, 820, false).lanes == BoardFormat(700, 700, 820, false).lanes)
    check(opened.metrics(2208, 1608, 2.625f).extent(0, 2) == 326)
    check(!cover.allowRotation(411, false) && cover.metrics(1080, 1919, 2.625f).extent(0, 2) == 329)

    for (short in listOf(600, 720, 800, 960, 1024, 1280, 1600)) {
        val portrait = BoardFormat(short, short, short * 2 - 84, false)
        val landscape = BoardFormat(short, short * 2, short - 84, true)
        check(portrait.lanes > 6 && !portrait.horizontal && landscape.horizontal)
        check(portrait.layoutKey == "layout" && portrait.offsetKey == "boardOffset")
        check(landscape.otherKey == portrait.layoutKey && portrait.otherKey == landscape.layoutKey)
        check(landscape.layoutKey != portrait.layoutKey && landscape.offsetKey != portrait.offsetKey)
        for (format in listOf(portrait, landscape)) {
            for (density in listOf(1f, 1.5f, 2.625f, 3f)) {
                val w = ((if (format.horizontal) short * 2 else short) * density).roundToInt()
                val h = ((if (format.horizontal) short - 84 else short * 2 - 84) * density).roundToInt()
                val metrics = format.metrics(w, h, density)
                val span = metrics.extent(0, format.lanes) + 2 * metrics.margin
                check(span == if (format.horizontal) h - (format.footerDp * density).roundToInt() else w)
                for (i in 0 until format.lanes) check(metrics.extent(i, 1) / density in 51f..65f)
                val widget = metrics.widgetSize((155 * density).roundToInt(), (90 * density).roundToInt(), 0, 0, 0, 0)
                check(widget == "3x2")
            }
        }
    }

    val folder = Tile("folder:1", "w", 1, 7, listOf("one","two"), "出行")
    val widget = Tile("widget:7", "4x3", 0, 14)
    val vertical = listOf(Tile("clock", "s", 5, 0), folder, widget)
    val horizontal = BoardGrid(9, true).normalize(vertical.withPlacements(emptyList()))
    val edited = horizontal.map {
        when (it.id) {
            "clock" -> it.copy(x = 28, y = 3, size = "m")
            folder.id -> it.copy(title = "通勤", members = it.members + "three")
            else -> it
        }
    }
    val restored = edited.withPlacements(vertical)
    check(restored == listOf(vertical[0], folder.copy(title = "通勤", members = folder.members + "three"), widget))
    check(restored.withPlacements(edited) == edited)
    val pinned = (restored.drop(1) + Tile("new", "s", 9, 1)).withPlacements(edited)
    check(pinned.none { it.id == "clock" } && pinned.last() == Tile("new", "s"))
    check(pinned.single { it.id == widget.id } == edited.single { it.id == widget.id })
    println("PASS: phone compatibility, tablet sizing, shared pins, independent positions and sizes.")
}
