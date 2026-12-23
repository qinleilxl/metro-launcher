package com.metrostart.launcher

import kotlin.math.abs

fun main() {
    val tilt = TileTilt()
    fun depth(x:Float, y:Float) = with(tilt.matrix) { this[6]*x + this[7]*y + this[8] }
    for (cols in 1..6) for (rows in 1..6) {
        val w = 63 * cols - 7
        val h = 63 * rows - 7
        for (x in -1..1) for (y in -1..1) {
            val dx = x*w*.5f
            val dy = y*h*.5f
            tilt.touch(dx+w*.5f, dy+h*.5f, w,h)
            for (step in 10 downTo 0) {
                tilt.project(w,h,step*.1f)
                check(tilt.matrix.all { it.isFinite() })
                check(depth(-dx,-dy) >= .9999f)
                if (step == 0) {
                    tilt.matrix.forEachIndexed { i, v -> check(abs(v - (if (i%4==0) 1f else 0f))<.0001f) }
                } else if (x == 0 && y == 0) {
                    check(depth(0f,0f)>1f && depth(1f,1f)==depth(-1f,-1f))
                } else check(depth(dx,dy)>depth(-dx,-dy))
            }
        }
    }
    println("PASS: tilt for centre, edges, corners and release across all 36 tile sizes.")
}
