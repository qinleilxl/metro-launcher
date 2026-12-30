package com.metrostart.launcher

import kotlin.math.abs

fun main() {
    fun verify(pattern: SplitPattern, width: Int, height: Int, density: Float, x: Float, y: Float,
               bottomX: Float = x, rightY: Float = y) {
        val frame = SplitGeometry(pattern, width, height, density, SplitRatios(x, y, bottomX, rightY))
        val panes = frame.panes
        check(panes.size == pattern.count)
        check(frame.bars.size == when {
            pattern == SplitPattern.STAGE -> 1
            pattern.count == 2 -> 1
            pattern.count == 3 -> 2
            else -> 4
        })
        val all = panes + frame.bars.map { it.box }
        for ((i, a) in all.withIndex()) {
            check(a.left in 0..width && a.right in a.left..width)
            check(a.top in 0..height && a.bottom in a.top..height)
            for (j in 0 until i) {
                val b = all[j]
                check(maxOf(a.left, b.left) >= minOf(a.right, b.right) ||
                    maxOf(a.top, b.top) >= minOf(a.bottom, b.bottom))
            }
        }
        // Include the entire rail viewport even if it has fewer apps or scrolls.
        val dx = frame.columns.second - frame.columns.first
        val dy = frame.rows.second - frame.rows.first
        val extra = when (pattern) {
            SplitPattern.FOUR -> dx.toLong() * dy
            SplitPattern.STAGE -> frame.height.toLong() * frame.columns.first + width.toLong() * frame.boardTop
            else -> 0L
        }
        check(all.sumOf { it.width.toLong() * it.height } + extra == width.toLong() * height)
        if (width >= 2 && height >= 2) check(panes.all { it.width > 0 && it.height > 0 })
        for (axis in listOf(frame.columns, frame.rows)) {
            check(axis.first in axis.min..axis.max)
            check(axis.moved(-1e6f) <= axis.moved(0f) && axis.moved(0f) <= axis.moved(1e6f))
            check(axis.moved(0f) in 0f..1f)
            check(abs(axis.moved(-1e6f) * axis.space - axis.min) < .01f)
            check(abs(axis.moved(1e6f) * axis.space - axis.max) < .01f)
        }
        when (pattern) {
            SplitPattern.STAGE -> {
                val primary = panes.single()
                check(primary.left == frame.columns.second && primary.height == frame.height)
                check(frame.columns.min == frame.columns.max)
                check(frame.boardTop >= frame.stripHeight && frame.stripTop >= frame.actionsHeight)
                check(primary.width >= frame.columns.first)
                val right = SplitGeometry(pattern, width, height, density, x, y, railOnRight = true)
                fun mirror(b: SplitGeometry.Box) = b.copy(left = width - b.right, right = width - b.left)
                check(right.panes.single() == mirror(primary))
                check(right.bars.single().box == mirror(frame.bars.single().box))
                check(right.railLeft == width - frame.columns.first)
                check(frame.boardTop == right.boardTop && frame.stripTop == right.stripTop)
                check(frame.preview(2).bottom <= frame.height)
                check(frame.height - frame.preview(2).bottom <= 2)
                if (minOf(width, height) >= 160) {
                    val ratio = frame.screen.aspect
                    check(abs(primary.height - primary.width / ratio) < 2)
                    check(abs(frame.previewHeight - frame.columns.first / ratio) <= 1.5f + 1f / ratio)
                }
                var top = 0
                for (index in 0 until WindowSizing.MAX_WINDOWS - 1) {
                    val card = frame.preview(index)
                    check(right.preview(index) == mirror(card))
                    check(card.left == 0 && card.right == frame.columns.first && card.top == top)
                    check(card.height == frame.previewHeight && card.height >= 0)
                    check(card.top == index * frame.previewPitch)
                    top = card.bottom + frame.railGap
                }
            }
            SplitPattern.TOP_BOTTOM -> check(panes[0].width == width && panes[1].top == frame.rows.second)
            SplitPattern.LEFT_RIGHT -> check(panes[0].height == height && panes[1].left == frame.columns.second)
            SplitPattern.LEFT_TWO -> check(panes[0].height == height &&
                panes[1].left == panes[2].left && panes[2].top == frame.rows.second)
            SplitPattern.TOP_TWO -> check(panes[0].width == width &&
                panes[1].top == panes[2].top && panes[2].left == frame.columns.second)
            SplitPattern.FOUR -> {
                val (tl, tr, bl, br) = panes
                check(tl.right == bl.right || tl.bottom == tr.bottom)
                check(tr.left - tl.right == dx && br.left - bl.right == dx)
                check(bl.top - tl.bottom == dy && br.top - tr.bottom == dy)
                check(frame.bars.map { it.axis.first } == listOf(tl.right, bl.right, tl.bottom, tr.bottom))
                check(frame.bars.map { if (it.vertical) it.box.left else it.box.top } ==
                    frame.bars.map { it.axis.first })
                if (x == bottomX) check(tl.right == bl.right)
                if (y == rightY) check(tl.bottom == tr.bottom)
            }
        }
    }
    val sizes = listOf(320 to 497, 879 to 1851, 1080 to 2200, 1381 to 1703,
        1768 to 2208, 2160 to 1968, 2560 to 1440, 3840 to 2160, 1080 to 84)
    for (pattern in SplitPattern.entries) {
        for (n in 0..50) for (h in 0..50) verify(pattern, n, h, 3.5f, 0f, 1f)
        for ((w, h) in sizes) for (density in listOf(1f, 1.5f, 2.625f, 3.5f)) {
            for (x in listOf(-1f, .37f, .5f, .66f, 2f)) for (y in listOf(0f, .41f, .5f, .7f, 1f)) {
                verify(pattern, w, h, density, x, y)
                verify(pattern, h, w, density, x, y)
            }
        }
    }
    // A narrow viewport temporarily clamps the wide screen split. First drag
    // must follow the finger from the actual separator, with no position jump.
    val wide = SplitGeometry(SplitPattern.FOUR, 2201, 1801, 2f, .22f, .68f)
    val cover = SplitGeometry(SplitPattern.TOP_BOTTOM, 803, 903, 3f, .22f, .68f)
    check(wide.columns.first == 480 && wide.rows.first == 1211)
    check(cover.rows.first == cover.rows.max)
    val dragged = SplitGeometry(SplitPattern.TOP_BOTTOM, 803, 903, 3f, yRatio = cover.rows.moved(-41f))
    check(dragged.rows.first == cover.rows.first - 41)
    check(SplitGeometry(SplitPattern.FOUR, 2201, 1801, 2f, .22f, .68f).panes == wide.panes)
    // Each grip moves its own pair. The perpendicular divider stays continuous
    // until the staggered pair is aligned again, even after a reversal.
    fun four(ratios: SplitRatios) = SplitGeometry(SplitPattern.FOUR, 2560, 1498, 2.25f, ratios)
    val grid = four(SplitRatios())
    for ((grip, affected) in listOf(setOf(0, 1), setOf(2, 3), setOf(0, 2), setOf(1, 3)).withIndex()) {
        val offset = four(grid.moved(grip, 135f))
        val peer = grip xor 1
        val cross = grip xor 2
        check(offset.panes.indices.filter { offset.panes[it] != grid.panes[it] }.toSet() == affected)
        check(offset.bars[grip].axis.first == grid.bars[grip].axis.first + 135)
        check(offset.bars[peer].axis.first == grid.bars[peer].axis.first)
        val other = four(offset.moved(peer, -96f))
        check(other.bars[grip].axis.first == offset.bars[grip].axis.first)
        check(other.bars[peer].axis.first == grid.bars[peer].axis.first - 96)
        val linked = four(other.moved(cross, 80f))
        check(linked.bars[grip].axis.first == other.bars[grip].axis.first)
        check(linked.bars[peer].axis.first == other.bars[peer].axis.first)
        check(linked.bars[cross].axis.first == grid.bars[cross].axis.first + 80)
        check(linked.panes == four(other.moved(cross xor 1, 80f)).panes)
        check(offset.moved(grip, -125f) == grid.ratios)
        check(offset.moved(grip, -180f, step = true) == grid.ratios)
        check(four(offset.moved(grip, -180f)).bars[grip].axis.first == grid.bars[grip].axis.first - 45)
        val snapped = four(linked.moved(peer, 231f))
        val independent = four(snapped.moved(cross, 64f, step = true))
        check(independent.bars[cross xor 1].axis.first == snapped.bars[cross xor 1].axis.first)
        check(independent.bars[cross].axis.first == snapped.bars[cross].axis.first + 64)
        val saved = SplitRatios.restore(null)
        saved[SplitPattern.FOUR.ordinal] = other.ratios
        val state = SplitRatios.save(saved)
        check(SplitRatios.restore(state).contentEquals(saved))
        val legacy = SplitRatios.restore(state.copyOf(state.size - 2))[SplitPattern.FOUR.ordinal]
        check(legacy == SplitRatios(other.ratios.x, other.ratios.y))
    }
    for ((w, h) in sizes + listOf(0 to 0, 1 to 2, 4 to 13, 17 to 12)) {
        for (density in listOf(1f, 2.25f, 3.5f)) for (fraction in listOf(0f, .4f, .62f, 1f)) {
            verify(SplitPattern.FOUR, w, h, density, .39f, .67f, bottomX = fraction)
            verify(SplitPattern.FOUR, h, w, density, .32f, .49f, rightY = fraction)
        }
    }
    // A legacy pin's width, a drag, a side change and application count cannot
    // change the board's boundary or the pixels used by an open app.
    for ((w,h) in sizes) for (density in listOf(1f, 2f, 3.5f)) {
        val stage = SplitGeometry(SplitPattern.STAGE, w, h, density)
        val primary = stage.panes.single()
        for (fraction in listOf(0f, .16f, .20f, .25f, .40f, 1f)) {
            val other = SplitGeometry(SplitPattern.STAGE, w, h, density, fraction)
            check(other.panes == stage.panes && other.stripTop == stage.stripTop)
            check(other.preview(2) == stage.preview(2))
            check(stage.columns.moved(-999f) == stage.columns.moved(999f))
        }
        if (minOf(w, h) < 160) continue
        for (ramGiB in listOf(0, 6, 8, 12, 16)) {
            val budget = WindowSizing.pixelsPerStageApp(ramGiB.toLong() shl 30)
            val buffer = stage.screen.buffer((density * 160).toInt(), budget)
            check(buffer.width * buffer.height <= budget)
            for (box in listOf(primary, stage.preview(0), stage.preview(2))) {
                val scale = WindowResize.scale(box.width, box.height, buffer.width, buffer.height, false)
                check(scale * buffer.width >= box.width - .01f && scale * buffer.height >= box.height - .01f)
                check(scale * buffer.width - box.width < 5 && scale * buffer.height - box.height < 5)
            }
        }
    }
    verify(SplitPattern.STAGE, 131072, 98304, 4f, .4f, .5f)
    println("PASS: six split layouts, independent row and column grips, snapping, restore, fixed stage and folds")
}
