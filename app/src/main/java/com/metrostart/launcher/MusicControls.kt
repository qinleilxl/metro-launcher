package com.metrostart.launcher

import android.graphics.*
import android.view.accessibility.AccessibilityNodeInfo

/** Controls the same system session that supplies the music face. */
internal class MusicControls(private val face:TileFace,val row:MusicRow) {
    private val home get()=face.home
    private val ink=Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyph=Path()
    private var pressed:MusicAction?=null

    private fun supported(a:MusicAction)=face.player?.supports(a)==true

    private fun description(a:MusicAction)=when(a) {
        MusicAction.PREVIOUS -> tr("上一首")
        MusicAction.NEXT -> tr("下一首")
        MusicAction.TOGGLE -> if(face.player?.playing==true)tr("暂停") else tr("播放")
    }
    private fun id(a:MusicAction)=when(a) {
        MusicAction.PREVIOUS -> R.id.music_previous
        MusicAction.TOGGLE -> R.id.music_toggle
        MusicAction.NEXT -> R.id.music_next
    }

    fun describe(info:AccessibilityNodeInfo){
        if(home.board.editing)return
        for(a in MusicAction.entries)if(supported(a))
            info.addAction(AccessibilityNodeInfo.AccessibilityAction(id(a),description(a)))
    }

    fun perform(action:Int):Boolean {
        if(home.board.editing)return false
        val button=MusicAction.entries.firstOrNull{id(it)==action}?:return false
        invoke(button)
        return true
    }

    private fun invoke(action:MusicAction){
        if(home.board.editing || face.buttons!==this)return
        val player=face.player?:return
        if(!supported(action)){
            home.toast(tr("当前播放器不支持{0}", description(action)))
            return
        }
        if(!player.send(home,action))home.toast(tr("播放器暂时无法响应"))
    }

    private fun hit(x:Float,y:Float):MusicAction? {
        if(face.width<=0||face.height<=0)return null
        return row.hit(x*row.w/face.width,y*row.h/face.height)
    }
    fun press(x:Float,y:Float):Press? {
        if(home.board.editing)return null
        val button=hit(x,y)?:return null
        pressed=button
        face.invalidate()
        return Press(button)
    }

    inner class Press(private val button:MusicAction) {
        private val token=face.player?.controller?.sessionToken
        private val playing=face.player?.playing
        fun cancel(){pressed=null;face.invalidate()}
        fun release(x:Float,y:Float){
            cancel()
            if(!face.isAttachedToWindow || hit(x,y)!=button || face.buttons!==this@MusicControls)return
            // Do not route a tap to a different app if playback switched during this gesture.
            if(token!=face.player?.controller?.sessionToken)return
            if(button==MusicAction.TOGGLE&&playing!=face.player?.playing)return
            invoke(button)
        }
    }

    fun draw(canvas:Canvas,player:TilePlayer){
        for(action in MusicAction.entries){
            val center=action==MusicAction.TOGGLE
            val selected=action==pressed && player.supports(action)
            val alpha=if(player.supports(action))255 else 86
            canvas.save()
            canvas.translate(row.center(action),row.y)
            val scale=row.radius/16f
            canvas.scale(scale,scale)
            ink.style=if(selected)Paint.Style.FILL else Paint.Style.STROKE
            ink.strokeWidth=if(center)1.85f else 1.55f
            ink.color=Color.WHITE;ink.alpha=alpha
            canvas.drawCircle(0f,0f,if(center)16f else 13.5f,ink)
            ink.style=Paint.Style.FILL
            ink.color=if(selected)Color.BLACK else Color.WHITE
            ink.alpha=alpha
            if(center&&player.playing){
                canvas.drawRect(-5f,-6f,-1.5f,6f,ink)
                canvas.drawRect(1.5f,-6f,5f,6f,ink)
            }else{
                if(!center){
                    if(action==MusicAction.PREVIOUS)canvas.scale(-1f,1f)
                    canvas.drawRect(3.4f,-5.4f,5.7f,5.4f,ink)
                }
                glyph.rewind()
                val hh=if(center)7f else 5.6f
                val x=if(center)-4.2f else -5f
                glyph.moveTo(x,-hh);glyph.lineTo(if(center)7f else 3.5f,0f)
                glyph.lineTo(x,hh);glyph.close()
                canvas.drawPath(glyph,ink)
            }
            canvas.restore()
        }
    }
}
