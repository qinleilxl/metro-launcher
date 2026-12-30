package com.metrostart.launcher

import kotlin.math.abs

fun main() {
    for ((width, height) in listOf(240 to 1100, 540 to 1640, 931 to 2366, 1756 to 2100, 2200 to 640)) {
        val w = width.toFloat()
        val h = height.toFloat()
        val old = FloatArray(9)
        val next = FloatArray(9)
        val reverse = FloatArray(9)
        val mirrored = FloatArray(9)
        fun FloatArray.x(u: Float) = (this[0] * u + this[2]) / (1f + u * this[6])
        fun FloatArray.y(u: Float, v: Float) = (this[3] * u + this[4] * v + this[5]) / (1f + u * this[6])
        fun FloatArray.identity() = indices.all { this[it] == if (it % 4 == 0) 1f else 0f }
        var lastRight = w
        var lastLeft = Float.MAX_VALUE
        var lastScale = 1f
        var lastExitTop = 0f
        var lastEntryTop = h * .5f
        var lastWidth = 0f
        var lastInset = Float.MAX_VALUE
        for (frame in 0..240) {
            val t = frame / 240f
            StageTurn.project(width, height, t, true, old)
            StageTurn.project(width, height, t, false, next)
            StageTurn.project(width, height, 1f - t, false, reverse)
            for (outgoing in listOf(true, false)) {
                StageTurn.project(width, height, t, outgoing, mirrored, railOnRight = true)
                val normal = if (outgoing) old else next
                for (x in listOf(0f, w * .5f, w)) {
                    check(abs(normal.x(x) + mirrored.x(w - x) - w) < .002f)
                    check(abs(normal.y(x, 0f) - mirrored.y(w - x, 0f)) < .002f)
                }
            }
            check(old.x(w) <= lastRight + .001f && next.x(0f) <= lastLeft + .001f)
            check(old[4] <= lastScale && old[4] >= .199f)
            // The free edges should shrink or grow without a vertical reversal.
            check(old.y(w, 0f) >= lastExitTop - .001f)
            check(next.y(0f, 0f) <= lastEntryTop + .001f)
            lastExitTop = old.y(w, 0f)
            lastEntryTop = next.y(0f, 0f)
            lastRight = old.x(w)
            lastLeft = next.x(0f)
            lastScale = old[4]
            // The pages no longer share a seam. Keep enough of a page on
            // screen at all times, including on narrow cover displays.
            check(next.x(0f) - old.x(w) > .04f * w)
            check(old.x(w).coerceAtLeast(0f) + (w - next.x(0f)).coerceAtLeast(0f) > .75f * w)
            check(old.y(w, 0f) >= old.y(0f, 0f) && next.y(0f, 0f) >= next.y(w, 0f))
            // The distant arc stays mirrored. Only the incoming page lets go of its hinge.
            if (t >= .46f) for (x in listOf(0f, w * .5f, w)) {
                check(abs(old.x(x) + reverse.x(w - x) - w) < .002f)
                check(abs(old.y(x, 0f) - reverse.y(w - x, 0f)) < .002f)
            }
            val visibleWidth = (minOf(w, next.x(w)) - next.x(0f)).coerceAtLeast(0f)
            check(visibleWidth >= lastWidth - .001f)
            lastWidth = visibleWidth
            if (t >= .7f && t < 1f) check(next.x(0f) > 0f && next.x(w) < w)
            if (t >= .84f) {
                val inset = next.x(0f)
                check(inset < lastInset && next[6] == 0f)
                check(abs(inset - (w - next.x(w))) < .001f)
                check(abs(inset / w - next.y(0f, 0f) / h) < .00001f)
                check(abs(next.y(w, 0f) - next.y(0f, 0f)) < .001f)
                check(abs(next.y(w, h) - next.y(0f, h)) < .001f)
                lastInset = inset
            }
            for (matrix in listOf(old, next)) {
                check(matrix.x(0f) < matrix.x(w) && matrix.all { it.isFinite() })
                for (x in listOf(0f, w * .5f, w)) {
                    check(abs(matrix.y(x, h * .5f) - h * .5f) < .001f)
                    check(abs(matrix.y(x, 0f) + matrix.y(x, h) - h) < .001f)
                    check(matrix.y(x, 0f) >= -.001f && matrix.y(x, h) <= h + .001f)
                }
            }
            if (frame == 0) check(old.identity() && next.x(0f) >= w)
            if (frame == 24) {
                check(abs(old.x(0f)) < .01f * w && old.x(w) < .97f * w)
                check(old.y(w, 0f) > 2f * old.y(0f, 0f))
            }
            if (frame == 120) {
                check(old[6] > 0f && next[6] < 0f)
                check(old.x(0f) in -.14f * w..-.13f * w && next.x(w) in 1.13f * w..1.14f * w)
                check(old[4] in .71f.. .72f)
            }
            if (frame == 144) {
                // Verify actual on-screen height before clipping, in both directions.
                check(old.x(w) in .14f * w.. .17f * w && old.x(0f) < -.21f * w)
                check(reverse.x(0f) > .83f * w && reverse.x(w) > 1.21f * w)
                check((old.y(w, h) - old.y(w, 0f)) / h in .45f.. .48f)
                check((reverse.y(0f, h) - reverse.y(0f, 0f)) / h in .45f.. .48f)
            }
            if (frame == 240) {
                check(next.identity() && old.x(w) <= 0f)
                check(abs(old.x(0f) + .80f * w) < .001f && abs(old[4] - .20f) < .0001f)
            }
        }
    }
    println("PASS: stage turns keep a fixed midline, preserve the depth arc and land both edges together")
}
