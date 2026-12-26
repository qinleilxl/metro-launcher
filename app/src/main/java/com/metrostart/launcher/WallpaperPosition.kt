package com.metrostart.launcher

/** Zoom relative to center-crop. Each offset is a fraction of that axis's overflow. */
internal data class WallpaperPosition(val zoom: Float = 1f, val x: Float = .5f, val y: Float = .5f) {
    private val boundedZoom get() = if (zoom.isFinite()) zoom.coerceIn(1f, 3f) else 1f
    private fun fraction(value: Float) = if (value.isFinite()) value.coerceIn(0f, 1f) else .5f

    private fun cover(iw: Int, ih: Int, w: Int, h: Int): Double {
        require(minOf(iw, ih, w, h) > 0)
        return maxOf(w.toDouble() / iw, h.toDouble() / ih)
    }

    fun frame(iw: Int, ih: Int, w: Int, h: Int): ImageFrame {
        val scale = cover(iw, ih, w, h) * boundedZoom
        val width = (iw * scale).toFloat()
        val height = (ih * scale).toFloat()
        return ImageFrame((w - width) * fraction(x), (h - height) * fraction(y), width, height)
    }

    /** Map the image point under the old finger centroid to the new centroid.
     * Apply the effective scale after clamping so pinching at a limit does not drift. */
    fun transform(iw: Int, ih: Int, w: Int, h: Int, fromX: Float, fromY: Float,
                  toX: Float, toY: Float, scale: Float): WallpaperPosition {
        val base = cover(iw, ih, w, h)
        val current = boundedZoom
        val next = if (scale.isFinite()) (current * scale).coerceIn(1f, 3f) else current
        val ratio = next.toDouble() / current
        fun axis(image: Int, screen: Int, offset: Float, from: Float, to: Float): Float {
            val size = image * base
            val overflow = size * next - screen
            if (overflow < .000001) return .5f
            val focus = (size * current - screen) * fraction(offset) + from
            return fraction(((focus * ratio - to) / overflow).toFloat())
        }
        return WallpaperPosition(next, axis(iw, w, x, fromX, toX), axis(ih, h, y, fromY, toY))
    }
}
