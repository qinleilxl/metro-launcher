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

internal val Tile.groupLabel: String get() =
    if ((folder && title=="文件夹") || (stack && title=="聚合磁贴")) tr(title) else title

internal class FolderFace(private val home:HomeActivity,private val tile:Tile):View(home) {
    private val icons=tile.members.take(9).map(home.catalog::tileIcon)
    private val ink=TextPaint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.WHITE}
    private val packages=tile.members.mapNotNull{home.catalog.find(it)?.statusKey}.distinct()
    init {contentDescription=tr("{0}，文件夹，{1} 个应用", tile.groupLabel, tile.members.size)}
    override fun onDraw(c:Canvas) {
        c.drawColor(home.tileColor(home.accent))
        val tiny=minOf(tile.cols,tile.rows)==1
        val u=width/(63f*tile.cols-7)
        val h=height-(if(tiny)0f else 22*u)
        val cols=when{tiny -> 2;icons.size<3 -> icons.size;icons.size<=4 -> 2;else -> 3}
        val n=if(tiny)minOf(4,icons.size)else icons.size
        val rows=(n+cols-1)/cols
        val span=minOf((width-10*u)/cols,(h-6*u)/rows,if(tiny)24*u else 49*u)
        for(i in 0 until n) {
            val more = i==n-1 && tile.members.size>n
            val size=(if (more) span*.78f else icons[i].scaledIconSide(span*.78f,span*.96f)).roundToInt().coerceAtLeast(1)
            val x=((width-span*cols)/2+span*(i%cols+.5f)-size/2f).roundToInt()
            val y=((h-span*rows)/2+span*(i/cols+.5f)-size/2f).roundToInt()
            if(more) {
                ink.textSize=size*.49f
                c.drawText("+${tile.members.size-n+1}",x.toFloat(),y+size*.68f,ink)
            } else icons[i]?.apply{setBounds(x,y,x+size,y+size);draw(c)}
        }
        if(!tiny){
            ink.textSize=14*u
            ink.setShadowLayer(2*u,0f,u,0x66000000)
            c.drawText(TextUtils.ellipsize(tile.groupLabel,ink,width-16*u,TextUtils.TruncateAt.END).toString(),8*u,height-8*u,ink)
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
    groupEditor(stack,old){title,items->
        // A face can be customized without moving any members. Keep the current
        // cube orientation and don't create a layout undo step in that case.
        if(old?.stack==true && items==old.members)return@groupEditor
        val id=old?.takeUnless{it.simple}?.id?:(if(stack)"stack:" else "folder:")+UUID.randomUUID()
        val group=(if(old?.stack==true)TileGrid.regroup(old,items) else TileGrid.group(id,title,items,old))
            ?:return@groupEditor
        stackCubes.remove(id)
        if (old == null || board.folder?.group != old) home()
        board.putGroup(old,group)
    }
}

internal fun HomeActivity.removeStackApp(group:Tile,app:String) {
    val result=TileGrid.removeFace(group,app)?:return
    val name=memberName(app)
    choose(tr("聚合磁贴"),listOf(tr("移除「{0}」", name),tr("取消固定整个聚合磁贴"))){which->
        if(group !in board.tiles)return@choose
        if(which==0){
            board.putGroup(group,result)
            toast(tr("已移除「{0}」，可在底部撤销", name))
        }else board.unpin(group.id)
    }
}

internal fun HomeActivity.configureTile(t:Tile) {
    t.workspace?.let { preset ->
        showGestureDialog(workspaceNameDialog(preset.apps.map(catalog::label), t.title) {
            board.renameWorkspace(t, it)
        })
        return
    }
    if (t.id.startsWith("widget:")) { widgets.settings(t); return }
    if (t.simple) { tileEditor(t); return }
    if(!t.folder&&!t.stack)return
    choose(t.groupLabel,listOf(if(t.stack)tr("设置应用与位置") else tr("编辑文件夹"),tr("拆分到桌面"))) {
        if(it==0) createGroup(t.stack,t)
        else{ home();board.splitGroup(t) }
    }
}

internal fun HomeActivity.splitFolder(group: Tile) {
    android.app.AlertDialog.Builder(this).setTitle(tr("拆分到桌面？"))
        .setMessage(tr("文件夹里的应用将分别固定到开始屏幕。"))
        .setPositiveButton(tr("拆分")) { _, _ ->
            if (board.folder?.group == group) {
                closePage()
                board.closeFolder(false)
                board.splitGroup(group)
            }
        }
        .setNegativeButton(tr("取消"), null).show()
}
