package com.metrostart.launcher

import kotlin.math.abs
import kotlin.math.roundToInt

private fun checkAspect(area: WindowSizing.Area, box: WindowSizing.Rect, ratio: Float) {
    val w = box.w - 2 * area.edge
    val h = box.h - area.rail - area.edge
    // Each physical dimension can round by half a pixel.
    check(abs(w - h * ratio) <= .501f * (1f + ratio)) { "$box did not preserve content aspect $ratio" }
}

fun main() {
    // An IME can be taller than the lower pane or cover a full-height editor.
    for (height in listOf(320, 945, 1400, 2214)) {
        for (ime in listOf(0, 120, height / 2, height - 48)) {
            for (top in listOf(0, height / 3, height / 2, height * 2 / 3)) {
                for (pane in listOf(height - top, (height - top) / 2)) {
                    val input = WindowSizing.inputBounds(height, ime, top, pane)
                    check(input.pan in 0..top && input.height == minOf(pane, height - ime))
                    check(top - input.pan + input.height <= height - ime)
                    if (top + pane <= height - ime) check(input.pan == 0 && input.height == pane)
                }
            }
        }
    }
    // Use the usable screen, preserving both dp dimensions under a memory cap.
    val high = WindowSizing.pixelsPerStageApp(15_718_184L * 1024)
    check(high == WindowSizing.STAGE_PIXELS / 3)
    val floor = WindowSizing.STAGE_PIXELS / WindowSizing.MAX_WINDOWS
    check(WindowSizing.pixelsPerStageApp(0L) == floor)
    for ((w,h,dpi) in listOf(Triple(720,1504,320), Triple(1260,2567,560),
        Triple(1768,2208,420), Triple(2560,1440,480), Triple(662,2680,560))) {
        val screen = WindowSizing.Screen(w,h)
        for (gb in 1L..32L) {
            val ram = gb shl 30
            val budget = WindowSizing.pixelsPerStageApp(ram)
            check(budget in floor..high)
            check(budget == floor || budget * WindowSizing.MAX_WINDOWS * 12L <= ram / 48)
            val full = screen.buffer(dpi, budget)
            check(full.width * full.height <= budget)
            check(abs(full.width*160f / full.dpi - w*160f / dpi) < 3f)
            check(abs(full.height*160f / full.dpi - h*160f / dpi) < 4f)
            if (w*h <= budget) check(full == WindowSizing.Buffer(w,h,dpi))
            for (rows in listOf(320,700,910)) {
                val input = checkNotNull(WindowResize.stackSize(w, rows, full))
                check(input.dpi == full.dpi && input.width == full.width && input.height <= full.height)
            }
        }
    }
    for (n in 1..WindowSizing.MAX_WINDOWS) {
        val visible = WindowSizing.stageSlots(n)
        check(visible - n == if (n < WindowSizing.MAX_WINDOWS) 1 else 0)
        check(visible in 2..WindowSizing.MAX_WINDOWS)
    }
    val four = SplitPattern.FOUR
    for (d in listOf(1f, 1.5f, 2f, 2.625f, 3.5f)) {
        for ((w,h) in listOf(256 to 512, 320 to 600, 390 to 844, 599 to 902, 600 to 785, 720 to 900, 1280 to 800)) {
            val width = (w * d).toInt()
            val height = (h * d).toInt()
            for (landscape in listOf(true, false)) {
                val x = if (landscape) height else width
                val y = if (landscape) width else height
                val expected = if (minOf(w,h) >= 600) four else SplitPattern.TOP_BOTTOM
                check(WindowSizing.pattern(x, y, d, four) == expected)
                val area = WindowSizing.Area(2, 32, x, y, d)
                fun contained(r: WindowSizing.Rect) {
                    check(r.x >= 2 && r.y >= 32 && r.w > 0 && r.h > 0 && r.x + r.w <= 2 + x && r.y + r.h <= 32 + y)
                }
                val start = area.initial()
                val ratio = area.screen.aspect
                checkAspect(area, start, ratio)
                contained(start)
                check(area.resize(start, 0, 0, ratio) == start)
                val parked = area.move(start, 99999, 99999)
                for (origin in listOf(start, parked)) {
                    var previous = 0
                    for (dy in listOf(-10000, -600, -130, -24, 0, 34, 67, 345, 10000)) {
                        val taller = area.resize(origin, 0, dy, ratio)
                        check(taller.h >= previous)
                        previous = taller.h
                        for (dx in listOf(0, (dy * ratio).roundToInt(), -dy, 156)) {
                            val frame = area.resize(origin, dx, dy, ratio)
                            contained(frame)
                            checkAspect(area, frame, ratio)
                            check(frame.x == minOf(origin.x, area.left + x - frame.w))
                            check(frame.y == minOf(origin.y, area.top + y - frame.h))
                            // A short display can fit a portrait window only at its maximum height.
                            check(frame.w >= (168 * d).roundToInt() || frame.h == y)
                            check(frame.h >= (174 * d).roundToInt() || frame.w == x)
                        }
                    }
                    val target = area.thumbnail(origin, ratio)
                    val zoom = area.thumbnailScale(origin, target)
                    check(zoom > 0f && zoom < 1f)
                    check(abs((origin.w - 2 * area.edge) * zoom - (target.w - 2 * area.edge)) <= 2f)
                    check(abs((origin.h - area.rail - area.edge) * zoom - (target.h - 2 * area.edge)) <= 2f)
                }
                contained(area.fit(9999, -9, -1, 9999))
                val old = WindowSizing.Area(14, 56, 1820, 1620, 2f)
                val before = old.initial()
                val restored = area.restore(old, before)
                contained(restored)
                checkAspect(area, restored, ratio)
                contained(area.restore(old, old.fit(0, 0, 5000, 5000)))
                for (ratio in listOf(.27f, .64f, 1f, 1.55f, 3.7f)) {
                    val mini = area.thumbnail(area.initial(), ratio)
                    contained(mini)
                    val border = 2 * area.edge
                    check(abs((mini.w - border) - (mini.h - border) * ratio) <= maxOf(1f, ratio))
                    val corner = area.move(mini, -1000, 10000)
                    check(corner.x == area.left && corner.y + corner.h == area.top + area.height)
                    check(corner.w == mini.w && corner.h == mini.h)
                    val other = old.move(old.thumbnail(old.initial(), ratio), 9999, -999)
                    val folded = area.restore(old, other, ratio, minimized = true)
                    contained(folded)
                    check(folded.x + folded.w == area.left + area.width && folded.y == area.top)
                    check(folded.w == mini.w && folded.h == mini.h)
                }
                for (pattern in SplitPattern.entries) {
                    val geometry = SplitGeometry(pattern, x, y, d)
                    for (box in geometry.panes) {
                        val buffer = checkNotNull(WindowSizing.buffer(box.width, box.height, (160*d).toInt()))
                        check(buffer.width in 64..4096 && buffer.height in 64..4096 && buffer.dpi in 72..960)
                        check(buffer.width * buffer.height <= 8_388_608)
                        val distortion = buffer.width * box.height.toDouble() / (box.width * buffer.height)
                        check(abs(distortion - 1) < .01)
                    }
                }
            }
        }
    }
    // A right-aligned phone window must still grow on a vertical pull.
    val phone = WindowSizing.Area(16, 120, 1048, 2100, 2.75f)
    for (edge in WindowSizing.ExitEdge.entries) {
        val x = 16f + (phone.width - 180) * (edge.x + 1) / 2
        val y = 120f + (phone.height - 320) * (edge.y + 1) / 2
        val close = phone.close(x, y, 180f, 320f)
        check(close.edge == edge && close.scale(0f) == 1f && close.alpha(0f) == 1f)
        for (i in 1..60) {
            val t = i / 60f
            check(close.scale(t) < close.scale(t - 1f / 60) && close.alpha(t) < close.alpha(t - 1f / 60))
            check(close.dx(t) * edge.x + close.dy(t) * edge.y > 0)
            check(abs(close.dx(t)) + 90 * close.scale(t) <= 90f)
            check(abs(close.dy(t)) + 160 * close.scale(t) <= 160f)
            check(close.rotationY(t) * edge.x - close.rotationX(t) * edge.y > 0)
        }
        check(close.scale(.9f) < .2f && close.alpha(.9f) > .15f)
        check(close.scale(1f) < .11f && close.alpha(1f) == 0f)
    }
    val start = phone.initial()
    val ratio = phone.screen.aspect
    val smallest = phone.resize(start, -9999, 0, ratio)
    val limit = smallest.h - start.h
    check(smallest.w == (168 * phone.density).roundToInt())
    check(phone.grip(start, 0, limit, ratio).pull == 0f)
    check(phone.grip(start, 0, limit - 50, ratio).pull in 0.18f..0.32f)
    check(phone.grip(start, 0, limit - 160, ratio) == WindowSizing.Grip(smallest, 1f))
    check(phone.grip(smallest, -54, 0, ratio).pull < .35f)
    check(phone.grip(smallest, -20, 0, ratio).pull < .1f)
    check(phone.grip(smallest, -54, 110, ratio).pull == 0f)
    check(phone.grip(smallest, 999, 999, ratio).pull == 0f)
    for (d in listOf(1f, 1.5f, 2.75f, 3.5f, 4f)) {
        val frame = WindowSizing.Area(0, 0, (360*d).toInt(), (740*d).toInt(), d)
        val aspect = frame.screen.aspect
        val min = frame.resize(frame.initial(), -9999, 0, aspect)
        for (inward in listOf(8, 16, 32, 52, 58)) {
            val px = -(inward*d).roundToInt()
            val across = frame.grip(min, px, 0, aspect)
            val up = frame.grip(min, 0, px, aspect)
            check(across.box == min && up.box == min && abs(across.pull-up.pull) < .02f)
            check((across.pull == 1f) == (inward > 56))
        }
    }
    val pull = WindowSizing.MinimizePull()
    check(pull.update(1f, 0L) == 120L && !pull.armed)
    check(pull.update(0f, 20L) == 0L && !pull.armed)
    check(pull.update(.25f, 40L) == 0L)
    check(pull.update(1f, 120L) == 40L && !pull.armed)
    check(pull.update(1f, 160L) == 0L && pull.armed)
    check(pull.update(.91f, 170L) == 0L && pull.armed)
    check(pull.update(.75f, 180L) == 0L && !pull.armed)
    check(pull.update(.99f, 260L) == 0L && !pull.armed)
    check(pull.update(1f, 350L) == 0L && pull.armed)
    check(pull.update(0f, 400L) == 0L && !pull.armed)
    val larger = phone.resize(start, 0, 260, ratio)
    check(larger.h == start.h + 260 && larger.w > start.w && larger.x < start.x && larger.y == start.y)
    val fixed = phone.screen.buffer(440)
    check(fixed.width * fixed.height <= 2_560_000)
    for (dy in -800..950 step 7) {
        val rect = phone.resize(start, 0, dy, ratio)
        val width = rect.w - 2 * phone.edge
        val height = rect.h - phone.rail - phone.edge
        val scale = WindowResize.widthScale(width, fixed.width)
        check(abs(scale * fixed.width - width) < .001f && abs(scale * fixed.height - height) < 2)
    }
    val landscape = WindowSizing.Area(42, 30, 1720, 614, 2.5f)
    val cover = WindowSizing.Area(5, 42, 485, 1044, 2f)
    var previous = phone
    var box = larger
    repeat(10) {
        for (next in listOf(landscape, cover, phone)) {
            box = next.restore(previous, box)
            checkAspect(next, box, next.screen.aspect)
            check(box.w <= next.width && box.h <= next.height)
            previous = next
        }
    }
    // Transient tiny bounds during a fold must not invert a range.
    val tiny = WindowSizing.Area(0, 0, 1, 1, 2.5f)
    check(tiny.restore(phone, larger, ratio) == WindowSizing.Rect(0, 0, 1, 1))
    // Phone dividers can produce landscape app canvases, even when the host
    // stays in portrait. Never constrain these buffers to the app's old aspect.
    for (h in listOf(320, 470, 640, 900, 1260, 1520, 1830)) {
        val surface = checkNotNull(WindowSizing.buffer(1260, h, 480))
        check(surface.width == 1260 && surface.height == h)
    }
    check(WindowSizing.buffer(1,0,320) == null)
    println("PASS: fold, rotation, density, window bounds, display buffer limits and aspect ratio")
}
