package com.metrostart.launcher

import kotlin.math.abs
import kotlin.math.roundToInt

fun main() {
    // Active screens after left/right cutouts and docked system bars. A fold
    // can deliver a tiny transient display before the final density arrives.
    fun screen(w: Int, h: Int, d: Float, left: Int, top: Int): WindowSizing.Area {
        val inset = (6 * d).roundToInt()
        return WindowSizing.Area(left + inset, top + inset, w - inset * 2, h - inset * 2,
            d, WindowSizing.Screen(w, h))
    }
    val cover = screen(904, 2146, 2.75f, 0, 93)
    val wide = screen(2304, 1680, 2.625f, 76, 43)
    val areas = listOf(cover, wide, screen(1680, 2304, 2.625f, 0, 119),
        screen(1672, 1610, 2f, 4, 126), screen(2420, 970, 3.5f, 134, 0),
        screen(1080, 1036, 3f, 0, 99), screen(1830, 1840, 3.5f, 0, 59))
    val transient = WindowSizing.Area(0, 0, 1, 1, 3f)
    var count = 0
    for (origin in areas) {
        val initial = origin.initial()
        val smallest = origin.resize(initial, -9999, 0, origin.screen.aspect)
        val largest = origin.resize(initial, 9999, 0, origin.screen.aspect)
        for (source in listOf(initial, smallest, largest, origin.move(initial, 0, 9999))) {
            val window = WindowSizing.FloatingPlacement(origin, source)
            val icon = origin.thumbnail(source, origin.screen.aspect)
            val dock = WindowSizing.FloatingPlacement(origin, icon, minimized = true)
            for (next in areas) {
                repeat(3) {
                    for (target in listOf(transient, next.copy(density = origin.density), next, origin)) {
                        window.reflow(target)
                        dock.reflow(target)
                        for (frame in listOf(window.frame, dock.frame)) {
                            check(frame.x >= target.left && frame.x + frame.w <= target.left + target.width)
                            check(frame.y >= target.top && frame.y + frame.h <= target.top + target.height)
                            check(frame.w > 0 && frame.h > 0)
                        }
                        if (target == transient) continue
                        val ratio = target.screen.aspect
                        val w = window.frame.w - 2 * target.edge
                        val h = window.frame.h - target.edge - target.rail
                        check(abs(w - h * ratio) <= .501f * (1 + ratio))
                        val zoom = target.thumbnailScale(window.frame, dock.frame)
                        check(zoom > 0 && zoom < 1)
                        check(abs(w * zoom - (dock.frame.w - 2 * target.edge)) <= 2)
                        check(abs(h * zoom - (dock.frame.h - 2 * target.edge)) <= 2)
                        if (icon.x == origin.left) check(dock.frame.x == target.left)
                        else check(dock.frame.x + dock.frame.w == target.left + target.width)
                    }
                    check(window.frame == source && dock.frame == icon)
                    count++
                }
            }
        }
    }
    // Holding a portrait content height in dp across a quarter-turn would
    // clamp this app against both edges and lose the user's chosen position.
    val window = WindowSizing.FloatingPlacement(cover, cover.initial())
    window.reflow(wide)
    check(window.frame.w.toFloat() in wide.width * .66f..wide.width * .78f)
    check(window.frame.h.toFloat() in wide.height * .66f..wide.height * .78f)
    println("PASS: $count floating-window and dock round trips across folds, cutouts and density changes")
}
