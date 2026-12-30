package com.metrostart.launcher

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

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

internal data class IconInk(val left: Int, val top: Int, val width: Int, val height: Int)

private fun iconInk(pixels: IntArray, size: Int, minAlpha: Int): IconInk? {
    var left = size
    var top = size
    var right = -1
    var bottom = -1
    for (i in pixels.indices) {
        if ((pixels[i] ushr 24) < minAlpha) continue
        left = minOf(left, i % size)
        right = maxOf(right, i % size)
        top = minOf(top, i / size)
        bottom = maxOf(bottom, i / size)
    }
    if (right < left) return null
    return IconInk(left, top, right - left + 1, bottom - top + 1)
}

// Ignore soft system shadows when sizing whole icons. Translucent artwork
// without an opaque centre still gets its own visible bounds.
internal fun splitIconInk(pixels: IntArray, size: Int) =
    iconInk(pixels, size, 128) ?: iconInk(pixels, size, 8)

/** Source placement in a unit square. A rim extends existing background
 * colors into the corners that are already transparent in a legacy bitmap. */
internal data class IconLayout(
    val frame: ImageFrame = ImageFrame(0f, 0f, 1f, 1f),
    val rim: List<Int> = emptyList()
)

private fun IconInk.rimColors(pixels: IntArray, size: Int): List<Int>? {
    val side = maxOf(width, height)
    if (side < size / 4 || abs(width - height) > maxOf(1, side / 20)) return null
    val cx = left + (width - 1) / 2f
    val cy = top + (height - 1) / 2f
    val radius = side * .42f
    // A cutout logo, ring or outline must not be painted solid.
    for (y in top until top + height) for (x in left until left + width) {
        if ((x-cx)*(x-cx) + (y-cy)*(y-cy) < radius*radius && pixels[y*size+x] ushr 24 < 190)
            return null
    }
    // Read just inside each edge, avoiding anti-aliasing and soft shadows.
    // The first color repeats at the end to close the sweep seamlessly.
    val colors = ArrayList<Int>(33)
    for (i in 0 until 32) {
        val angle = Math.PI * i / 16
        val dx = cos(angle).toFloat()
        val dy = sin(angle).toFloat()
        var distance = minOf((width - 1) / (2 * abs(dx)), (height - 1) / (2 * abs(dy)))
        fun sample(d: Float) = pixels[(cy + d * dy).roundToInt() * size + (cx + d * dx).roundToInt()]
        while (distance > radius && sample(distance) ushr 24 < 240) distance--
        colors.add(sample((distance - 1f).coerceAtLeast(0f)) or 0xff000000.toInt())
    }
    if (colors.all { it == colors[0] }) return listOf(colors[0])
    colors.add(colors[0])
    return colors
}

internal fun legacyIconLayout(pixels: IntArray, size: Int, source: ImageFrame): IconLayout? {
    val ink = splitIconInk(pixels, size) ?: return null
    // Bound the magnification if the sample only contains a few stray pixels.
    val side = maxOf(ink.width, ink.height, size / 4).toFloat()
    val frame = ImageFrame(
        (source.left - ink.left + (side - ink.width) / 2) / side,
        (source.top - ink.top + (side - ink.height) / 2) / side,
        source.width / side, source.height / side
    )
    ink.rimColors(pixels, size)?.let { return IconLayout(frame, it) }

    // Protect freestanding artwork with padding on a contrasting backplate.
    var light = 0L
    var weight = 0L
    for (color in pixels) {
        val alpha = color ushr 24
        if (alpha < 8) continue
        val luma = (54 * (color ushr 16 and 255) + 183 * (color ushr 8 and 255) + 19 * (color and 255)) ushr 8
        light += luma * alpha
        weight += alpha
    }
    val base = if (light > weight * 145) 0xff252932.toInt() else 0xffffffff.toInt()
    val scale = .8f
    val inset = (1 - scale) / 2
    return IconLayout(ImageFrame(inset + frame.left * scale, inset + frame.top * scale,
        frame.width * scale, frame.height * scale), listOf(base))
}

internal fun foregroundBounds(pixels: IntArray, size: Int): IconBounds? {
    val ink = iconInk(pixels, size, 8) ?: return null
    val side = (maxOf(ink.width, ink.height) + size / 16).coerceAtMost(size)
    return IconBounds(((2 * ink.left + ink.width - side) / 2).coerceIn(0, size - side),
        ((2 * ink.top + ink.height - side) / 2).coerceIn(0, size - side), side)
}
