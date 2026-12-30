package com.metrostart.launcher

fun main() {
    // Native gesture indicator, hidden indicator, three buttons, and
    // landscape side buttons. Only an active replacement uses offset zero.
    check(edgeBottomOffset(false, true, 60, false, 84, 144) == 84)
    check(edgeBottomOffset(false, true, 0, false, 64, 144) == 64)
    check(edgeBottomOffset(false, true, 96, false, 72, 144) == 96)
    check(edgeBottomOffset(false, false, 0, false, 0, 144) == 144)
    check(edgeBottomOffset(false, false, 0, true, 0, 144) == 0)
    check(edgeBottomOffset(true, true, 60, false, 84, 144) == 0)
    check(edgeBottomOffset(true, false, 144, false, 0, 144) == 144)
    fun swipe(edge: SwipeEdge = SwipeEdge.BOTTOM) = EdgeSwipe(edge, 100f, 300L)

    for (edge in SwipeEdge.entries) {
        with(swipe(edge)) {
            check(readyAt() == null)
            check(release(0f, 0f, 850) == null)
            check(release(100f, 0f, 900) == null)
        }
        val sign = if (edge == SwipeEdge.RIGHT) -1f else 1f
        check(swipe(edge).release(sign * 140f, -140f, 200) == null)
        val bottom = edge == SwipeEdge.BOTTOM
        val x = if (bottom) 0f else sign
        val y = if (bottom) -1f else 0f
        check(swipe(edge).release(x * 99f, y * 99f, 950) == null)
        check(swipe(edge).release(-x * 150f, -y * 150f, 200) == null)
        val expected = if (bottom) SwipeAction.HOME else SwipeAction.BACK
        with(swipe(edge)) {
            move(-2f, 3f, 25)
            check(release(x * 100f, y * 100f, 950) == expected)
            check(release(x * 150f, y * 150f, 1500) == null)
        }
        with(swipe(edge)) {
            move(x * 240f, y * 240f, 90)
            move(x * 160f, y * 160f, 120)
            check(readyAt() == null)
            check(release(x * 200f, y * 200f, 800) == null)
        }
        if (!bottom) with(swipe(edge)) {
            move(x * 125f, 20f, 100)
            check(readyAt() == null)
            check(release(x * 125f, 20f, 950) == SwipeAction.BACK)
        }
    }

    with(swipe()) {
        move(10f, -99f, 25)
        check(readyAt() == null)
        move(12f, -120f, 800)
        check(readyAt() == 1100L)
        check(release(12f, -120f, 1099) == SwipeAction.HOME)
    }
    with(swipe()) {
        move(0f, -150f, 100)
        move(-3f, -155f, 295)
        check(readyAt() == 400L)
        check(release(1f, -148f, 400) == SwipeAction.RECENTS)
        check(readyAt() == null)
        check(release(1f, -148f, 600) == null)
    }
    with(swipe()) {
        move(0f, -150f, 100)
        move(30f, -150f, 380)
        check(readyAt() == 680L)
        check(release(30f, -150f, 679) == SwipeAction.HOME)
    }
    with(swipe()) {
        move(0f, -150f, 100)
        check(release(0f, -70f, 500) == null)
    }
    for ((time, expected) in listOf(399L to SwipeAction.HOME, 410L to SwipeAction.RECENTS)) {
        with(swipe()) {
            move(0f, -150f, 100)
            check(release(0f, -163f, time) == expected)
        }
    }
    with(swipe()) {
        move(0f, -150f, 100)
        move(0f, -163f, 410)
        check(readyAt() == 400L)
        check(release(0f, -180f, 450) == SwipeAction.HOME)
    }
    with(swipe()) {
        move(0f, -150f, 100)
        check(release(120f, -150f, 410) == null)
    }
    with(swipe()) {
        for (i in 0..120) move(0f, -100f - 2f * i, 100L + i * 16L)
        check(release(0f, -341f, 2030) == SwipeAction.HOME)
    }
    with(swipe()) {
        move(0f, -150f, 50)
        move(0f, -200f, 250)
        check(release(0f, -200f, 550) == SwipeAction.RECENTS)
    }
    println("PASS: edge directions, tap rejection, pullback, dwell, continuous movement and single release")
}
