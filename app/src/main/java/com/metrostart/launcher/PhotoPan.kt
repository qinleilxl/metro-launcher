package com.metrostart.launcher

/** A cover crop expressed in tile units. The clock counts only visible time. */
internal class PhotoPan(
    val id: Int, imageW: Int, imageH: Int, val tileW: Int, val tileH: Int, val enabled: Boolean
) {
    val extraX: Float
    val extraY: Float
    val duration: Long
    private var elapsed = 0L
    private var last = -1L
    private var backwards = false
    val travels get() = enabled && maxOf(extraX * tileW, extraY * tileH) >= 1f

    init {
        val ratio = imageW.toDouble() * tileH / (imageH.toDouble() * tileW)
        extraX = (ratio - 1).coerceAtLeast(0.0).toFloat()
        extraY = (1 / ratio - 1).coerceAtLeast(0.0).toFloat()
        // About three seconds per extra viewport on very long shots.
        duration = if (travels) (2000L + (maxOf(extraX, extraY) * 3200).toLong())
            .coerceIn(12000L, 60000L) else 12000L
    }

    val finished get() = elapsed >= duration
    val nextFrameDelay: Long get() = when {
        !travels || elapsed >= duration - 1000L -> -1L
        elapsed < 1000L -> 1000L - elapsed
        else -> 22L
    }
    val position: Float get() {
        if (!travels) return .5f
        val t = ((elapsed - 1000L).toFloat() / (duration - 2000L)).coerceIn(0f, 1f)
        // Short acceleration ramps preserve a steady reading speed in the middle.
        val ramp = .14f
        val u = minOf(t, 1f - t)
        val d = (if (u < ramp) u * u / (2 * ramp) else u - ramp / 2) / (1 - ramp)
        return if ((t > .5f) xor backwards) 1f - d else d
    }

    fun sample(now: Long) {
        // The foreground pulse is once per second, even during the two holds.
        // A larger gap means the tile went off screen or the activity paused.
        if (last >= 0L && now - last in 0..1600L) elapsed = minOf(duration, elapsed + (now - last))
        last = now
    }

    fun pause() { last = -1L }

    fun reverse() {
        if (finished && travels) {
            backwards = !backwards
            elapsed = 0
        }
    }

    companion object {
        // Keep more of a panorama's short edge without exceeding the normal pixel budget.
        fun decodeLimit(w: Int, h: Int, base: Int): Int {
            if (minOf(w, h) <= 0) return base
            val aspect = maxOf(w, h).toDouble() / minOf(w, h)
            return (base * kotlin.math.sqrt(aspect)).toInt().coerceAtMost(4096)
        }
    }
}
