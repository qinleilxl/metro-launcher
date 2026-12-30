package com.metrostart.launcher

import kotlin.math.abs
import kotlin.math.roundToInt

// Synthetic host windows, not claims of coverage on a particular OEM ROM.
// Includes narrow and square covers, wide/near-square inner displays, tablet,
// the 600dp boundary, and a large user-selected display size on a wide phone.
private val profiles = listOf(
    Triple(904, 2316, 420), Triple(1080, 2092, 420), Triple(1080, 1080, 440),
    Triple(1260, 2800, 560), Triple(1320, 2120, 510), Triple(1800, 2400, 440),
    Triple(2208, 1840, 420), Triple(2480, 2248, 480), Triple(2248, 2248, 520),
    Triple(2560, 1600, 360), Triple(2960, 1848, 320), Triple(1920, 1080, 280),
    Triple(1799, 2400, 480), Triple(1800, 2400, 480), Triple(1801, 2400, 480)
)

private fun verifyApp(geometry: SplitGeometry, dpi: Int, ime: Int) {
    val panel = geometry.panes.single()
    val height = panel.height
    val density = dpi / 160f
    val normal = geometry.screen.buffer(dpi, WindowSizing.STAGE_PIXELS / WindowSizing.MAX_WINDOWS)
    val fit = WindowSizing.stageInput(geometry.boardTop, height, ime, density)
    val available = geometry.viewportHeight - ime
    check(fit.pan in 0..minOf(ime, geometry.boardTop))
    check(fit.height == height + fit.pan - ime)
    check(fit.height >= minOf(height, available, (density * 180).roundToInt()))
    if (height - ime >= density * 180 || ime == 0) check(fit.pan == 0)
    val visible = WindowResize.stageSize(panel.width, height, height - fit.height, normal)
    check(visible.width == normal.width && visible.dpi == normal.dpi)
    check(visible.height in 1..normal.height)
    if (ime == 0) check(visible == normal)

    if (normal.width <= normal.height) return
    val natural = height.toDouble() * normal.height / normal.width
    val portrait = WindowSizing.stageInput(geometry.boardTop, height, ime, density,
        kotlin.math.ceil(natural).toInt())
    val rotated = WindowResize.rotatedStageSize(height, height - portrait.height, normal)
    check(rotated.width in (normal.height + 1)..normal.width)
    check(rotated.height == normal.height && rotated.dpi == normal.dpi)
    val scale = WindowResize.scale(panel.width, portrait.height, rotated.width, rotated.height, true)
    val projection = WindowResize.Projection(rotated.width, rotated.height)
    val projectedWidth = scale * rotated.height * projection.scale
    check(abs(projectedWidth - minOf(natural, available.toDouble())) < 4.0)
    // Bottom editor, margin and opposite corner after the host's inverse transform.
    val x = projection.left + rotated.height * projection.scale * .08f
    val y = projection.top + rotated.width * projection.scale * .96f
    check(projection.contains(x, y))
    check(abs((y - projection.top) / projection.scale - rotated.width * .96f) < .01f)
    check(!projection.contains(projection.left - 1, y))
    check(!projection.contains(x, projection.top + rotated.width * projection.scale))
}

fun main() {
    check((0..3).filter(WindowResize::swappedAxes) == listOf(1, 3))
    // Don't infer an inner display from the shape of a split-screen app,
    // the square external display, or a rotated 16:9 / 21:9 phone.
    for (hinge in listOf(false, true)) {
        check(!WindowSizing.compactWide(1080, 1080, 3f, hinge, false))
        check(!WindowSizing.compactWide(1920, 1080, 2.5f, hinge, false))
        check(!WindowSizing.compactWide(1080, 2520, 2.5f, hinge, false))
        check(!WindowSizing.compactWide(2120, 1320, 3.1875f, hinge, true))
        for ((w, h) in listOf(2120 to 1320, 1320 to 2120)) {
            val density = 510 / 160f
            val compact = WindowSizing.compactWide(w, h, density, hinge, false)
            val home = checkNotNull(BoardFormat.window(w, h, density, 0, 168, compact))
            check(compact && home.allowRotation(414, false) && !home.tablet)
            check(home.horizontal == (w > h) && home.lanes == 6)
            val layout = WindowSizing.pattern(w, h, density, SplitPattern.FOUR, compact)
            check(layout == if (w > h) SplitPattern.LEFT_RIGHT else SplitPattern.TOP_BOTTOM)
            check(WindowSizing.pattern(w, h, density, SplitPattern.TOP_BOTTOM, compact) == SplitPattern.TOP_BOTTOM)
            if (w > h) for (pinned in listOf(false, true)) {
                val metrics = home.metrics(w, h - 168, density, pinned)
                val extra = if (pinned) (60 * density).roundToInt() else 0
                check(metrics.margin * 2 + metrics.extent(0, 6) + extra == h - 168)
                check(metrics.extent(0, 1) >= density * 44)
            }
        }
    }
    check(WindowSizing.compactWide(2000, 1200, 3f, true, false))
    check(!WindowSizing.compactWide(2000, 1200, 3f, false, false))
    var cases = 0
    for ((a, b, dpi) in profiles) for ((w, h) in listOf(a to b, b to a)) {
        val density = dpi / 160f
        fun dp(value: Int) = (density * value).roundToInt()
        for ((x, y) in listOf(0 to dp(24), 0 to dp(84), dp(52) to dp(40), dp(36) to dp(92))) {
            val desktop = checkNotNull(BoardFormat.window(w, h, density, x, y))
            val pattern = WindowSizing.pattern(w, h, density, SplitPattern.FOUR)
            check(desktop.tablet == (pattern == SplitPattern.FOUR))
            check(desktop.horizontal == (desktop.tablet && w > h))
            val left = SplitGeometry(SplitPattern.STAGE, w - x, h - y, density)
            val right = SplitGeometry(SplitPattern.STAGE, w - x, h - y, density, railOnRight = true)
            check(left.boardTop == right.boardTop && left.panes.single().width == right.panes.single().width)
            check(left.preview(0).width == right.preview(0).width)
            check(right.preview(2).bottom <= right.height && right.preview(0).right == right.width)
            check(left.preview(0).left == 0 && left.panes.single().right == left.width)
            for (space in listOf(60, 100, 140, 180, 240, 360, 960)) {
                val ime = (left.viewportHeight - dp(space)).coerceAtLeast(0)
                val strip = StageStripLayout.fit(left.width, left.viewportHeight, ime, density)
                check(strip.open <= left.viewportHeight - ime && strip.row > 0)
                check(strip.closed == left.stripHeight)
                verifyApp(left, dpi, ime)
                verifyApp(right, dpi, ime)
                cases += 2
            }
        }
    }
    println("PASS: $cases stage/keyboard combinations across density, bars, cutouts, rotation and rail placement.")
}
