package com.metrostart.launcher

/** Pixels are unpremultiplied ARGB from a private, button-sized rendering. */
internal object ShortcutContrast {
    enum class Result { ORIGINAL, ADJUSTED, EMPTY }

    private fun luma(c: Int) =
        (54 * ((c ushr 16) and 255) + 183 * ((c ushr 8) and 255) + 19 * (c and 255)) ushr 8

    fun prepare(pixels: IntArray): Result {
        val peak = pixels.maxOfOrNull { it ushr 24 } ?: return Result.EMPTY
        if (peak < 12) return Result.EMPTY

        var weight = 0
        var visible = 0
        var light = 0
        var low = 255
        var high = 0
        for (c in pixels) {
            val alpha = c ushr 24
            if (alpha * 4 < peak) continue // Ignore faint shadows and edge noise.
            val r = (c ushr 16) and 255
            val g = (c ushr 8) and 255
            val b = c and 255
            val y = luma(c)
            weight += alpha
            // A saturated but nearly black (or nearly transparent) stroke
            // still disappears on black. Check its brightness after compositing.
            val peakChannel = maxOf(r, g, b)
            val vivid = peakChannel - minOf(r, g, b) > 28 && peakChannel * alpha >= 110 * 255
            if (vivid || y * alpha >= 90 * 255) visible += alpha
            low = minOf(low, y)
            high = maxOf(high, y)
            light += y * alpha
        }
        if (visible * 16 >= weight) return Result.ORIGINAL

        // A dark plate needs its internal detail. Tinting its alpha mask would
        // produce a solid white square or an adaptive icon's blank circle.
        val plate = weight > pixels.size * peak * .6f
        if (plate && high - low < 8) return Result.EMPTY
        val reverse = light * 2 > weight * (low + high)
        for (i in pixels.indices) {
            val c = pixels[i]
            val alpha = (c ushr 24) * 255 / peak
            if (alpha == 0) continue
            val value = if (plate) {
                val shade = ((luma(c) - low) * 255 / (high - low)).coerceIn(0, 255)
                if (reverse) 255 - shade else shade
            } else 255
            pixels[i] = (alpha shl 24) or (value * 0x010101)
        }
        return Result.ADJUSTED
    }
}
