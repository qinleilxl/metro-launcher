package com.metrostart.launcher

/** The position is a fraction of the overflow, so resizing never exposes an edge. */
internal data class ImageCrop(
    val zoom: Int = 100, val x: Int = 50, val y: Int = 50, val shade: Int = 25,
    val transparency: Int = 0, val saturation: Int = 100, val blur: Int = 0, val mirror: Boolean = false
) {
    fun frame(iw: Int, ih: Int, w: Int, h: Int, fit: Boolean = false): ImageFrame {
        require(minOf(iw, ih, w, h) > 0)
        val sx = w.toFloat() / iw
        val sy = h.toFloat() / ih
        val scale = (if (fit) minOf(sx, sy) else maxOf(sx, sy)) * (zoom.coerceIn(100, 300) / 100f)
        val width = iw * scale
        val height = ih * scale
        return ImageFrame((w - width) * x.coerceIn(0, 100) / 100f,
            (h - height) * y.coerceIn(0, 100) / 100f, width, height)
    }

    val alpha get() = (100 - transparency.coerceIn(0, 100)) * 255 / 100
    val light get() = (100 - shade.coerceIn(0, 85)) / 100f
    val chroma get() = saturation.coerceIn(0, 200) / 100f
}

internal data class ImageFrame(val left: Float, val top: Float, val width: Float, val height: Float)
internal data class TilePicture(val file: String, val crop: ImageCrop)

internal object ArtworkKey {
    private val pattern = Regex("(icon|tile)-[0-9a-f]{32}")
    fun icon(key: String?) = key != null && key.startsWith("icon-") && pattern.matches(key)
    fun tile(key: String?) = key != null && key.startsWith("tile-") && pattern.matches(key)
}

internal data class IconBounds(val left: Int, val top: Int, val side: Int)

/** Each adaptive layer uses a square viewport, including on wide or tall tiles. */
internal fun backgroundBounds(width: Int, height: Int): IconBounds {
    val side = maxOf(width, height)
    return IconBounds((width - side) / 2, (height - side) / 2, side)
}

internal fun foregroundBounds(pixels: IntArray, size: Int): IconBounds? {
    var left = size
    var top = size
    var right = -1
    var bottom = -1
    for (i in pixels.indices) {
        if ((pixels[i] ushr 24) < 8) continue
        left = minOf(left, i % size)
        right = maxOf(right, i % size)
        top = minOf(top, i / size)
        bottom = maxOf(bottom, i / size)
    }
    if (right < left) return null
    val side = (maxOf(right - left, bottom - top) + 1 + size / 16).coerceAtMost(size)
    return IconBounds(((left + right + 1 - side) / 2).coerceIn(0, size - side),
        ((top + bottom + 1 - side) / 2).coerceIn(0, size - side), side)
}
