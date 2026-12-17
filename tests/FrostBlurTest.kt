package com.metrostart.launcher

fun main() {
    // Compare every pixel to a direct two-pass filter, including wallpapers narrower than the blur.
    fun average(row: List<Int>): Int {
        var value = -0x1000000
        for (shift in listOf(0, 8, 16)) {
            val sum = row.sumOf { (it ushr shift) and 255 }
            value = value or (((sum + row.size/2)/row.size) shl shift)
        }
        return value
    }
    for ((w, h) in listOf(1 to 1, 1 to 13, 7 to 3, 20 to 21)) {
        val pixels = IntArray(w*h) { -0x1000000 or (it * 4307881) }
        val work = IntArray(w*h)
        for (r in FrostBlur.radii) {
            val horizontal = IntArray(w*h) { i ->
                average((-r..r).map { dx -> pixels[(i/w)*w + (i%w + dx).coerceIn(0,w-1)] })
            }
            val expected = IntArray(w*h) { i ->
                average((-r..r).map { dy -> horizontal[(i/w + dy).coerceIn(0,h-1)*w + i%w] })
            }
            FrostBlur.soften(pixels, work, w, h, r)
            check(pixels.contentEquals(expected))
        }
    }
    println("People frost: all six blur levels, edge clamping and RGB channels passed")
}
