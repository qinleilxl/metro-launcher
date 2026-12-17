package com.metrostart.launcher

/** One set of design coordinates drives both the painted buttons and their larger hit areas. */
internal enum class MusicAction { PREVIOUS, TOGGLE, NEXT }

internal class MusicRow private constructor(val w:Float, val h:Float, val strip:Boolean) {
    val step=minOf(58f,(if(strip)w-54f else w)/3f)
    val left=if(strip)w-step*3 else (w-step*3)/2
    val y=if(strip)h*.5f else h-if(h>=180)55f else 47f
    val radius=minOf(19f,step*.405f)
    fun center(action:MusicAction)=left+(action.ordinal+.5f)*step

    fun hit(x:Float,py:Float):MusicAction? {
        if(x<left||x>=left+3*step||py<0||py>=h)return null
        if(!strip&&kotlin.math.abs(py-y)>24f)return null
        return MusicAction.entries.getOrNull(((x-left)/step).toInt())
    }
    companion object {
        fun create(cols:Int,rows:Int):MusicRow? {
            if(cols<2 || (rows==1 && cols<3))return null
            return MusicRow(cols*63f-7f,rows*63f-7f,rows==1)
        }
    }
}
