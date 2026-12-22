package com.metrostart.launcher

/** Sliding box filter for opaque or premultiplied pixels. Transposing keeps reads contiguous. */
internal object FrostBlur {
    val radii = intArrayOf(1, 2, 3, 5, 9, 15)

    fun soften(pixels: IntArray, scratch: IntArray, w: Int, h: Int, radius: Int) {
        pass(pixels, scratch, w, h, radius)
        pass(scratch, pixels, h, w, radius)
    }

    private fun pass(src: IntArray, dst: IntArray, w: Int, h: Int, radius: Int) {
        val size = 2 * radius + 1
        for (y in 0 until h) {
            val base = y * w
            var alpha = radius
            var red = radius
            var green = radius
            var blue = radius
            for (x in -radius..radius) {
                val p = src[base + x.coerceIn(0,w - 1)]
                alpha += p ushr 24
                red += (p ushr 16) and 255
                green += (p ushr 8) and 255
                blue += p and 255
            }
            for (x in 0 until w) {
                dst[x*h + y] = ((alpha / size) shl 24) or ((red / size) shl 16) or ((green / size) shl 8) or (blue / size)
                val left = src[base + maxOf(0, x - radius)]
                val right = src[base + minOf(w - 1, x + radius + 1)]
                alpha += (right ushr 24) - (left ushr 24)
                red += ((right ushr 16) and 255) - ((left ushr 16) and 255)
                green += ((right ushr 8) and 255) - ((left ushr 8) and 255)
                blue += (right and 255) - (left and 255)
            }
        }
    }
}
