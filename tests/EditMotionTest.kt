package com.metrostart.launcher

import kotlin.math.abs

fun main() {
    val browsing = TilePress.begin(editing = false, selected = false)
    val neighbour = TilePress.begin(editing = true, selected = false)
    val chosen = TilePress.begin(editing = true, selected = true)
    check(!neighbour.capturesDown && neighbour.canTap(false) && !neighbour.canDrag(false))
    check(!neighbour.canTap(false, exitOnNeighbour = false))
    check(TilePress.firstDelay(250) == 350L && TilePress.firstDelay(800) == 500L)
    check(TilePress.firstDelay(400) + TilePress.CONTINUE_TO_EDIT_MS == 800L)
    check(neighbour.delay(450) == 220L && !neighbour.canTap(true) && neighbour.canDrag(true))
    check(chosen.capturesDown && chosen.canDrag(false) && chosen.canTap(false))
    check(!browsing.capturesDown && browsing.canTap(false) && !browsing.canDrag(false))
    check(browsing.delay(480) == 480L && browsing.canDrag(true) && !browsing.canTap(true))
    for (initial in listOf(.32f, 1f)) {
        val exit = EditExit(initial, 8f, 148f, 525, 192)
        check(exit.progress == initial && exit.barAlpha == initial)
        check(exit.barPosition == 8f && exit.scroll == 525)
        val neighbour = TileDrift("sms")
        val frozen = neighbour.y(2.5)
        for (frame in 1..30) {
            val lastOffset = frozen * exit.progress
            val lastPosition = exit.barPosition
            val lastScroll = exit.scroll
            exit.fraction = frame / 30f
            check(abs(frozen * exit.progress) <= abs(lastOffset))
            check(exit.barPosition > lastPosition && exit.scroll in 192..lastScroll)
            check(exit.barAlpha >= exit.progress && exit.barAlpha <= initial)
        }
        check(exit.progress == 0f && exit.barAlpha == 0f && exit.barPosition == 148f && exit.scroll == 192)
    }
    val above = EditExit(1f, -1800f, -2100f, 43, 100)
    above.fraction = .5f
    check(above.scroll == 43 && above.barPosition == -1950f && above.progress == .5f)
    for (timeout in listOf(350L, 400L, 500L)) {
        val sink = EditPress()
        sink.begin(1000L, timeout)
        check(sink.depth(1080L) == 0f)
        val path = (0L..timeout).map { sink.depth(1000L + it) }
        check(path.first() == 0f && path.last() == 1f)
        check(path.zipWithNext().all { (a, b) -> b >= a && b - a < .006f })
        check(!sink.changing(1000L + timeout) && sink.depth(2000L) == 1f)
        sink.release(2000L, 185L)
        check(sink.depth(2000L) == 1f && sink.depth(2092L) in 0.24f..0.27f)
        check(sink.depth(2185L) == 0f && !sink.active)
        sink.begin(3000L, timeout)
        val partial = sink.depth(3190L)
        sink.release(3190L, 185L)
        check(partial in 0.01f..0.99f && sink.depth(3190L) == partial)
        sink.cancel()
        check(!sink.active && sink.depth(3200L) == 0f)
    }
    val ids = listOf("phone", "sms", "mail", "calendar", "photo", "widget:21", "widget:22", "group:5")
    val tracks = ids.map { id ->
        val a = TileDrift(id)
        val b = TileDrift(id)
        val samples = (0..900).map { tick ->
            val t = tick / 60.0
            val x = a.x(t)
            val y = a.y(t)
            check(abs(x) <= 1.8f && abs(y) <= 2.4f)
            check(x == b.x(t) && y == b.y(t))
            x to y
        }
        check(samples.zipWithNext().all { (p, q) -> abs(q.first - p.first) < .05f && abs(q.second - p.second) < .075f })
        check(samples.maxOf { it.second } - samples.minOf { it.second } > 1.5f)
        samples
    }
    check(tracks.distinct().size == ids.size)
    println("PASS: press timing, floating paths, partial exits, toolbar slide and scroll bounds.")
}
