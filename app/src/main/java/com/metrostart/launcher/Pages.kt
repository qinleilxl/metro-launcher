package com.metrostart.launcher

import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.*
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.*
import android.text.*
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.widget.*
import kotlin.math.*

internal const val FILL=-1
internal const val AUTO=-2
internal fun Context.dp(n:Int)=(resources.displayMetrics.density*n).roundToInt()
internal fun HomeActivity.label(s:String,sz:Int=19,c:Int=palette.foreground)=TextView(this).apply{
    text=s;textSize=sz.toFloat();setTextColor(c);gravity=Gravity.CENTER_VERTICAL
    if(sz>=30)typeface=Typeface.create("sans-serif-light",Typeface.NORMAL)
}
internal fun TextView.fitLine(minSp:Int, maxSp:Int) {
    maxLines=1
    ellipsize=TextUtils.TruncateAt.END
    setAutoSizeTextTypeUniformWithConfiguration(minSp,maxSp,1,android.util.TypedValue.COMPLEX_UNIT_SP)
}
internal fun Context.column()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
internal fun Context.row()=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
internal fun HomeActivity.symbol(res:Int,desc:String="",onAccent:Boolean=false)=ImageView(this).apply{
    if(!onAccent && palette.light)setColorFilter(palette.foreground)
    setImageResource(res);contentDescription=desc;scaleType=ImageView.ScaleType.FIT_CENTER
}
internal fun View.press(block:()->Unit){
    isFocusable=true
    val ripple=if((context as? HomeActivity)?.palette?.light==true)0x24000000 else 0x55ffffff
    foreground=RippleDrawable(ColorStateList.valueOf(ripple),null,ColorDrawable(Color.WHITE))
    setOnClickListener{block()}
}
internal fun Context.toast(msg:String){Toast.makeText(this,msg,Toast.LENGTH_SHORT).show()}
internal fun View.pad(x:Int,y:Int){setPadding(context.dp(x),context.dp(y),context.dp(x),context.dp(y))}
internal fun LinearLayout.weight(v:View,height:Int=AUTO){addView(v,LinearLayout.LayoutParams(0,height,1f))}
internal fun HomeActivity.choose(title:String,options:List<String>,pick:(Int)->Unit){
    if(isFinishing||isDestroyed)return
    AlertDialog.Builder(this).setTitle(title).setItems(options.toTypedArray()){_,i->pick(i)}
        .setNegativeButton(tr("取消"),null).show()
}

internal class Pages(private val home:HomeActivity):FrameLayout(home){
    val board=home.board
    val apps=AppsPane(home)
    var appMenu:AppMenu?=null
    var drawer=false
        private set
    private val slop=ViewConfiguration.get(home).scaledTouchSlop
    private var fraction=0f
    private var x0=0f; private var y0=0f; private var start=0L
    private var axis=0
    private var canOpenDrawer=false
    private var anim:ValueAnimator?=null
    init{
        addView(board);addView(apps);apps.visibility=INVISIBLE
        isClickable=true
    }
    private fun place(p:Float){
        fraction=p
        apps.fraction(p)
        board.translationX=-width*p
        apps.translationX=width*(1-p)
        board.visibility=if(p==1f)INVISIBLE else VISIBLE
        apps.visibility=if(p==0f)INVISIBLE else VISIBLE
    }
    override fun onSizeChanged(w:Int,h:Int,ow:Int,oh:Int){place(fraction)}
    fun go(right:Boolean,animated:Boolean=true){
        appMenu?.close(false)
        board.resetFooter()
        if (right) {
            board.dismissPreview()
            board.closeFolder(false)
        }
        val changed = drawer != right
        drawer=right;anim?.cancel()
        if(changed)home.syncPreviewTargets()
        // HOME is delivered again on an ordinary return from a Start tile.
        // Avoid resetting the hidden list and contacting the keyboard service.
        if(changed) {
            if(right)apps.enter() else apps.reset()
        }
        val goal=if(right)1f else 0f
        if(fraction==goal||!animated||!ValueAnimator.areAnimatorsEnabled()){place(goal);return}
        anim=ValueAnimator.ofFloat(fraction,goal).apply{
            duration=home.pageMotionDuration(245L);interpolator=DecelerateInterpolator(1.8f)
            addUpdateListener{place(it.animatedValue as Float)};start()
        }
    }
    override fun onInterceptTouchEvent(ev:MotionEvent):Boolean{
        if(appMenu!=null || board.editing || board.folder?.editing==true || (drawer&&apps.multi))return false
        when(ev.actionMasked){
            MotionEvent.ACTION_DOWN->{
                x0=ev.x;y0=ev.y;axis=0;start=ev.eventTime
                // Reaching the end during a fling must not turn that same swipe into a page change.
                canOpenDrawer=board.atDrawerEdge()
            }
            MotionEvent.ACTION_MOVE->{
                val dx=ev.x-x0;val dy=ev.y-y0
                if(abs(dx)>slop&&abs(dx)>abs(dy)*1.2f&&((drawer&&dx>0)||(!drawer&&canOpenDrawer&&dx<0))){
                    axis=1;anim?.cancel();return true
                }
            }
        }
        return false
    }
    override fun onTouchEvent(ev:MotionEvent):Boolean{
        val dx=ev.x-x0;val dy=ev.y-y0
        if(ev.actionMasked==MotionEvent.ACTION_MOVE&&axis==1)
            place(((if(drawer)1f else 0f)-dx/width.coerceAtLeast(1)).coerceIn(0f,1f))
        if(ev.actionMasked==MotionEvent.ACTION_UP||ev.actionMasked==MotionEvent.ACTION_CANCEL){
            if(axis==1){
                val far=abs(dx)>width*.22f||(abs(dx)>context.dp(36)&&ev.eventTime-start<350)
                go(if(far&&ev.actionMasked==MotionEvent.ACTION_UP)dx<0 else drawer)
            }
            axis=0
        }
        return true
    }
}
