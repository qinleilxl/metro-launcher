package com.metrostart.launcher

fun main() {
    val inner = WindowSizing.Buffer(1325, 965, 252)
    val outer = WindowSizing.Buffer(848, 1508, 330)
    check(WindowResize.changesAxes(inner, outer) && WindowResize.changesAxes(outer, inner))
    check(!WindowResize.changesAxes(null, inner))
    check(!WindowResize.changesAxes(inner, inner.copy(height = 417)))
    check(!WindowResize.changesAxes(outer, outer.copy(dpi = 420)))
    // A floating resize keeps its cadence, independent of tablet dividers.
    var last = 0L
    val ticks = mutableListOf<Long>()
    for (time in 0L..1600L step 8) {
        val wait = WindowResize.delay(true, time, last)
        if (wait == 0L) {
            ticks.add(time)
            last = time
        }
        check(WindowResize.delay(false, time, last) == 0L)
    }
    check(ticks.size in 5..32)
    check(ticks.zipWithNext().all { (a, b) -> b - a in 40L..250L })
    for ((w, h) in listOf(800 to 742, 1280 to 500, 604 to 1500, 2215 to 1670)) {
        for ((width, height) in listOf(800 to 345, 200 to 512, 1130 to 1966, 1800 to 1340)) {
            val zoom = WindowResize.scale(width, height, w, h, false)
            val fit = WindowResize.scale(width, height, w, h, true)
            check(zoom * w >= width - .01f && zoom * h >= height - .01f)
            check(fit * w <= width + .01f && fit * h <= height + .01f)
        }
    }
    val sizes = listOf(592 to 1400, 592 to 788, 592 to 359, 942 to 1914, 746 to 2060)
    for ((w,h) in sizes) for ((newW,newH) in sizes) {
        val from = checkNotNull(WindowSizing.buffer(w, h, 420, split = true))
        val to = checkNotNull(WindowSizing.buffer(newW, newH, 420, split = true))
        val during = WindowResize.splitScale(newW, newH, from, to)
        val settled = WindowResize.splitScale(newW, newH, to, to)
        check(kotlin.math.abs(during * from.dpi - settled * to.dpi) < .01f)
        val previous = WindowResize.splitScale(w, h, from, from)
        if (w == newW) check(kotlin.math.abs(during / previous - 1f) < .002f)
    }

    // The first MOVE can update immediately. More events must not postpone
    // the deadline, including a reversal or a stream faster than the renderer.
    val interval = WindowResize.delay(true, 800L, 800L, divider = true)
    check(interval in 16L..80L)
    check(WindowResize.delay(true, 800L, 0L, divider = true) == 0L)
    for (dt in 0L..interval * 2) {
        val now = 800L + dt
        check(WindowResize.delay(true, now, 800L, divider = true) == maxOf(0L, interval - dt))
        // UP/CANCEL submits the latest bounds without a trailing cooldown.
        check(WindowResize.delay(false, now, 800L, divider = true) == 0L)
    }
    // A slow producer gets a bounded grace period, independently of a fast
    // neighbour. Repeated MOVE events never extend that original deadline.
    var elapsed = interval
    while (true) {
        val wait = WindowResize.delay(true, 800L + elapsed, 800L, divider = true, waitingForFrame = true)
        check(WindowResize.delay(true, 800L + elapsed, 800L, divider = true) == 0L)
        check(WindowResize.delay(false, 800L + elapsed, 800L, divider = true, waitingForFrame = true) == 0L)
        if (wait == 0L) break
        check(wait in 1L..16L && elapsed < 200L)
        elapsed += wait
    }
    check(elapsed in (interval + 1)..200L)
    // Motion is shared by the panes, but each pane paces its own updates.
    // Slow movement stays live. A fast reversal must not cancel its distance.
    for (density in listOf(1f, 2.25f, 3.5f)) for (step in listOf(8, 16, 32)) {
        val motion = WindowResize.DividerMotion(density, 100f, 0L)
        var t = 0L
        var x = 100f
        fun move(dpPerMs: Float) {
            t += step
            x += dpPerMs * step * density
            motion.move(x, t)
        }
        repeat(60) { move(.075f); check(!motion.fast(t)) }
        repeat(6) { move(.42f) }
        check(motion.fast(t))
        repeat(12) { move(if (it % 2 == 0) -.35f else .35f); check(motion.fast(t)) }
        check(!motion.fast(t + 170L))
        t += 300L
        repeat(12) { move(-.075f); check(!motion.fast(t)) }
        repeat(6) { move(-.46f) }
        check(motion.fast(t))
        repeat(32) { move(.045f) }
        check(!motion.fast(t))
    }
    val burst = WindowResize.DividerMotion(2f, 0f, 700L)
    burst.move(78f, 742L)
    val waitForPause = burst.remaining(742L)
    check(waitForPause in 60L..160L)
    check(burst.remaining(742L + waitForPause) == 0L)
    // A single old buffer is insufficient, repeated frames postpone reveal
    // only within a fixed limit, and a static producer cannot block input.
    check(WindowResize.revealDelay(1200L, 900L, 930L, 930L) > 0L)
    check(WindowResize.revealDelay(1310L, 900L, 930L, 930L) == 0L)
    check(WindowResize.revealDelay(1310L, 900L, 1200L, 1200L) > 0L)
    check(WindowResize.revealDelay(1310L, 900L, 930L, 1300L) > 0L)
    check(WindowResize.revealDelay(1600L, 900L, 930L, 1599L) == 0L)
    check(WindowResize.revealDelay(1600L, 900L, null, null) == 0L)

    // OPPO four-way split: the recorder grows from 502 px to 779 px.
    // The divider, the delayed UP frame and a downsampled PixelCopy cover
    // must all keep the same text size, including after reversing direction.
    for ((w, h) in listOf(1269 to 502, 1269 to 941, 2165 to 1440, 739 to 738)) {
        val screen = checkNotNull(WindowSizing.buffer(w, h, 360, split = true))
        for (fit in listOf(false, true)) {
            val oldScale = WindowResize.tabletScale(w, h, screen.width, screen.height, fit, 0f)
            val heldWidth = oldScale * screen.width
            for ((x, y) in listOf(w to 779, w to 395, 1779 to h, 512 to h, w to h)) {
                for (source in listOf(screen.width, screen.width * 2 / 3)) {
                    val rows = (screen.height.toLong() * source / screen.width).toInt()
                    val zoom = WindowResize.tabletScale(x, y, source, rows, fit, heldWidth)
                    check(kotlin.math.abs(zoom * source - heldWidth) < .001f)
                }
                val fresh = checkNotNull(WindowSizing.buffer(x, y, 360, split = true))
                check(WindowResize.tabletScale(x, y, fresh.width, fresh.height, fit, 0f) ==
                    WindowResize.scale(x, y, fresh.width, fresh.height, fit))
            }
        }
    }

    // OPPO tablet: a portrait app rotated 1136 x 738 to 738 x 1136.
    val orientation = WindowResize.Orientation()
    check(!orientation.update(false,true))
    check(orientation.update(true,true) && orientation.portrait)
    repeat(10) { check(!orientation.update(true,false) && orientation.portrait) }
    check(!orientation.update(false,false) && !orientation.rotated && orientation.portrait)
    // A landscape video in the same app may legitimately switch back.
    check(orientation.update(true,false) && !orientation.portrait)
    check(!orientation.update(true,true) && !orientation.portrait)
    check(!orientation.update(false,true) && !orientation.rotated)
    val letterbox = WindowResize.Projection(1136,738)
    check(!letterbox.contains(100f,369f) && !letterbox.contains(1100f,369f))
    check(letterbox.contains(568f,737f))
    check(kotlin.math.abs((568 - letterbox.left) / letterbox.scale - 369) < .01f)
    check(kotlin.math.abs((369 - letterbox.top) / letterbox.scale - 568) < .01f)
    val wideApp = WindowResize.Projection(738,1136)
    check(!wideApp.contains(369f,100f) && wideApp.contains(369f,568f))
    for (short in listOf(356, 706, 738, 1200, 1600, 2208)) {
        val fit = checkNotNull(WindowResize.portraitBuffer(short,360))
        check(fit.width < fit.height && fit.width * fit.height <= 2_560_000)
        check(fit.width * 160f / fit.dpi >= 319)
        val scale = WindowResize.scale(2560, short, fit.width, fit.height, true)
        check(fit.width * scale in short * .99f..short.toFloat())
        check(kotlin.math.abs(fit.height * scale - short) < .01f)
    }

    // Both panes follow the exact divider height without changing horizontal
    // resolution or DPI, including when crossing the portrait boundary.
    for ((w, h, dpi) in listOf(Triple(1260, 2567, 560), Triple(720, 1440, 320),
        Triple(1768, 2208, 420), Triple(2560, 1440, 480), Triple(2160, 3840, 640),
        Triple(320, 540, 160), Triple(2840, 990, 420))) {
        val layout = SplitGeometry(SplitPattern.TOP_BOTTOM, w, h, dpi / 160f)
        val axis = layout.rows
        val limit = checkNotNull(layout.stackLimit)
        check(limit.width * limit.height <= 2_560_000 && maxOf(limit.width, limit.height) <= 2560)
        val scale = WindowResize.widthScale(w, limit.width)
        for (upper in listOf(true, false)) {
            fun exact(y: Int) = checkNotNull(WindowResize.stackSize(w, if (upper) y else axis.space - y, limit))
            val rest = exact(axis.first)
            for (sweep in listOf(axis.first..axis.max, axis.max downTo axis.min, axis.min..axis.first)) {
                for (y in sweep) {
                    val height = if (upper) y else axis.space - y
                    val target = exact(y)
                    check(target.width == limit.width && target.dpi == limit.dpi)
                    check(target.height * scale in height - .001f..height + scale + .001f)
                }
            }
            val atMin = exact(axis.min)
            val atMax = exact(axis.max)
            check(if (upper) atMin.height < rest.height && rest.height < atMax.height
                else atMax.height < rest.height && rest.height < atMin.height)
        }
        check(SplitGeometry(SplitPattern.STAGE, w, h, dpi / 160f).stackLimit == null)
        check(SplitGeometry(SplitPattern.LEFT_RIGHT, w, h, dpi / 160f).stackLimit == null)
    }

    // Moving the stage grip cannot trigger a display configuration change.
    for ((w, h, dpi) in listOf(Triple(1260, 2567, 560), Triple(720, 1504, 320),
        Triple(1768, 2208, 420), Triple(2560, 1440, 480), Triple(2240, 588, 480))) {
        val layout = SplitGeometry(SplitPattern.STAGE, w, h, dpi / 160f)
        val axis = layout.columns
        val original = layout.screen.buffer(dpi)
        for (move in -1000..1000 step 11) {
            val next = SplitGeometry(SplitPattern.STAGE, w, h, dpi / 160f, axis.moved(move.toFloat()))
            check(next.panes == layout.panes && next.boardTop == layout.boardTop)
            check(next.screen.buffer(dpi) == original)
        }
    }
    // The host expands before the display or the PixelCopy callback finishes.
    // The old 813 x 805 texture was briefly enlarged to fill 801 x 1549.
    for ((w,h,short) in listOf(Triple(801,1549,793), Triple(933,1918,926), Triple(1392,721,402))) {
        val full = if (w == 801) WindowSizing.Buffer(813,1573,331)
            else WindowSizing.Screen(w,h).buffer(440)
        val keyboard = checkNotNull(WindowResize.stackSize(w,short,full))
        val stable = WindowResize.stageScale(w,h,full)
        check(stable == WindowResize.scale(w,h,full.width,full.height,false))
        check(WindowResize.scale(w,h,keyboard.width,keyboard.height,false) > stable * 1.5f)
        for (buffer in listOf(keyboard, full)) {
            check(kotlin.math.abs(buffer.width * stable - w) < 1f)
            check(buffer.height * stable >= (if (buffer === full) h else short) - .01f)
        }
    }
    // Real Vivo viewport: an 8px landscape crossover caused Android to
    // briefly shrink the portrait app to half width when showing the IME.
    val vivo = WindowSizing.Buffer(1260,2590,560)
    val editor = WindowResize.stageSize(933,1918,991,vivo)
    check(editor == vivo.copy(height = 1261))
    check(WindowResize.stageSize(933,1918,0,vivo) == vivo)
    for (inset in 0..1870) {
        val visible = 1918 - inset
        val size = WindowResize.stageSize(933,1918,inset,vivo)
        check(size.width == vivo.width && size.dpi == vivo.dpi)
        val excess = size.height * WindowResize.stageScale(933,1918,vivo) - visible
        check(excess in -.01f..12f)
    }
    check(WindowResize.stageSize(933,1918,1200,vivo).height < vivo.width)
    val landscape = WindowSizing.Buffer(1958,933,500)
    check(WindowResize.stageSize(1958,933,460,landscape) == landscape.copy(height = 473))
    println("PASS: live divider cadence, fixed stage buffers, keyboard handoff, split reversals and stable text")
}
