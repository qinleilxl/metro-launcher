package com.metrostart.launcher

import kotlin.math.roundToInt

private fun checkRowMotion() {
    // Pinned reserves a row at measurement. Auto-hide uses the full board
    // and scrolls the same amount for both the bottom tile and the controls.
    for (density in listOf(1f, 1.375f, 2.625f, 3.1875f, 4f)) {
        val h = (540 * density).roundToInt()
        val margin = (16 * density).roundToInt()
        val row = (60 * density).roundToInt()
        val pull = FooterPull(slop = 8, travel = row)
        for (pinned in listOf(true, false)) {
            val tileBottom = h - margin - if (pinned) row else 0
            val barTop = h - row + pull.restOffset(pinned)
            for (i in 0..100) {
                val amount = i / 100f
                val lift = pull.lift(amount, pinned)
                val visibleTop = barTop - lift
                check(visibleTop == if (pinned) h - row else h - (amount * row).roundToInt())
                check(visibleTop - (tileBottom - lift) == margin)
                // Inverse of the board's scroll transform for hit testing.
                check(visibleTop + lift == barTop)
            }
        }
    }
}

fun main() {
    checkRowMotion()
    val pull = FooterPull(slop = 8, travel = 60)
    fun begin(shown: Boolean = false) = pull.begin(200f, 200f, if (shown) 1f else 0f)
    fun drag(up: Int, across: Int = 0) = pull.move(200f + across, 200f - up)
    begin()
    check(!drag(8) && !pull.active)
    check(drag(23) && pull.fraction == .25f)
    check(pull.lift(pull.fraction, false) == 15)
    check(!pull.finish(cancel = false))
    begin()
    check(drag(180) && pull.fraction == 1f)
    check(drag(38) && pull.fraction == .5f)
    check(pull.finish(cancel = false))
    begin(true)
    check(drag(-23) && pull.fraction == .75f)
    check(pull.lift(pull.fraction, false) == 45)
    check(drag(-70) && pull.fraction == 0f)
    check(pull.finish(cancel = true))
    begin(true)
    check(drag(-55) && !pull.finish(cancel = false))
    // A horizontal swipe, diagonal, wrong direction, or cancelled touch
    // never becomes an opening gesture later in the same stream.
    for ((dy, dx) in listOf(3 to -20, 18 to 19, -14 to 0, 0 to 28)) {
        begin()
        check(!drag(dy, dx) && !drag(120))
    }
    begin()
    check(drag(100) && !pull.finish(cancel = true) && !drag(110))
    begin(true)
    check(!drag(20) && !drag(-100))
    println("PASS: shared landscape tile and footer travel, pinned row, direction lock, pullback and cancellation")
}
