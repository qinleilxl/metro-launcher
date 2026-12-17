package com.metrostart.launcher

import kotlin.math.abs
import kotlin.random.Random

fun main() {
    val original = listOf("center","top","bottom","left","right","back")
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
    for (mask in 1..31) {
        val layout = original.mapIndexed { i,s -> if (i==0 || mask and (1 shl (i-1)) != 0) s else "" }
        var cube = StackCube(layout)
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
}
