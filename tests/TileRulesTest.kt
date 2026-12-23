package com.metrostart.launcher

fun main(){
    checkProfiles()
    for (cols in 1..6) for (rows in 1..6) {
        val size = TileGrid.sizeCode(cols,rows)
        val allowed = cols >= 2 && rows >= 2
        check(Tile("app",size).canPreview == allowed)
        check(Tile("stack:1",size).canPreview == allowed)
        check(!Tile("folder:1",size).canPreview && !Tile("widget:1",size).canPreview)
    }
    println("PASS: notification preview eligibility for all 36 tile sizes.")
    val aliases=mapOf("camera" to "app.cam","mail" to "app.mail","clock" to "app.clock")
    val key:(String)->String={ aliases[it]?:it.substringBefore('/') }
    val rules=TileRules(key)
    val clock="app.clock/.Main"
    val camera="app.cam/.Shoot"
    val otherCamera="app.cam/.Night"
    val mail="app.mail/.Inbox"
    val top=TileGrid.group("stack:top","",listOf("music",clock,camera,"",""),Tile("music","w",1,1))!!
    val folder=TileGrid.group("folder:later","工具",listOf(clock,mail,"maps"),Tile("mail","m",0,5))!!
    val saved=listOf(Tile("clock","s",0,0),Tile("camera","s",1,0),Tile("mail","s",2,0),
        Tile("widget:4","s",3,0),Tile("widget:5","s",4,0),top,folder)
    val clean=rules.unique(saved)
    check(clean==listOf(saved[3],saved[4],top,folder.copy(members=listOf(mail,"maps"))))
    check(rules.unique(clean)==clean)
    check(rules.owner(clean,otherCamera)==top && rules.owner(clean,"clock")==top)
    check(rules.owner(clean,"mail")?.id==folder.id)
    val ids=rules.faceIds(clean)
    check(ids[key(otherCamera)]==camera && ids[key("mail")]==mail && ids[key("clock")]==clock)
    check("widget:4" !in ids && "" !in ids && ids.size==5)
    check(rules.additions(clean,listOf(clock,"clock",camera,"camera",otherCamera,mail,"new/.A","new/.B","sms"))==listOf("new/.A","sms"))
    val moved=rules.unique(saved,folder.id)
    check(moved.last()==folder && moved.first{it.stack}.members==listOf("music","",camera,"","",""))
    val updated=TileGrid.group("folder:later","工具",listOf("music",mail,"maps"),folder)!!
    val result=rules.unique(clean.dropLast(1)+updated,updated.id)
    check(result.first{it.stack}.members==listOf(clock,"",camera,"","",""))
    val expanded=rules.unique(TileGrid.split(clean,top))
    check(expanded.count{it.id==clock}==1 && expanded.none{ it.id=="clock" })
    check(rules.unique(listOf(Tile("camera"),Tile(otherCamera))).map{it.id}==listOf("camera"))
    val legacy=TileGrid.group("stack:old","",listOf("note","clock","battery","weather","theme"),legacy=true)!!
    val restored=rules.unique(listOf(legacy,Tile("note")))
    check(restored.size==5 && restored.all{it.simple})
    for (id in listOf("weather","note","battery","theme","widget:3","stack:a","folder:b")){
        check(!Tile(id).appTile)
        if (!Tile(id).folder) check(!Tile(id).accepts(Tile(clock)))
        check(!Tile(clock).accepts(Tile(id)) && !folder.accepts(Tile(id)))
        check(TileGrid.group("folder:a","",listOf(id,"clock","camera"))==null)
    }
    val six=TileGrid.group("stack:all","All",listOf("drive","maps","search","calendar","web","camera"),Tile("drive","3x4",2,6))!!
    val original=six.members.toList()
    // Every subset with at least two apps. Removing the visible face must remove
    // its saved identity, even after a turn. All remaining positions stay put
    // except for the single promotion needed if the front becomes empty.
    var cases=0
    for(mask in 1..31) {
        val members=original.mapIndexed { i, id -> if (i==0 || mask and (1 shl (i-1)) != 0) id else "" }
        val before=six.copy(members=members)
        val apps=members.filter(String::isNotEmpty)
        for(app in apps){
            val result=TileGrid.removeFace(before,app)!!
            check(result.x==before.x && result.y==before.y && result.size==before.size)
            check(before.members==members && !result.includes(app))
            check(rules.owner(listOf(result),app)==null)
            val left=apps-app
            if(left.size==1) {
                check(result==Tile(left.first(),"3x4",2,6))
            } else {
                check(result.stack && result.id==before.id && result.members[0]==left.first())
                check(result.members.filter(String::isNotBlank).toSet()==left.toSet())
                for(id in left.drop(1))check(result.members.indexOf(id)==members.indexOf(id))
            }
            check(rules.unique(listOf(result))==listOf(result))
            cases++
        }
        val cube=StackCube(members).turn(Edge.BOTTOM).turn(Edge.LEFT)
        check(!TileGrid.removeFace(before,cube.front)!!.includes(cube.front))
    }
    check(six.members==original && TileGrid.removeFace(six,"")==null)
    check(TileGrid.removeFace(folder,clock)==null && TileGrid.removeFace(six,"missing")==null)
    check(TileGrid.regroup(six,List(6){""})==null)
    check(TileGrid.regroup(six,listOf("","maps","","","","maps"))==null)
    check(TileGrid.regroup(six,listOf("","","","","","camera"))==Tile("camera","3x4",2,6))
    println("PASS: $cases stack removals, current face, promotion, singleton and invalid input.")
    val rng=kotlin.random.Random(38)
    repeat(800){
        val rows=(saved+listOf(Tile("music"),Tile(otherCamera),Tile(mail),Tile("weather"))).shuffled(rng)
        val layout=rules.unique(rows)
        val keys=layout.flatMap{if(it.stack||it.folder)it.members else listOf(it.id)}
            .filter{it.isNotBlank()}.map(key)
        check(keys.size==keys.distinct().size)
        check(layout.all{!it.stack || it.members.size==6&&it.members.first().isNotEmpty()})
        check(rules.unique(layout)==layout)
    }
    println("PASS: unique nested apps, aliases, cross-group moves, legacy tools, widgets and 800 shuffled migrations.")
}

private fun checkProfiles() {
    val clock = "app.clock/.Main"
    val second = AppInstance.id(clock, 10L)
    val alias = AppInstance.id("app.clock/.SecondEntry", 10L)
    val recreated = AppInstance.id(clock, 11L)
    check(AppInstance.id(clock, null) == clock)
    check(AppInstance.secondary(second) && !AppInstance.secondary(clock))
    check(AppInstance.packageKey(second, null) == AppInstance.packageKey(second, "app.clock"))
    val rules = TileRules { AppInstance.packageKey(it, if (it == "clock") "app.clock" else null) }
    val home = TileGrid.normalize(listOf(Tile("clock"), Tile(second)))
    check(rules.unique(home + Tile(clock) + Tile(alias)) == home)
    check(rules.additions(listOf(Tile("clock")), listOf(clock, second, alias)) == listOf(second))
    check(rules.owner(home, alias) == home[1] && rules.owner(home, recreated) == null)
    for (kind in listOf("stack", "folder")) {
        val members = if (kind == "stack") listOf(clock, "", second, "", "", "") else listOf(clock, second)
        val pair = TileGrid.group("$kind:pair", "时钟", members, home[0])!!
        check(rules.unique(home + pair) == listOf(pair))
        check(rules.owner(listOf(pair), alias) == pair)
        check(rules.unique(TileGrid.split(listOf(pair), pair)).map { it.id }.toSet() == setOf(clock, second))
    }
    println("PASS: profile copies, personal aliases, independent launcher IDs and grouping.")
}
