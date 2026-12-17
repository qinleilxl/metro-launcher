package com.metrostart.launcher

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private fun corner(x: Int, y: Int) = TileWave.Corner(x, y)

fun main() {
    // A sparse, manually rearranged viewport. Each tile supplies its top-left cell.
    val positions = listOf(corner(4, 20), corner(0, 22), corner(0, 20), corner(2, 20), corner(4, 24))
    val entry = TileWave.plan(positions, false)
    check(entry.map { it.index } == listOf(2, 1, 3, 0, 4))
    check(entry.map { it.delay } == listOf(0L, 32L, 32L, 64L, 128L))
    val exit = TileWave.plan(positions, true)
    check(exit.map { it.delay } == listOf(0L, 20L, 20L, 40L, 80L))
    check(exit[1].progress(20f) == 0f && exit[1].progress(105f) == .5f)
    for (leaving in listOf(false, true)) {
        val stagger = TileWave.plan(positions, leaving)
        // Scrolling the layout or changing insertion order cannot change the wave.
        check(TileWave.plan(positions.map { it.copy(row = it.row - 20) }, leaving) == stagger)
        val reversed = TileWave.plan(positions.reversed(), leaving)
        check(reversed.associate { positions[positions.lastIndex - it.index] to it.delay } ==
            stagger.associate { positions[it.index] to it.delay })
        val tied = listOf(corner(2, 5), corner(0, 7), corner(4, 3))
        check(TileWave.plan(tied, leaving).all { it.delay == 0L })
        val vertical = listOf(corner(4, 9), corner(4, 8), corner(4, 11))
        val horizontal = listOf(corner(1, 9), corner(0, 9), corner(3, 9))
        check(TileWave.plan(vertical, leaving) == TileWave.plan(horizontal, leaving))
        for (count in 0..96) {
            val tiles = List(count) { corner(it % 6, it / 6) }
            val turns = TileWave.plan(tiles, leaving)
            check(turns.map { it.index }.sorted() == tiles.indices.toList())
            if (count == 0) continue
            val maxDelay = if (leaving) 95L else 160L
            val step = if (leaving) 10L else 16L
            val duration = if (leaving) 170L else 390L
            check(turns.first().delay == 0L)
            check(turns.last().delay == minOf(maxDelay, step * tiles.maxOf { it.column + it.row }))
            check(turns.all { it.duration == duration })
            val groups = turns.groupBy { tiles[it.index].column + tiles[it.index].row }
            check(groups.values.all { group -> group.all { it.delay == group.first().delay } })
            val gaps = groups.values.map { it.first().delay }.zipWithNext { a,b -> b-a }
            if (gaps.isNotEmpty()) check(gaps.min() > 0 && gaps.max() - gaps.min() <= 1)
        }
    }

    // The waiting pose cannot spend the main flip behind the outgoing window.
    check(TileWave.PREVIEW_LIMIT in 0f..0.3f)
    check(TileWave.returnAlpha(0f) == 0f && TileWave.returnAlpha(1f) == 1f)
    check(TileWave.returnAlpha(TileWave.PREVIEW_LIMIT) in .4f.. .5f)
    for (n in 0..100) {
        val pose = TileWave.PREVIEW_LIMIT * n / 100f
        check(TileWave.returnFace(pose, 0f) == pose)
        check(abs(TileWave.returnFace(pose, 1f) - 1f) < .00001f)
        var previous = pose
        for (step in 1..100) {
            val f = TileWave.returnFace(pose, step / 100f)
            check(f >= previous && f <= 1f)
            check(TileWave.returnAlpha(f) >= TileWave.returnAlpha(previous) - 0.00001f)
            previous = f
        }
    }

    // Independently rotate and project 3D points with the CSS camera at the grid center.
    for (panel in listOf(390,720,1080,1440)) for (span in 1..6) for (col in 0..6-span) {
        val width = (panel-40f) * span/6
        val left = 20 + (col * (panel-40)/6)
        val cy = panel * .83f
        val top = panel / 3
        val projection = TileWave.Projection(panel,cy,left,top)
        for (step in 0..20) {
            val t = step / 20f
            projection.setFace(t)
            val m = projection.matrix
            val angle = Math.toRadians(-80.0 * (1.0-t))
            for (x in listOf(0f, width)) for (y in listOf(0f, 126f)) {
                val z = -sin(angle) * x
                val d = 850.0 * panel / 390
                val projectedX = panel*.5 + (left + x*cos(angle) - panel*.5) * d/(d-z)
                val projectedY = cy + (top + y - cy) * d/(d-z)
                val denominator = m[6]*x + m[7]*y + m[8]
                check(denominator > .5f)
                val actualX = left + (m[0]*x + m[1]*y + m[2])/denominator
                val actualY = top + (m[3]*x + m[4]*y + m[5])/denominator
                check(abs(actualX-projectedX)<.001 && abs(actualY-projectedY)<.001)
                if (x==0f || t==1f) check(actualX==left+x && actualY==top+y)
            }
        }
    }
    println("PASS: top-left to bottom-right delays in both directions, sparse and scrolled grids, bounded preview, continuous return, left hinge, projection and rest.")
}
