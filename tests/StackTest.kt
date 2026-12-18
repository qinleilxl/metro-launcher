package com.metrostart.launcher

import kotlin.math.abs
import kotlin.random.Random

fun main() {
    val original = listOf("center","top","bottom","left","right","back")
    // Every draft shape, including empty positions and releases off the grid.
    for (mask in 0 until (1 shl TileGrid.FACE_COUNT)) {
        val slots = original.mapIndexed { i, id -> if (mask and (1 shl i) == 0) "" else id }
        val undo = slots.toList()
        for (from in -1..slots.size) for (to in -1..slots.size) {
            val moved = TileGrid.moveFace(slots, from, to)
            check(slots == undo)
            if (from !in slots.indices || to !in slots.indices || from == to || slots[from].isBlank()) {
                check(moved == slots)
                continue
            }
            check(moved.sorted() == slots.sorted() && moved[to] == slots[from])
            if (from != 0 || slots[to].isNotBlank()) {
                check(moved[from] == slots[to])
                check(moved.indices.all { it == from || it == to || moved[it] == slots[it] })
                // Dragging back *from* a previously vacant front can promote a
                // neighbor. Undo restores the original snapshot, not a reverse drag.
                if (to != 0 || slots[0].isNotBlank()) check(TileGrid.moveFace(moved, to, from) == slots)
            } else {
                val firstOther = slots.drop(1).firstOrNull(String::isNotBlank)
                check(moved[0] == firstOther.orEmpty())
            }
            if (moved[0].isNotBlank() && moved.count(String::isNotBlank) >= 2) {
                val saved = TileGrid.group("stack:test", "", moved)!!
                check(saved.members == moved && TileGrid.regroup(saved, moved) == saved)
            }
        }
    }
    println("PASS: all 64 face layouts, swaps, vacant slots, front replacement and cancelled drops.")
    val center = StackCube(original)
    val up = Edge.pulled(true,-30f)
    val down = Edge.pulled(true,30f)
    val left = Edge.pulled(false,-30f)
    val right = Edge.pulled(false,30f)
    fun cycle(edge: Edge, sequence: List<String>) {
        var cube = center
        repeat(300) { n ->
            check(cube.next(edge) == sequence[n%4])
            cube = cube.turn(edge)
            check(cube.front == sequence[n%4])
            check(cube.layout == original)
        }
    }
    cycle(up,listOf("bottom","back","top","center"))
    cycle(down,listOf("top","back","bottom","center"))
    cycle(left,listOf("right","back","left","center"))
    cycle(right,listOf("left","back","right","center"))
    val legacy=TileGrid.group("stack:test","",original.dropLast(1))!!.members
    check(legacy==original.dropLast(1)+"")
    check(StackCube(legacy).turn(up).turn(up).front=="top")
    val cross = center.turn(up).turn(left)
    check(cross.front == "right" && cross.turn(right).front == "bottom")
    check(cross.turn(right).turn(down).front == "center")
    val random = Random(37)
    fun StackCube.positions() = listOf(front) + Edge.entries.map { at(it) } + back
    fun swipe(vararg points: Pair<Int, Int>, start: StackCube = center): StackSwipe {
        val gesture = StackSwipe(start, 8f, 32f, 24f)
        for ((x,y) in points) check(gesture.move(x.toFloat(), y.toFloat()))
        return gesture
    }
    // One DOWN, several MOVE events, one UP. Test orientation, not only the
    // visible app: a direct swipe to the final edge may expose the same app.
    for (h in listOf(-1, 1)) for (v in listOf(-1, 1)) {
        val x = h * 80
        val y = v * 60
        val horizontal = Edge.pulled(false, x.toFloat())
        val vertical = Edge.pulled(true, y.toFloat())
        val hv = swipe(x to 0, x to y)
        val vh = swipe(0 to y, x to y)
        check(hv.result().positions() == center.turn(horizontal).turn(vertical).positions())
        check(vh.result().positions() == center.turn(vertical).turn(horizontal).positions())
        check(swipe(x to 0, x to y, 0 to y, 0 to 0).result().positions() ==
            center.turn(horizontal).turn(vertical).turn(horizontal.opposite).turn(vertical.opposite).positions())
        check(swipe(h*12 to 0, h*12 to y).result().positions() == center.turn(vertical).positions())
        check(swipe(0 to v*12, x to v*12).result().positions() == center.turn(horizontal).positions())
        check(swipe(x to 0, x to v*20).result().positions() == center.turn(horizontal).positions())
        check(swipe(x to 0, x to y, x to 0).result().positions() == center.turn(horizontal).positions())
        check(swipe(x to 0, 0 to 0).result() === center)
        val diagonal = StackSwipe(center,8f,32f,24f)
        for (i in 10..250) check(diagonal.move(i*h.toFloat(),i*v.toFloat()))
        check(diagonal.base === center && diagonal.result().front == center.next(vertical))
    }
    val jitter = swipe(40 to 3, 44 to 9, 51 to -1, 78 to 4, 82 to 10)
    check(jitter.base === center && jitter.result().front == "left")
    // The perpendicular motion can start the bend before a second turn is committed.
    val early = swipe(54 to 0, 54 to 11)
    check(early.base.front == "left" && early.edge == down && !early.advance)
    check(early.move(54f, 25f) && early.result().front == "top")
    val horizontalOnly = StackCube(listOf("center","","","left","right",""))
    check(!StackSwipe(horizontalOnly,8f,32f,24f).move(0f,40f))
    val pair = StackCube(listOf("center","","","left","",""))
    check(swipe(60 to 0,60 to 80,start=pair).result().positions() == pair.turn(right).positions())
    println("PASS: single-hold corners in 8 directions, multiple bends, drift, diagonal, pullback and missing axes.")
    for (mask in 1..31) {
        val layout = original.mapIndexed { i,s -> if (i==0 || mask and (1 shl (i-1)) != 0) s else "" }
        var cube = StackCube(layout)
        val gesture = StackSwipe(cube,8f,32f,24f)
        repeat(250) {
            if (gesture.move(random.nextFloat()*260f-130,random.nextFloat()*220f-110)) {
                check(gesture.base.next(gesture.edge).isNotEmpty())
                check(gesture.result().front.isNotEmpty() && gesture.result().positions().sorted()==layout.sorted())
            }
        }
        repeat(400) {
            val edge = Edge.entries.random(random)
            val count = 1 + listOf(cube.at(edge),cube.at(edge.opposite),cube.back).count(String::isNotBlank)
            val before = cube.positions()
            val next = cube.turn(edge)
            check((cube.next(edge).isEmpty()) == (count==1))
            check(next.front == cube.next(edge).ifEmpty { cube.front })
            check(next.positions().sorted() == layout.sorted())
            check(next.turn(edge.opposite).positions() == before)
            var loop = cube
            repeat(count) { loop = loop.turn(edge) }
            check(loop.positions() == before && loop.front.isNotBlank())
            cube = next
        }
    }
    val p = CubeProjection()
    for (edge in Edge.entries) for (width in 1..6) for (height in 1..6) {
        val w = width*63f-7f
        val h = height*63f-7f
        var last = if (edge.leading) 0f else 1f
        for (n in 0..100) {
            p.project(w,h,edge,n/100f)
            val a=p.first
            val b=p.second
            for (quad in listOf(a,b)) for (i in 0..3) {
                check(quad[2*i] in 0f..w && quad[2*i+1] in 0f..h)
            }
            if (edge.vertical) {
                check(a[4]==b[2] && a[5]==b[3] && a[6]==b[0] && a[7]==b[1])
            } else check(a[2]==b[0] && a[3]==b[1] && a[4]==b[6] && a[5]==b[7])
            val seam = if (edge.vertical) a[5]/h else a[4]/w
            check(if (edge.leading) seam >= last else seam <= last)
            last = seam
            if (n==50) check(abs(seam-.5f)<.00001f && a[0]+a[1]>0f && p.firstShade < p.secondShade)
            if (n==0 || n==100) {
                val full = if (edge.leading == (n==100)) a else b
                check(full.indices.all { abs(full[it]-p.source[it]) < .001f })
            }
        }
    }
    println("PASS: finger/edge mapping, axis cycles, sparse masks, reversals, shared hinges on 36 tile shapes.")

    val bend = CubeProjection()
    fun matches(a: FloatArray, b: FloatArray) = a.indices.all { abs(a[it] - b[it]) < .001f }
    fun shared(a: FloatArray, b: FloatArray) = (0..3).count { i ->
        (0..3).any { j -> a[2*i] == b[2*j] && a[2*i+1] == b[2*j+1] }
    }
    for (h in listOf(left, right)) for (v in listOf(up, down)) {
        for (w in listOf(56f,119f,371f)) for (height in listOf(56f,119f,371f)) {
            for (edge in listOf(h,v)) for (i in 0..100) {
                val t = i / 100f
                p.project(w, height, edge, t)
                bend.corner(w, height, h, if(edge.vertical) 0f else t, v, if(edge.vertical) t else 0f)
                check(matches(bend.center, if(edge.leading) p.second else p.first))
                val side = if (edge.vertical) bend.second else bend.first
                if (i == 0) {
                    // At rest either side can be edge-on or hidden behind the front.
                    check((side[2]-side[0])*(side[7]-side[1]) <= (side[3]-side[1])*(side[6]-side[0]))
                } else check(matches(side, if(edge.leading) p.first else p.second)) { "$edge $w x $height, $t" }
                check(abs(bend.centerShade - (if(edge.leading) p.secondShade else p.firstShade)) <= 1)
            }
            for (i in 1..49) {
                val t = i / 50f
                bend.corner(w, height, h, .76f*(1f-t), v, .58f*t)
                for (q in listOf(bend.center,bend.first,bend.second)) for (j in 0..3) {
                    check(q[j*2] in 0f..w && q[j*2+1] in 0f..height)
                }
                check(shared(bend.center,bend.first) == 2 && shared(bend.center,bend.second) == 2)
                check(shared(bend.first,bend.second) == 2)
            }
        }
    }
    println("PASS: three faces share all edges through bends and match both single-axis endpoints.")
}
