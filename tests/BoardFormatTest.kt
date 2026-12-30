package com.metrostart.launcher

import kotlin.math.roundToInt

private fun foldPortrait() {
    val phone = BoardFormat(393, 393, 751, false)
    // 966 x 1280 at 220 dpi. The inner screen has ten columns, but a saved
    // phone layout used to occupy only the first 549 px of the 922 px grid.
    val opened = BoardFormat(393, 703, 847, false)
    val metrics = opened.metrics(966, 1280, 1.375f)
    check(phone.layout == BoardLayout.PHONE && phone.layout.key == "layout" && phone.layout.offsetKey == "boardOffset")
    check(opened.layout == BoardLayout.WIDE && opened.lanes == 10)
    check(BoardLayout.entries.map { it.key }.distinct().size == 3)
    check(BoardLayout.entries.map { it.offsetKey }.distinct().size == 3)
    val grid = BoardGrid(opened.lanes)
    val cover = TileGrid.normalize(List(15) { Tile("app$it") } + Tile("widget:7", "4x3", 2, 12))
    check(!cover.usesWideColumns() && !listOf(Tile("unplaced", "6x2")).usesWideColumns())
    check(listOf(Tile("span", "m", 5, 0)).usesWideColumns())
    fun rightEdge(tiles: List<Tile>) = metrics.margin + metrics.extent(0, tiles.maxOf { it.x + it.cols })
    check(rightEdge(grid.normalize(cover)) == 571)

    val saved = mutableMapOf(phone.layout to cover)
    val wide = grid.normalize(opened.layout.initial(saved)!!)
    check(rightEdge(wide) == 966 - metrics.margin)
    check(wide.associate { it.id to it.size } == cover.associate { it.id to it.size })
    check(wide.usesWideColumns())
    check(phone.layout.initial(saved) == cover)

    // Move every pin back to the left by hand on the wide grid. Once saved,
    // even such an arrangement must survive folding, rotation and reopening.
    val custom = cover.map { if (it.id == "widget:7") it.copy(x = 0, y = 15, size = "6x3") else it }
    saved[opened.layout] = custom
    saved[BoardLayout.LANDSCAPE] = BoardGrid(9, true).normalize(BoardLayout.LANDSCAPE.initial(saved)!!)
    check(opened.layout.initial(saved) == custom && phone.layout.initial(saved) == cover)
    val changed = custom.drop(1) + Tile("new", "s", 8, 0)
    val synced = changed.withPlacements(cover)
    check(synced == cover.drop(1) + Tile("new", "s"))
    check(TileGrid.normalize(synced).single { it.id == "new" }.x < TileGrid.COLUMNS)
    check(BoardLayout.WIDE.initial(emptyMap()) == null)
    check(BoardLayout.WIDE.initial(mapOf(BoardLayout.PHONE to emptyList())) == emptyList<Tile>())
}

private fun foldWindowMetrics() {
    // A 600dp inner screen with a taskbar. The 516dp app height alone would
    // select a phone and leave both the horizontal swipe and footer unavailable.
    val land = checkNotNull(BoardFormat.window(1800, 1200, 2f, 0, 168))
    check(land.tablet && land.horizontal && land.footerDp == 60)
    check(land.layout == BoardLayout.LANDSCAPE && land.lanes == BoardFormat(600, 900, 516, true).lanes)
    val nearSquare = checkNotNull(BoardFormat.window(1200, 1260, 2f, 0, 168))
    check(nearSquare.layout == BoardLayout.WIDE && !nearSquare.horizontal)
    check(BoardFormat.window(1200, 1200, 2f, 0, 0)?.layout == BoardLayout.WIDE)
    check(BoardFormat.window(0, 1800, 2f, 0, 0) == null)
    check(BoardFormat.window(1200, 0, 2f, 0, 0) == null)
    check(BoardFormat.window(1200, 1200, 0f, 0, 0) == null)
    // A boxed window on the inside may release the phone's portrait lock,
    // but must never write its provisional placement to the inner screen.
    val boxed = checkNotNull(BoardFormat.window(962, 1226, 2f, 0, 0))
    check(boxed.allowRotation(701, false) && boxed.layout == BoardLayout.PHONE)
    for (density in listOf(1f, 1.375f, 2f, 2.625f, 3f, 3.5f)) {
        val min = (600 * density).roundToInt()
        val broad = (840 * density).roundToInt()
        val inset = (74 * density).roundToInt()
        for (short in listOf(min - 1, min, min + 1, min - 1)) {
            val format = checkNotNull(BoardFormat.window(broad, short, density, 0, inset))
            check(format.horizontal == (short >= min))
            if (short < min) check(format.layout == BoardLayout.PHONE && format.lanes == 6)
            else for (pinned in listOf(false, true)) {
                val grid = format.metrics(broad, short - inset, density, pinned)
                val footer = if (pinned) (60 * density).roundToInt() else 0
                check(2 * grid.margin + grid.extent(0, format.lanes) + footer == short - inset)
                check(grid.extent(0, 1) >= 48 * density)
            }
        }
    }
}

fun main() {
    // The settings column follows the usable width, independently of tile lanes.
    check(BoardFormat(411, 915, 411, true).settingsMenuDp(915) == 0)
    check(BoardFormat(500, 800, 500, true, compactWide = true).settingsMenuDp(800) == 0)
    check(BoardFormat(711, 711, 1138, false).settingsMenuDp(711) == 0)
    check(BoardFormat(711, 1138, 666, true).settingsMenuDp(1138) == 341)
    check(BoardFormat(600, 602, 589, true).settingsMenuDp(602) == 236)
    check(BoardFormat(1024, 1600, 952, true).settingsMenuDp(1600) == 344)
    for (tiles in listOf(true, false)) {
        val threshold = SettingsColumns.GAP_DP + 2 * if (tiles) 264 else 320
        check(!SettingsColumns.fits(threshold - 1, 1f, tiles))
        check(SettingsColumns.fits(threshold, 1f, tiles))
        check(!SettingsColumns.fits(threshold, 1.3f, tiles))
        check(SettingsColumns.fits(790, 1f, tiles))
        check(!SettingsColumns.fits(306, .85f, tiles))
    }
    foldPortrait()
    foldWindowMetrics()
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
        check(portrait.layout == BoardLayout.WIDE && landscape.layout == BoardLayout.LANDSCAPE)
        check(landscape.layout.key == "layoutLandscape" && landscape.layout.offsetKey == "boardOffsetLandscape")
        for (format in listOf(portrait, landscape)) {
            for (density in listOf(1f, 1.5f, 2.625f, 3f)) {
                val w = ((if (format.horizontal) short * 2 else short) * density).roundToInt()
                val h = ((if (format.horizontal) short - 84 else short * 2 - 84) * density).roundToInt()
                val metrics = format.metrics(w, h, density)
                val span = metrics.extent(0, format.lanes) + 2 * metrics.margin
                check(span == if (format.horizontal) h - (format.footerDp * density).roundToInt() else w)
                val overlay = format.metrics(w, h, density, reserveFooter = false)
                check(overlay.extent(0, format.lanes) + 2 * overlay.margin == if (format.horizontal) h else w)
                if (format.horizontal) check(overlay.step > metrics.step) else check(overlay.step == metrics.step)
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
    println("PASS: phone, wide portrait and landscape sizing, shared pins and independent placements.")
}
