package com.metrostart.launcher

import kotlin.random.Random

fun main() {
    check(contactInitial("  陈杰") == "陈")
    check(contactInitial("alice") == "A")
    check(contactInitial("𠮷田") == "𠮷")
    check(contactInitial(null) == null && contactInitial(" ") == null)
    check(contactInitial("+86 1234") == null && contactInitial("13812345678") == null)

    check(MAX_PEOPLE==200)
    check(PeopleGrid(2,2,"normal").slots==9)
    check(PeopleGrid(2,2,"circles").slots==9)
    check(PeopleGrid(4,2,"normal").slots==18)
    check(PeopleGrid(2,2,"sparse").slots==4)
    check(PeopleGrid(2,2,"dense").slots==16)
    val single=PeopleGrid(1,1,"normal",Random(22))
    single.bind(1,11)
    repeat(30){single.advance(); check(single.index(0)==0)}
    for (photos in listOf(0, MAX_PEOPLE)) {
        single.bind(photos, MAX_PEOPLE - photos)
        repeat(MAX_PEOPLE) { i ->
            check(single.index(0)==i)
            single.advance()
        }
        check(single.index(0)==0)
    }
    val empty=PeopleGrid(2,2,"normal",Random(71))
    empty.bind(0,0)
    for (i in 0 until empty.slots) {
        if (i >= empty.cols) check(empty.tone(i) != empty.tone(i - empty.cols))
        if (i % empty.cols > 0) check(empty.tone(i) != empty.tone(i - 1))
    }
    var last = -1
    val flipped = mutableSetOf<Int>()
    repeat(300) {
        empty.advance()
        val i=(0..8).single { empty.changed(it) }
        check(i != last && empty.index(i)==-1 && empty.tone(i,true)!=empty.tone(i))
        last=i
        flipped.add(i)
    }
    check(flipped.size==9)

    var merges = 0
    for ((width,height) in listOf(1 to 2,2 to 2,4 to 2,2 to 4,6 to 6)) {
        for (layout in listOf("normal","dense","circles","sparse")) {
            val grid=PeopleGrid(width,height,layout,Random(23))
            for ((photos,letters) in listOf(1 to 0,1 to 11,0 to 12,6 to 0,12 to 0,3 to 9,
                MAX_PEOPLE to 0, 3 to MAX_PEOPLE - 3, 0 to 0)) {
                grid.bind(photos,letters)
                if (photos>0) check((0 until grid.slots).any {grid.index(it)==0})
                var sinceSplit=-50
                var sinceMerge=-50
                repeat(300) { step ->
                    val before=IntArray(grid.slots){grid.index(it)}
                    val tones=IntArray(grid.slots){grid.tone(it)}
                    grid.advance()
                    val active=mutableSetOf<Int>()
                    for (i in 0 until grid.slots) {
                        check(grid.index(i,true)==before[i] && grid.tone(i,true)==tones[i])
                        val value=grid.index(i)
                        check(value in -1 until photos+letters)
                        if(value>=0)check(active.add(value))
                        check(grid.tone(i) in 0..3)
                    }
                    if (layout!="sparse") check(grid.index(grid.slots-grid.cols)==-1)
                    if (grid.oldMerged!=grid.merged) {
                        check(layout=="normal" || layout=="dense")
                        check(grid.cols>=3 && grid.rows>=3)
                        if(grid.merged>=0){
                            check(step-sinceSplit>=8)
                            check(grid.index(grid.merged) in 0 until photos)
                            check(!grid.inBlock(grid.slots-grid.cols,grid.merged))
                            sinceMerge=step
                            if(photos==1)merges++
                        }else{
                            check(step-sinceMerge==5)
                            sinceSplit=step
                        }
                    }else check((0 until grid.slots).count{grid.changed(it)} <= 1)
                }
            }
        }
    }
    check(merges>0)
    println("PeopleGrid: initial privacy, single-cell changes, reserved label, merge, split and cooldown passed")
}
