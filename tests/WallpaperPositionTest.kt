package com.metrostart.launcher

import kotlin.math.abs

fun main() {
    val center = WallpaperPosition()
    check(center.frame(400, 200, 100, 100) == ImageFrame(-50f, 0f, 200f, 100f))
    val pan = center.transform(400, 200, 100, 100, 10f, 10f, 35f, 50f, 1f)
    check(pan == WallpaperPosition(1f, .25f, .5f))
    check(pan.transform(400, 200, 100, 100, 10f, 10f, 200f, 0f, 1f).x == 0f)
    check(pan.transform(400, 200, 100, 100, 10f, 10f, -200f, 0f, 1f).x == 1f)

    // A simultaneous pinch and drag moves (40, 65) to (50, 55) in the square viewport.
    val pinch = center.transform(100, 100, 100, 100, 40f, 65f, 50f, 55f, 2f)
    val frame = pinch.frame(100, 100, 100, 100)
    check(abs(frame.left + 30f) < .0001f && frame.top == -75f && frame.width == 200f && frame.height == 200f)
    check(pinch.transform(100, 100, 100, 100, 50f, 55f, 40f, 65f, .5f) == center)
    val limit = center.transform(100, 100, 100, 100, 25f, 75f, 25f, 75f, 7f)
    check(limit == WallpaperPosition(3f, .25f, .75f))
    check(limit.transform(100, 100, 100, 100, 70f, 10f, 70f, 10f, 1.1f) == limit)
    check(limit.transform(100, 100, 100, 100, 70f, 10f, 70f, 10f, .01f) == center)

    for ((iw, ih) in listOf(1920 to 1080, 1080 to 1920, 315 to 315, 77 to 1729)) {
        for ((w, h) in listOf(1080 to 2220, 2220 to 1080, 768 to 768, 1373 to 1001)) {
            for (zoom in listOf(.5f, 1f, 1.001f, 1.8f, 3f, 6f)) {
                for (x in listOf(-.3f, .3f, 1f)) for (y in listOf(0f, .7f, 1.4f)) {
                    val r = WallpaperPosition(zoom, x, y).frame(iw, ih, w, h)
                    check(r.left <= 0f && r.top <= 0f && r.left + r.width >= w && r.top + r.height >= h)
                    check(abs(r.width / r.height - iw.toFloat() / ih) < .00001f)
                }
            }
        }
    }

    // Fractional movements should accumulate even on a very wide crop.
    var moving = WallpaperPosition(2f)
    val before = moving.frame(1800, 900, 1080, 2160)
    repeat(200) {
        moving = moving.transform(1800, 900, 1080, 2160, 100f, 100f, 100.25f, 99.5f, 1f)
    }
    val after = moving.frame(1800, 900, 1080, 2160)
    check(abs(after.left - before.left - 50f) < .05f)
    check(abs(after.top - before.top + 100f) < .05f)
    println("PASS: wallpaper centering, pan, focal zoom, limits, rotation and subpixel drags.")
}
