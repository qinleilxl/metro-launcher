package com.metrostart.launcher

fun main() {
    val phone = GridMetrics(1260)
    // A compact, non-resizable device panel in a six-column grid at 560 dpi.
    val size = phone.widgetSize(455, 420, 84, 84, 2, 2)
    check(size == "3x3")
    check(phone.extent(0,2) - 84 < 455)
    check(phone.extent(0,3) - 84 >= 455)
    val emulator = GridMetrics(1080)
    check(emulator.widgetSize(735, 341, 42, 42, 4, 2) == "5x3")
    check(emulator.widgetSize(0, 0, 42, 42, 0, 0) == "w")
    check(emulator.widgetSize(1, 1, 42, 42, 4, 3) == "4x3")
    check(emulator.widgetSize(5000, 5000, 42, 42, 0, 0) == "6x6")
    val old = Tile("widget:1", "m", 4, 1)
    val adjacent = Tile("widget:2", "m", 0, 1)
    val fitted = TileGrid.place(listOf(old,adjacent), old.copy(size=size))
    check(fitted.contains(adjacent))
    check(fitted.single { it.id == old.id } == old.copy(x=3, size=size))
    for (width in listOf(720, 1080, 1176, 1260, 1440, 2048)) {
        val metrics = GridMetrics(width)
        for (needed in 40..width step 11) {
            val t = Tile("widget:3",metrics.widgetSize(needed, needed, 40, 40, 0, 0))
            check(t.cols == t.rows)
            if (t.cols < TileGrid.COLUMNS) for (offset in 0..30) {
                check(metrics.extent(offset, t.cols) >= needed + 40)
            }
        }
    }
    println("PASS: widget defaults, minimum usable pixels, grid rounding and non-destructive resizing.")
}
