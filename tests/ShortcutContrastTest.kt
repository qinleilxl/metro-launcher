package com.metrostart.launcher

fun main() {
    val black = 0xff000000.toInt()
    val dim = 0xff171717.toInt()
    val white = -1

    // Black and near-black strokes with antialiased edges on a transparent canvas.
    val lens = intArrayOf(0, black, 0x80000000.toInt(), 0, dim, 0, 0, 0, 0)
    check(ShortcutContrast.prepare(lens) == ShortcutContrast.Result.ADJUSTED)
    check(lens.contentEquals(intArrayOf(0, white, 0x80ffffff.toInt(), 0, white, 0, 0, 0, 0)))
    val faint = intArrayOf(0, 0x40090909, 0x20090909, 0)
    check(ShortcutContrast.prepare(faint) == ShortcutContrast.Result.ADJUSTED)
    check(faint[1] == white && faint[2] ushr 24 in 127..128)
    val midnight = intArrayOf(0, 0xff030128.toInt(), 0x33002bff, 0)
    check(ShortcutContrast.prepare(midnight) == ShortcutContrast.Result.ADJUSTED)
    check(midnight[1] == white && midnight[2] == 0x33ffffff)

    for (art in listOf(
        intArrayOf(0, 0xfffd5105.toInt(), black, 0),
        intArrayOf(0, 0xff0040ff.toInt(), 0, 0),
        intArrayOf(0, white, 0x80808080.toInt(), 0),
        intArrayOf(black, black, white, black)
    )) {
        val original = art.clone()
        check(ShortcutContrast.prepare(art) == ShortcutContrast.Result.ORIGINAL)
        check(art.contentEquals(original))
    }

    // Opaque backgrounds must retain the internal design in both polarities.
    for ((bg, fg) in listOf(black to dim, dim to black)) {
        val plate = IntArray(25) { if (it == 12) fg else bg }
        check(ShortcutContrast.prepare(plate) == ShortcutContrast.Result.ADJUSTED)
        check(plate[12] == white && plate[0] == black)
    }
    check(ShortcutContrast.prepare(IntArray(25)) == ShortcutContrast.Result.EMPTY)
    check(ShortcutContrast.prepare(IntArray(25) { black }) == ShortcutContrast.Result.EMPTY)
    println("PASS: shortcut contrast, transparent strokes, color, dark backgrounds and empty icons")
}
