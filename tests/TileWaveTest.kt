package com.metrostart.launcher

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private fun cell(x: Int, y: Int) = TileWave.Cell(x, y)

private fun order() {
    val positions = listOf(cell(4,20),cell(0,22),cell(0,20),cell(2,20),cell(4,24))
    val entry = TileWave.plan(positions, false)
    check(entry.map { it.index } == listOf(4,1,2,3,0))
    check(entry.map { it.delay } == listOf(0L,12L,48L,60L,72L))
    val exit = TileWave.plan(positions, true)
    check(exit.map { it.index } == listOf(4,1,0,3,2))
    check(exit.map { it.delay } == listOf(0L,40L,48L,56L,64L))
    check(TileWave.plan(positions, false, 2) == entry)
    check(TileWave.plan(positions, true, 90) == exit)
    check(TileWave.plan(listOf(cell(1,2)),true,0).single().delay == 0L)

    for (leaving in listOf(false,true)) {
        val stagger = TileWave.plan(positions, leaving)
        check(TileWave.plan(positions.map { it.copy(row = it.row - 20) }, leaving) == stagger)
        val reversed = TileWave.plan(positions.reversed(), leaving)
        check(reversed.associate { positions[positions.lastIndex - it.index] to it.delay } ==
            stagger.associate { positions[it.index] to it.delay })
        val tied = listOf(cell(0,5),cell(3,if (leaving) 4 else 6))
        check(TileWave.plan(tied,leaving).all { it.delay == 0L })
        // The lower center of a tall widget leads its short neighbor.
        val mixed = listOf(cell(2,0), TileWave.Cell(0,0,2,4))
        check(TileWave.plan(mixed,leaving).first().index == 1)
        for (count in 0..96) {
            val cells = List(count) { cell(it % 6, it / 6) }
            val turns = TileWave.plan(cells, leaving)
            check(turns.map { it.index }.sorted() == cells.indices.toList())
            if (count == 0) continue
            check(turns.first().delay == 0L)
            check(turns.last().delay <= if (leaving) 116L else 136L)
            check(turns.all { it.duration == if (leaving) 164L else 268L })
            check(turns.zipWithNext().all { (a,b) -> a.delay <= b.delay })
            val groups = turns.groupBy { cells[it.index].rank(leaving) }
            check(groups.values.all { group -> group.all { it.delay == group.first().delay } })
            for (clicked in listOf(0, count/2, count-1)) {
                val wave = TileWave.plan(cells,true,clicked)
                val selected = wave.single { it.selected }
                check(selected == wave.last() && selected.index == clicked)
                check(wave.dropLast(1).all { it.delay + it.duration < selected.delay })
                check(selected.delay + selected.duration <= 400L)
                check(selected.progress(selected.delay.toFloat()) == 0f)
                check(selected.progress(selected.delay + selected.duration / 2f) == .5f)
                check(selected.progress((selected.delay + selected.duration).toFloat()) == 1f)
            }
        }
    }
}

private fun projection() {
    // Rotate independent 3D points. Both horizontal edges move, including
    // the one that used to be fixed to the tile's left border.
    for (panel in listOf(390,720,1080,1440,2048)) for (span in 1..6) for (col in 0..6-span) {
        val width = (panel-40) * span/6
        val left = 20 + col * (panel-40)/6
        val cy = panel * .83f
        val top = panel / 3
        val projection = TileWave.Projection(panel,cy,left,top,width)
        for (step in 0..40) {
            val t = step / 40f
            projection.setFace(t)
            val m = projection.matrix
            val angle = Math.toRadians(68.0 * (1.0-t))
            val hinge = -.26 * panel
            for (x in listOf(0f, width*.5f, width.toFloat())) for (y in listOf(0f,126f,970f)) {
                val z = sin(angle) * (x-width*.5)
                val d = 4.6 * panel
                val worldX = hinge + (left + x - hinge) * cos(angle)
                val projectedX = panel*.5 + (worldX - panel*.5) * d/(d-z)
                val projectedY = cy + (top + y - cy) * d/(d-z)
                val denominator = m[6]*x + m[7]*y + m[8]
                check(denominator > .75f)
                val actualX = left + (m[0]*x + m[1]*y + m[2])/denominator
                val actualY = top + (m[3]*x + m[4]*y + m[5])/denominator
                check(abs(actualX-projectedX)<.001 && abs(actualY-projectedY)<.001)
                if (t==.5f) check(actualX < left+x)
                if (t==1f) check(actualX==left+x && actualY==top+y)
            }
        }
    }
}

private fun variants() {
    val cells = listOf(cell(4, 8), cell(0, 6), cell(2, 7))
    val flip = TileWave.plan(cells, true, 1, TileWave.Style.FLIP)
    check(flip.single { it.selected }.index == 1)
    check(flip.filterNot { it.selected }.all { it.delay == 0L && it.duration < flip[1].duration })
    // A disappearing package cannot leave the whole grid blank.
    check(TileWave.plan(cells, true, -1, TileWave.Style.FLIP) == TileWave.plan(cells, true))
    for (style in listOf(TileWave.Style.ZOOM, TileWave.Style.FADE)) {
        val turns = TileWave.plan(cells, true, 1, style)
        check(turns.map { it.duration }.distinct().size == 1)
        check(turns.all { it.delay == 0L && !it.selected })
    }
    for (style in listOf(TileWave.Style.ZOOM, TileWave.Style.FLIP))
        check(TileWave.plan(cells, false, 1, style) == TileWave.plan(cells, false))
    val reduced = TileWave.plan(cells, false, style = TileWave.Style.FADE)
    check(reduced.all { it.duration < 170L && it.delay == 0L })

    val p = TileWave.Projection(1080, 200f, 150, 50, 340)
    for (frame in 0..30) {
        val f = frame / 30f
        p.setFlip(f, 100f)
        val a = p.matrix
        val z = a[6] * 170f + a[8]
        check(abs((a[0]*170f + a[2]) / z - 170f) < .001f)
        check(abs((a[3]*170f + a[4]*100f + a[5]) / z - 100f) < .001f)
        check(a[8] > .9f && a[6] * 340f + a[8] > .9f)
    }
    p.matrix.forEachIndexed { i, value -> check(value == if (i % 4 == 0) 1f else 0f) }
}

private fun speeds() {
    for (system in listOf(.5f, 1f, 2f, 5f, 10f)) {
        check(TileWave.duration(400, system, true, 200, 100) == 400L)
        check(TileWave.duration(400, system, true, 200, 200) == 200L)
        check(TileWave.duration(400, system, false, 50, 100) * system == 800f)
        check(TileWave.duration(400, system, false, 200, 100, false) == 200L)
        check(TileWave.duration(400, system, true, 200, 100, false) == (400 * system).toLong())
    }
    check(TileWave.duration(400, 0f, false, 50, 100) == 0L)
}

fun main() {
    order()
    projection()
    variants()
    speeds()
    check(TileWave.PREVIEW_LIMIT_MS < TileWave.plan(listOf(cell(0,0)),false).single().duration*.3f)
    check(TileWave.opacity(0f)==0f && TileWave.opacity(1f)==1f)
    for (n in 1..100) {
        val alpha=TileWave.opacity(n/100f)
        check(alpha in 0f..1f && alpha >= TileWave.opacity((n-1)/100f))
    }
    println("PASS: 3D projection, selected card flip, zoom, fade, bottom-up return and system/manual speed.")
}
