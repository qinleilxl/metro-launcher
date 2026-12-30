package com.metrostart.launcher

import kotlin.math.abs

fun main() {
    for ((w, h) in listOf(120 to 70, 540 to 1120, 2020 to 1840, 2100 to 915)) {
        val area = WindowSizing.Area(46, 150, w, h, 2.5f)
        val width = w + 46 + 18
        val start = width / 2f
        val split = WindowHandleGesture(area, start, 500f, width)
        val close = WindowHandleGesture(area, start, 500f, width, close = true)
        check(split.left + split.size == width && close.left == 0 && close.size <= split.left)
        check(split.insetX == 46 && close.insetX == split.insetX)
        check(split.size == close.size && split.insetY == close.insetY)
        for (r in 0..split.size) {
            val center = WindowHandleGesture.glyphCenter(r.toFloat())
            check(abs(center - 4.0 * r / (3.0 * Math.PI)) < .001)
            val half = 13f * WindowHandleGesture.glyphScale(r.toFloat(), area.density * 1.08f)
            check(center >= half && kotlin.math.hypot(center + half, center + half) <= r)
        }
        for (zone in listOf(split, close)) {
            val other = if (zone.close) split else close
            check(zone.top == 0 && zone.insetY == area.top)
            fun x(fraction: Float) = if (zone.close) zone.size * fraction else width - zone.size * fraction
            val x = x(.5f)
            val y = zone.size * .5f
            check(!zone.drop(x, y))
            zone.drag(x, y)
            check(zone.armed && zone.drop(x, y))
            check(!zone.drop(x, -1f))
            // Outside the quarter circle even though still inside its bounding box.
            zone.drag(x(.74f), .74f * zone.size)
            check(!zone.armed && !zone.drop(x, y))
            // An already-held pointer can enter the status bar and release on the first pixel.
            val cornerX = if (zone.close) 0f else width - 1f
            zone.drag(cornerX, 0f)
            check(zone.drop(cornerX, 0f) && !other.contains(cornerX, 0f))
            check(!zone.drop(x(.9f), y))
            val parked = WindowHandleGesture(area, x, y, width, zone.close)
            parked.drag(x + 2, y)
            check(!parked.drop(x + 2, y))
            parked.drag(x, y + zone.size)
            parked.drag(x, y)
            check(parked.drop(x, y))
            // Same smooth, reversible response on either side, across densities and insets.
            val sweep = (0..320).map {
                zone.drag(x(.01f), it * zone.size / 100f)
                val radius = WindowHandleGesture.radius(zone.proximity)
                val glyph = WindowHandleGesture.glyph(zone.proximity)
                if (it == 85) check(abs(radius - .85f) < .01f)
                if (it < 84) check(glyph == 1f && zone.armed)
                if (it > 86) check(!zone.armed)
                radius to glyph
            }
            check(sweep.last() == .16f to 0f && sweep.first().first > .99f)
            check(sweep.zipWithNext().all { (a, b) ->
                a.first - b.first in 0f..0.005f && a.second - b.second in 0f..0.017f
            })
            for (i in sweep.indices.reversed()) {
                zone.drag(x(.01f), i * zone.size / 100f)
                check(WindowHandleGesture.radius(zone.proximity) == sweep[i].first)
            }
        }
    }
    // At the radius in the 1080px phone preview, both axes should be ~105px from the corner.
    check(abs(WindowHandleGesture.glyphCenter(247.5f) - 105.04f) < .1f)
    check(WindowHandleGesture.glyphScale(247.5f, 2.97f) == 2.97f)
    println("PASS: full-sector centering, curved drop bounds, reciprocal drag, cancellation and parked windows")
}
