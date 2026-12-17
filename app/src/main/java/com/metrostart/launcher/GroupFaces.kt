package com.metrostart.launcher

import android.graphics.*
import android.text.TextPaint
import android.text.TextUtils
import android.view.*
import android.widget.*
import java.util.UUID
import kotlin.math.roundToInt

internal fun HomeActivity.tileColor(base:Int):Int {
    val trans=when {
        !wallVisible -> 0
        board.cutout!=null -> prefs.getInt("cutTrans",100)
        else -> prefs.getInt("transparency",18)
    }
    return (base and 0xffffff) or ((255*(100-trans.coerceIn(0,100))/100) shl 24)
}

internal class FolderFace(private val home:HomeActivity,private val tile:Tile):View(home) {
    private val icons=tile.members.take(9).map(home.catalog::tileIcon)
    private val ink=TextPaint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.WHITE}
    private val packages=tile.members.mapNotNull{home.catalog.find(it)?.statusKey}.distinct()
    init {contentDescription="${tile.title}，文件夹，${tile.members.size} 个应用"}
    override fun onDraw(c:Canvas) {
        c.drawColor(home.tileColor(home.accent))
        val tiny=minOf(tile.cols,tile.rows)==1
        val u=width/(63f*tile.cols-7)
        val h=height-(if(tiny)0f else 22*u)
        val cols=when{tiny -> 2;icons.size<3 -> icons.size;icons.size<=4 -> 2;else -> 3}
        val n=if(tiny)minOf(4,icons.size)else icons.size
        val rows=(n+cols-1)/cols
        val span=minOf((width-10*u)/cols,(h-6*u)/rows,if(tiny)24*u else 49*u)
        val size=(span*.78f).roundToInt().coerceAtLeast(1)
        for(i in 0 until n) {
            val x=((width-span*cols)/2+span*(i%cols+.5f)-size/2f).roundToInt()
            val y=((h-span*rows)/2+span*(i/cols+.5f)-size/2f).roundToInt()
            if(i==n-1 && tile.members.size>n) {
                ink.textSize=size*.49f
                c.drawText("+${tile.members.size-n+1}",x.toFloat(),y+size*.68f,ink)
            } else icons[i]?.apply{setBounds(x,y,x+size,y+size);draw(c)}
        }
        if(!tiny){
            ink.textSize=14*u
            ink.setShadowLayer(2*u,0f,u,0x66000000)
            c.drawText(TextUtils.ellipsize(tile.title,ink,width-16*u,TextUtils.TruncateAt.END).toString(),8*u,height-8*u,ink)
            ink.clearShadowLayer()
        }
        val count=packages.sumOf{LiveFeed.badge(it).count}
        if(count>0){
            ink.color=0xe01a1a1a.toInt()
            c.drawCircle(width-11*u,11*u,10.5f*u,ink)
            ink.color=Color.WHITE;ink.textSize=if(count>99)9*u else 12*u
            val number=if(count>99)"99+" else count.toString()
            c.drawText(number,width-11*u-ink.measureText(number)/2,15*u,ink)
        }
    }
}

internal fun HomeActivity.createGroup(stack:Boolean,old:Tile?=null) {
    val members=when {old==null -> emptyList();old.simple -> listOf(old.id);else -> old.members}
    groupEditor(stack,old?.title.orEmpty(),members,old?.stack==true){title,items->
        val id=old?.takeUnless{it.simple}?.id?:(if(stack)"stack:" else "folder:")+UUID.randomUUID()
        val group=(if(old?.stack==true)TileGrid.regroup(old,items) else TileGrid.group(id,title,items,old))
            ?:return@groupEditor
        stackCubes.remove(id)
        pages.go(false,false)
        board.putGroup(old,group)
    }
}

internal fun HomeActivity.removeStackApp(group:Tile,app:String) {
    val result=TileGrid.removeFace(group,app)?:return
    val name=memberName(app)
    choose("聚合磁贴",listOf("移除「$name」","取消固定整个聚合磁贴")){which->
        if(group !in board.tiles)return@choose
        if(which==0){
            board.putGroup(group,result)
            toast("已移除「$name」，可在底部撤销")
        }else board.unpin(group.id)
    }
}

internal fun HomeActivity.configureTile(t:Tile) {
    if (t.id == "weather") { weatherSettings(); return }
    if(t.simple){
        if(!catalog.canGroup(t.id))return
        val app=catalog.find(t.id)?:return
        val actions=mutableListOf("设为聚合磁贴","新建文件夹","更换图标")
        if(!app.secondary)actions.add(previewAction(app))
        choose(catalog.label(t.id),actions){
            when(it){
                3 -> togglePreview(app)
                2 -> iconLibrary(app)
                else -> createGroup(it==0,t)
            }
        }
        return
    }
    if(!t.folder&&!t.stack)return
    choose(t.title,listOf(if(t.stack)"设置应用位置" else "编辑文件夹","拆分到桌面")) {
        if(it==0) createGroup(t.stack,t)
        else{ closePage();board.splitGroup(t) }
    }
}

internal class FolderPage(private val home:HomeActivity,private val group:Tile):LinearLayout(home) {
    val members get()=group.members
    private val list=GridView(home)
    private val cells=object:BaseAdapter(){
        override fun getCount()=group.members.size
        override fun getItem(i:Int)=group.members[i]
        override fun getItemId(i:Int)=i.toLong()
        override fun getView(i:Int,old:View?,parent:ViewGroup):View {
            val id=getItem(i)
            val w=((parent.width-home.dp(14))/3).coerceAtLeast(1)
            return TileFace(home,Tile(id)).apply{
                layoutParams=AbsListView.LayoutParams(w,w)
                setBackgroundColor(home.accent)
            }
        }
    }
    init {
        orientation=VERTICAL;setBackgroundColor(home.palette.background);pad(10,4)
        addView(home.row().apply{
            addView(home.symbol(R.drawable.g_back,"返回").apply{pad(8,8);press{home.closePage()}},home.dp(44),home.dp(48))
            weight(home.label(group.title,29).apply{pad(7,0);isSingleLine=true;ellipsize=TextUtils.TruncateAt.END})
            addView(home.label("编辑",17).apply{gravity=Gravity.CENTER;press{home.createGroup(false,group)}},home.dp(58),home.dp(48))
            addView(home.label("拆分",17).apply{gravity=Gravity.CENTER;press{
                android.app.AlertDialog.Builder(home).setTitle("拆分到桌面？")
                    .setMessage("文件夹里的应用将分别固定到开始屏幕。")
                    .setPositiveButton("拆分"){_,_->home.closePage();home.board.splitGroup(group)}
                    .setNegativeButton("取消",null).show()
            }},home.dp(56),home.dp(48))
        },FILL,home.dp(78))
        list.numColumns=3;list.horizontalSpacing=home.dp(7);list.verticalSpacing=home.dp(7)
        list.adapter=cells
        list.setOnItemClickListener{_,_,i,_->home.open(group.members[i],fromTile=true)}
        addView(list,FILL,FILL)
    }
    fun faces()=(0 until list.childCount).mapNotNull{list.getChildAt(it) as? TileFace}
    fun motionTiles()=faces().mapIndexed { i, face ->
        val position = list.firstVisiblePosition + i
        val columns = list.numColumns.coerceAtLeast(1)
        TileMotion.Target(face, TileWave.Corner(position % columns, position / columns))
    }
    fun refresh(){cells.notifyDataSetChanged()}
}
