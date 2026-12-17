package com.metrostart.launcher

fun main() {
    for(cols in 1..6)for(rows in 1..6){
        val row=MusicRow.create(cols,rows)
        if(cols==1||cols==2&&rows==1) {
            check(row==null)
            continue
        }
        checkNotNull(row)
        check(row.step>=39f)
        val x=row.center(MusicAction.TOGGLE)
        check(row.hit(-1f,row.y)==null&&row.hit(row.w+1f,row.y)==null)
        check(row.hit(x,-1f)==null&&row.hit(x,row.h)==null)
        // Artwork and title remain launch targets, including a one-row strip.
        if(rows==1)check(row.hit(24f,row.y)==null)
        else check(row.hit(x,24f)==null&&row.hit(x,row.h-7f)==null)
        for(action in MusicAction.entries){
            for(px in listOf(141,309,720,1080,1440)){
                val py=px*row.h/row.w
                for(dx in listOf(-.42f,0f,.42f)){
                    val point=(row.center(action)+dx*row.step)/row.w*px
                    check(row.hit(point*row.w/px,(row.y/row.h*py)*row.h/py)==action)
                }
            }
        }
    }
    println("PASS: all 36 spans, 5 display scales, three buttons and non-control areas.")
}
