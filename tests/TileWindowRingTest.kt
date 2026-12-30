package com.metrostart.launcher

fun main() {
    // 800 px, 320 dpi. The original 84 px square intercepted the centre of
    // this 1x1 tile at (718,773), even outside its circular resize handle.
    val resizeCorner = RingPoint(758f, 808f)
    check(!resizeCorner.acceptsHandle(718f, 773f, 42f))
    check(resizeCorner.acceptsHandle(727f, 797f, 42f))
    val narrow = RingPoint(233f, 39f)
    val tiny = RingPoint(230f, 30f)
    check(narrow.near(230f, 30f, 21f) && !narrow.acceptsHandle(230f, 30f, 21f, tiny))
    check(narrow.acceptsHandle(233f, 38f, 21f, tiny))
    for (count in 2..7) {
        for (i in 0 until count) {
            check(TileMenuMotion.enter(0f, i, count) == 0f)
            check(TileMenuMotion.enter(1f, i, count) == 1f)
            val frames = (0..100).map { TileMenuMotion.enter(it / 100f, i, count) }
            check(frames.all { it in 0f..1.04f } && frames.max() > 1.015f)
            // Interrupt an opening ring at any frame. No button jumps to the fully open pose.
            for (at in frames) {
                val exit = (0..20).map { at * TileMenuMotion.exit(it / 20f, i) }
                check(exit.first() == at && exit.last() == 0f)
                check(exit.zipWithNext().all { (a, b) -> b <= a })
            }
        }
        for (slot in 1 until count)
            check(TileMenuMotion.enter(.24f, slot - 1, count) > TileMenuMotion.enter(.24f, slot, count))
        check(TileMenuMotion.exit(.12f, 0) < TileMenuMotion.exit(.12f, count - 1))
    }

    for (size in 2..9) {
        val menu = WindowRingMenu(size)
        check(menu.slot(0) == 0 && menu.slot(1) == 1)
        check(menu.canTurn(2) == (size > 2) && !menu.canTurn(size))
        for (capacity in 2..7) {
            val indices = List(minOf(size, capacity), menu::slot)
            check(indices == indices.indices.toList())
            check(indices.take(2) == listOf(0, 1))
        }
        check(menu.snap(.35f) == 0 && menu.snap(-.38f) == -1 && menu.snap(.71f) == 1)
        for (index in 0 until size) {
            check(menu.slot(0) == index)
            val second = menu.slot(1)
            menu.turn(1)
            check(menu.slot(0) == second)
        }
        check(menu.slot(0) == 0)
        menu.turn(-1)
        check(menu.slot(0) == size - 1 && menu.slot(1) == 0)
    }

    // The original 360 dp phone at 480 dpi put both buttons above the
    // folder. Check the entire arc and animation, including overshoot.
    fun member(bounds: RingBounds, x: Float, y: Float, side: Float, minimum: Int = 2) {
        val description = "$bounds at $x,$y ($side)"
        val desktop = TileWindowRing.place(bounds.right + 9, 0f, bounds.bottom, x, y, x + side, y + side,
            RingPoint(x + side - 6, y + side - 51), RingPoint(x + side - 6, y + side - 9), true)
        val ring = checkNotNull(TileWindowRing.forFolder(bounds, x, y, x + side, y + side, desktop)) { description }
        fun sweep(arc: TileWindowRing): Float {
            val a = arc.point(0f)
            val b = arc.point(1f)
            return (a.x - arc.pivot.x) * (b.y - arc.pivot.y) - (a.y - arc.pivot.y) * (b.x - arc.pivot.x)
        }
        if (desktop != null) check(sweep(desktop) * sweep(ring) > 0f) { "Reversed arc $description" }
        check(ring.capacity >= minimum) { "Only ${ring.capacity} in $description" }
        check(ring.pivot.near(x + side * .5f, y + side * .5f, .01f))
        for (i in 0..(ring.capacity - 1) * 3) for (reveal in listOf(0f, .25f, .5f, .75f, 1f, 1.04f)) {
            val p = ring.point(i / 3f, reveal)
            check(p.x in bounds.left + 27..bounds.right - 27 && p.y in bounds.top + 27..bounds.bottom - 27)
        }
        val points = List(ring.capacity) { ring.point(it.toFloat()) }
        for ((index, p) in points.withIndex()) {
            check(points.take(index).none { it.near(p.x, p.y, 56f) })
            check(!p.near(p.x.coerceIn(x, x + side), p.y.coerceIn(y, y + side), 27f))
            check(ring.pivot.near(p.x, p.y, 107f))
        }
        check(ring.slide(points[0], points[1]) < -.99f)
        check(ring.slide(points[1], points[0]) > .99f)
    }
    for (width in listOf(254f, 276f, 320f, 360f, 390f, 400f, 412f, 500f, 599f)) {
        val pad = width * 10 / 390
        val gap = width * 7 / 390
        val step = (width - 2 * pad + gap) / 6
        val side = step - gap
        val bottom = 735f
        val body = RingBounds(pad, bottom - TileWindowRing.FOLDER_BODY_DP, width - pad, bottom)
        for (i in 0..5) member(body, pad + step * i, body.top, side, if (width < 450f) 3 else 2)
    }
    // Horizontal tablet band, partly clipped columns and a tall scrolling folder.
    member(RingBounds(580f, 74f, 916f, 598f), 580f, 74f, 64f, 3)
    member(RingBounds(0f, 74f, 420f, 598f), -18f, 295f, 60f)
    member(RingBounds(780f, 74f, 1040f, 598f), 1010f, 478f, 60f)
    member(RingBounds(10f, 20f, 266f, 510f), 10f, 232f, 41f)
    member(RingBounds(10f, 20f, 266f, 510f), 203f, 490f, 41f)
    check(TileWindowRing.forFolder(RingBounds(8f, 100f, 230f, 135f), 8f, 100f, 49f, 141f, null) == null)
    // An unobstructed member must follow the original arc, frame for frame.
    val outside = checkNotNull(TileWindowRing.place(412f, 0f, 800f, 180f, 250f, 228f, 298f, small = true))
    val inside = checkNotNull(TileWindowRing.forFolder(RingBounds(30f, 100f, 390f, 590f),
        180f, 250f, 228f, 298f, outside))
    check(inside.capacity == outside.capacity)
    for (slot in 0 until inside.capacity) for (frame in 0..20)
        check(inside.point(slot.toFloat(), frame / 20f) == outside.point(slot.toFloat(), frame / 20f))

    // Cover, compact phone, unfolded portrait and landscape. Test edge tiles,
    // notches, scrolling, both toolbar positions and both existing corner controls.
    for ((w, h) in listOf(254 to 560, 320 to 568, 412 to 825, 710 to 885, 960 to 640, 1280 to 800, 700 to 246)) {
        for (barAtTop in listOf(false, true)) for (notch in listOf(0, 32)) {
            val top = 0f + notch + if (barAtTop) 54 else 0
            val bottom = h.toFloat() - if (barAtTop) 0 else 54
            fun verify(l: Float, t: Float, r: Float, b: Float): TileWindowRing {
                val handle = minOf(w - 21f, r - 6f)
                val resizeY = (b - 9f).coerceIn(21f, bottom - 21f)
                val removeY = minOf(t + 9f, resizeY - 42f).coerceAtLeast(21f)
                val resize = RingPoint(handle, resizeY)
                val remove = RingPoint(if (resizeY - removeY < 42f) maxOf(21f, handle - 42f) else handle, removeY)
                val ring = checkNotNull(TileWindowRing.place(w.toFloat(), top, bottom, l, t, r, b, remove, resize, r - l < 60 && b - t < 60)) {
                    "No placement for $w x $h, $top..$bottom, ($l, $t)-($r, $b)"
                }
                val points = List(ring.capacity) { ring.point(it.toFloat()) }
                for ((i, p) in points.withIndex()) {
                    check(points.take(i).none { it.near(p.x, p.y, 56f) })
                    check(p.x in 27f..w - 27f && p.y in top + 27f..bottom - 27f)
                    check(!remove.near(p.x, p.y, 51f) && !resize.near(p.x, p.y, 51f))
                }
                check(ring.slide(points[0], points[1]) < -.99f)
                check(ring.slide(points[1], points[0]) > .99f)
                return ring
            }
            for (span in listOf(36f, 56f, 112f, 248f, w - 12f)) {
                for (x in listOf(6f, w - span - 6f, (w - span) / 2, -span / 2, w - 5f)) {
                    for (y in listOf(top + 12f, bottom - span - 8f, top - span / 2f, bottom - 5f)) {
                        verify(x, y, x + span, y + span)
                    }
                }
            }
            if (w >= 412 && h >= 560) {
                val ring = verify(180f, top + 180f, 228f, top + 228f)
                check(ring.capacity >= 5)
                check(ring.pivot == RingPoint(204f, top + 204f))
            }
        }
    }
    println("PASS: window ring, shortcut rotation, stagger, interrupted dismissal, edge tiles, handles, cover, inner and rotated layouts")
}
