package com.metrostart.launcher

import kotlin.math.abs

fun main() {
    fun path(w:Int,h:Int,tw:Int=600,th:Int=300,on:Boolean=true)=PhotoPan(1,w,h,tw,th,on)
    val tall = path(900,1600)
    val wide = path(3000,500)
    check(tall.extraX == 0f && abs(tall.extraY - 2.555556f) < .001f)
    check(wide.extraY == 0f && wide.extraX == 2f)
    check(path(1200,800).extraY > 0f) // A landscape photo can overflow vertically.
    check(path(1200,800,300,600).extraX > 0f)
    for (p in listOf(tall,wide,path(240,13000),path(7200,640,280,800))) {
        check(p.position == 0f && !p.finished && p.duration >= 12000)
        p.sample(0)
        p.sample(999)
        check(p.position == 0f)
        var before = p.position
        for(t in 1000L..p.duration step 20) {
            p.sample(t)
            check(p.position in before..1f)
            before = p.position
            if(t >= p.duration-1000) check(before == 1f)
        }
        p.sample(p.duration)
        check(p.position == 1f && p.finished)
        p.reverse()
        check(p.position == 1f && !p.finished)
        for(t in 0L..p.duration step 1000) p.sample(t+p.duration)
        p.sample(2*p.duration)
        check(p.position == 0f && p.finished)
    }
    check(path(12,240).duration > tall.duration)
    for (p in listOf(path(100,50), path(100,500,on=false))) {
        for(t in 0L..12000 step 500) {
            p.sample(t)
            check(p.nextFrameDelay == -1L && p.position == .5f)
        }
        check(p.finished)
    }
    val still = path(960,900)
    for(t in 0L..6000 step 500) still.sample(t)
    check(abs(still.position-.5f)<.001f)
    still.sample(77000)
    still.pause()
    still.sample(78000)
    check(abs(still.position-.5f)<.001f)
    check(PhotoPan.decodeLimit(500,500,960)==960)
    check(PhotoPan.decodeLimit(4000,1000,1280)==2560)
    check(PhotoPan.decodeLimit(100,50000,1280)==4096)
    println("Photo pan coverage, timing, pause, reverse and sampling OK")
}
