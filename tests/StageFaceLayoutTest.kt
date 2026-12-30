package com.metrostart.launcher

import kotlin.math.abs

fun main() {
    for (cols in 1..6) for (rows in 1..6) for (count in 1..WindowSizing.MAX_WINDOWS) {
        val left = StageFaceLayout(cols, rows, count, false)
        val right = StageFaceLayout(cols, rows, count, true)
        check(abs(left.main.x + right.main.x - left.width) < .001f)
        check(abs(left.divider + right.divider - left.width) < .001f)
        for (layout in listOf(left, right)) {
            val railRight = layout === right
            check((layout.main.x < layout.divider) == railRight)
            check(layout.line in 0f..layout.body)
            if (cols >= 2 && rows >= 2 && maxOf(cols, rows) >= 3) check(layout.more == 0)
            if (count > 1) check(layout.rail.size + maxOf(0, layout.more - 1) == count - 1)
            for (box in layout.rail + layout.main) {
                check(box.size > 0f && box.x >= box.size / 2 && layout.width - box.x >= box.size / 2)
                check(box.y >= box.size / 2 && layout.body - box.y >= box.size / 2)
                check(abs(layout.divider - box.x) > box.size / 2)
                if (box != layout.main) {
                    check((box.x > layout.divider) == railRight)
                    check(box.size < layout.main.size)
                    for (other in layout.rail) if (box !== other)
                        check(maxOf(abs(box.x - other.x), abs(box.y - other.y)) > box.size)
                }
            }
        }
    }
    check(StageFaceLayout(4, 2, 8, false).rail.groupBy { it.y }.values.map { it.size } == listOf(4, 3))
    check(StageFaceLayout(2, 2, 8, false).more == 5)
    println("PASS: workspace tile icon bounds, title clearance, overflow and rail placement across all 36 sizes")
}
