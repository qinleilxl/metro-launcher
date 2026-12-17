package com.metrostart.launcher

import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.*
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.*
import android.net.Uri
import android.provider.Settings
import android.text.*
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.widget.*
import java.util.Locale
import kotlin.math.*

internal const val FILL=-1
internal const val AUTO=-2
internal fun Context.dp(n:Int)=(resources.displayMetrics.density*n).roundToInt()
internal fun HomeActivity.label(s:String,sz:Int=19,c:Int=palette.foreground)=TextView(this).apply{
    text=s;textSize=sz.toFloat();setTextColor(c);gravity=Gravity.CENTER_VERTICAL
    if(sz>=30)typeface=Typeface.create("sans-serif-light",Typeface.NORMAL)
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
        .setNegativeButton("取消",null).show()
}

internal class Pages(private val home:HomeActivity):FrameLayout(home){
    val board=home.board
    val apps=AppsPane(home)
    var drawer=false
        private set
    private val slop=ViewConfiguration.get(home).scaledTouchSlop
    private var fraction=0f
    private var x0=0f; private var y0=0f; private var start=0L
    private var axis=0
    private var anim:ValueAnimator?=null
    init{
        addView(board);addView(apps);apps.visibility=INVISIBLE
        isClickable=true
    }
    private fun place(p:Float){
        fraction=p
        board.translationX=-width*p
        apps.translationX=width*(1-p)
        board.visibility=if(p==1f)INVISIBLE else VISIBLE
        apps.visibility=if(p==0f)INVISIBLE else VISIBLE
    }
    override fun onSizeChanged(w:Int,h:Int,ow:Int,oh:Int){place(fraction)}
    fun go(right:Boolean,animated:Boolean=true){
        val changed = drawer != right
        drawer=right;anim?.cancel()
        if(changed)home.syncPreviewTargets()
        if(!right)apps.reset()
        val goal=if(right)1f else 0f
        if(fraction==goal||!animated||!ValueAnimator.areAnimatorsEnabled()){place(goal);return}
        anim=ValueAnimator.ofFloat(fraction,goal).apply{
            duration=245;interpolator=DecelerateInterpolator(1.8f)
            addUpdateListener{place(it.animatedValue as Float)};start()
        }
    }
    override fun onInterceptTouchEvent(ev:MotionEvent):Boolean{
        if(board.editing||(drawer&&apps.multi))return false
        when(ev.actionMasked){
            MotionEvent.ACTION_DOWN->{x0=ev.x;y0=ev.y;axis=0;start=ev.eventTime}
            MotionEvent.ACTION_MOVE->{
                val dx=ev.x-x0;val dy=ev.y-y0
                if(abs(dx)>slop&&abs(dx)>abs(dy)*1.2f&&((drawer&&dx>0)||(!drawer&&dx<0))){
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

internal class AppsPane(private val home:HomeActivity):LinearLayout(home){
    private val search=EditText(home)
    private val list=ListView(home)
    private val empty=home.label("没有找到应用",18,home.palette.muted).apply{pad(0,25)}
    private val rows=ArrayList<AppEntry>()
    private val sections=linkedMapOf<String,Int>()
    var multi=false
        private set
    private val selected=linkedSetOf<String>()
    private var pinned=setOf<String>()
    private val selectButton=home.label("多选",17)
    private val caption=home.label("长按应用可固定到开始屏幕",13,home.palette.muted)
    private val tools=home.row()
    private val checkAll=home.label("全选",16)
    private val submit=home.label("",17)
    private val heading=home.label("所有应用",33)
    private val shortcuts=home.row()
    private val adapter=object:BaseAdapter(){
        override fun getCount()=rows.size
        override fun getItem(i:Int)=rows[i]
        override fun getItemId(i:Int)=i.toLong()
        override fun getViewTypeCount()=2
        override fun getItemViewType(i:Int)=if(rows[i].id.isEmpty())0 else 1
        override fun getView(i:Int,old:View?,parent:ViewGroup):View{
            val item=rows[i]
            val section=item.id.isEmpty()
            val r=old as? LinearLayout?:home.row().apply{
                pad(0,5)
                if(section)addView(home.label("",24).apply{gravity=Gravity.CENTER},home.dp(43),home.dp(43))
                else {
                    addView(ImageView(home).apply{pad(4,4)},home.dp(43),home.dp(43))
                    weight(home.label("",21).apply{pad(14,0);isSingleLine=true;ellipsize=TextUtils.TruncateAt.END})
                    addView(home.label("",15).apply{gravity=Gravity.CENTER})
                }
            }
            if(section)(r.getChildAt(0) as TextView).apply{
                text=item.title
                background=GradientDrawable().also{it.setStroke(home.dp(2),home.accentInk)}
                setTextColor(home.accentInk)
            }else{
                (r.getChildAt(0) as ImageView).apply{setBackgroundColor(home.accent);setImageDrawable(home.catalog.icon(item))}
                (r.getChildAt(1) as TextView).text=item.title
                val taken=home.catalog.pinKey(item.id) in pinned
                val checked=multi&&selected.any{home.catalog.pinKey(it)==home.catalog.pinKey(item.id)}
                r.alpha=if(multi&&taken).52f else 1f
                (r.getChildAt(2) as TextView).apply{
                    visibility=if(multi)VISIBLE else GONE
                    layoutParams=LayoutParams(home.dp(if(taken)58 else 26),home.dp(26))
                    setTextColor(if(checked)Color.WHITE else home.palette.foreground)
                    text=when{taken->"已固定";checked->"✓";else->""}
                    contentDescription=if(taken)"已固定" else if(checked)"已选择" else "未选择"
                    background=if(taken)null else GradientDrawable().also{g->
                        if(checked)g.setColor(home.accent)else g.setStroke(home.dp(2),home.palette.muted)
                    }
                }
            }
            return r
        }
    }
    init{
        orientation=VERTICAL
        isFocusableInTouchMode=true
        setBackgroundColor(home.palette.background)
        setPadding(home.dp(17),home.dp(6),home.dp(15),0)
        addView(home.row().apply{
            heading.isSingleLine=true
            heading.setAutoSizeTextTypeUniformWithConfiguration(20,34,1,android.util.TypedValue.COMPLEX_UNIT_SP)
            weight(heading)
            addView(selectButton.apply{gravity=Gravity.CENTER;press{setSelecting(!multi)}},home.dp(60),home.dp(48))
            addView(shortcuts)
            for((res,desc) in listOf(R.drawable.g_pin to "添加内置磁贴",R.drawable.g_settings to "桌面设置")){
                shortcuts.addView(home.symbol(res,desc).apply{pad(11,11);press{if(res==R.drawable.g_pin)home.pinBuiltins() else home.settings()}},home.dp(48),home.dp(48))
            }
        },FILL,home.dp(60))
        search.apply{
            hint="搜索应用";setTextColor(home.palette.foreground);setHintTextColor(home.palette.hint);textSize=17f
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true);imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener{_,_,_->if(multi)home.hideKeyboard()else rows.firstOrNull{it.id.isNotEmpty()}?.let{home.open(it.id)};true}
            addTextChangedListener(object:TextWatcher{
                override fun afterTextChanged(s:Editable?){update();list.setSelection(0)}
                override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){}
                override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            })
        }
        addView(search,FILL,home.dp(51))
        addView(caption.apply{pad(1,6)})
        list.divider=null;list.isVerticalScrollBarEnabled=false;list.adapter=adapter
        list.setOnItemClickListener{_,_,i,_->val e=rows[i];if(e.id.isBlank())jump() else if(multi)toggle(e.id)else home.open(e.id)}
        list.setOnItemLongClickListener{_,_,i,_->
            val e=rows[i]
            if(e.id.isBlank())jump() else if(multi)toggle(e.id) else {
                val owner=home.board.owner(e.id)
                val option=when {
                    owner==null -> "固定到开始屏幕"
                    owner.stack -> "已在聚合磁贴中 · 查看位置"
                    owner.folder -> "已在文件夹中 · 查看位置"
                    else -> "从开始屏幕取消固定"
                }
                val actions=mutableListOf(option,"应用信息","更换图标")
                if(!e.secondary)actions.add(home.previewAction(e))
                home.choose(e.title,actions){which->
                    when {
                        which==3 -> home.togglePreview(e)
                        which==2 -> home.iconLibrary(e)
                        which==1 && e.secondary -> if(!home.catalog.openCopy(e,details=true))home.toast("系统未开放分身应用信息")
                        which==1 -> home.external(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.fromParts("package",e.pkg,null)))
                        owner==null||owner.stack||owner.folder -> home.pin(e.id)
                        else -> {home.board.unpin(owner.id);home.toast("已取消固定")}
                    }
                }
            }
            true
        }
        addView(list,LayoutParams(FILL,0,1f))
        addView(empty)
        list.emptyView=empty
        tools.apply{
            visibility=GONE
            setBackgroundColor(home.palette.panel)
            checkAll.gravity=Gravity.CENTER
            checkAll.press{
                val ids=available()
                val keys=ids.mapTo(HashSet(),home.catalog::pinKey)
                val checked=selected.mapTo(HashSet(),home.catalog::pinKey)
                if(checked.containsAll(keys))selected.removeAll{home.catalog.pinKey(it) in keys}
                else selected.addAll(ids.filter{home.catalog.pinKey(it) !in checked})
                home.hideKeyboard();refreshSelection()
            }
            weight(checkAll,FILL)
            submit.gravity=Gravity.CENTER
            submit.press{commitSelection()}
            weight(submit,FILL)
        }
        addView(tools,FILL,home.dp(55))
    }
    private fun fixedIds():Set<String> = home.board.tiles.flatMap {
        if (it.stack || it.folder) it.members else listOf(it.id)
    }.filter(String::isNotBlank).mapTo(HashSet(),home.catalog::pinKey)
    private fun available()=rows.map{it.id}.filter{it.isNotBlank() && home.catalog.pinKey(it) !in pinned}
        .distinctBy(home.catalog::pinKey)
    private fun toggle(id:String){
        val key=home.catalog.pinKey(id)
        if(key in pinned)return
        val previous=selected.firstOrNull{home.catalog.pinKey(it)==key}
        if(previous!=null)selected.remove(previous) else selected.add(id)
        refreshSelection()
    }
    private fun refreshSelection(){
        if(multi){
            val current=available()
            val all=current.isNotEmpty()&&selected.mapTo(HashSet(),home.catalog::pinKey).containsAll(current.map(home.catalog::pinKey))
            checkAll.text=if(search.text.isBlank()){
                if(all)"取消全选" else "全选"
            }else if(all)"取消选中结果" else "全选搜索结果"
            checkAll.isEnabled=current.isNotEmpty()
            checkAll.alpha=if(checkAll.isEnabled)1f else .45f
            submit.isEnabled=selected.isNotEmpty()
            submit.text="固定到桌面 (${selected.size})"
            submit.setTextColor(if(submit.isEnabled)Color.WHITE else home.palette.muted)
            submit.setBackgroundColor(if(submit.isEnabled)home.accent else home.palette.disabled)
            caption.text="已选 ${selected.size} 个  ·  搜索时保留已选应用"
        }
        adapter.notifyDataSetChanged()
    }
    fun setSelecting(on:Boolean){
        home.hideKeyboard()
        multi=on;selected.clear()
        heading.text=if(on)"选择应用" else "所有应用"
        shortcuts.visibility=if(on)GONE else VISIBLE
        selectButton.text=if(on)"取消" else "多选"
        tools.visibility=if(on)VISIBLE else GONE
        if(!on)caption.text="长按应用可固定到开始屏幕"
        update()
        if(!on)home.applyPendingTheme()
    }
    private fun commitSelection(){
        val current=home.catalog.apps.mapTo(HashSet()){it.id}
        val fixed=fixedIds()
        val ids=selected.filter{it in current&&home.catalog.pinKey(it) !in fixed}
        if(ids.isEmpty()){update();return}
        home.pages.go(false,false)
        val n=home.board.pinAll(ids)
        home.toast("已固定 $n 个应用，可一次撤销")
    }
    internal data class Position(val query:String, val first:Int, val offset:Int)
    private var pendingPosition:Position?=null
    fun position()=pendingPosition?:Position(search.text.toString(),list.firstVisiblePosition,list.getChildAt(0)?.top?:0)
    fun restore(position:Position){
        search.setText(position.query)
        search.setSelection(search.length())
        pendingPosition=position
        update()
    }
    fun update(){
        if(multi){
            pinned=fixedIds()
            selected.retainAll(home.catalog.apps.map{it.id}.toSet())
            selected.removeAll{home.catalog.pinKey(it) in pinned}
        }
        val query=search.text.toString().trim().uppercase(Locale.ROOT)
        empty.text=if(query=="分身")"没有找到可用的分身。请先在系统设置里开启应用分身。部分手机只在系统桌面显示分身。" else "没有找到应用"
        rows.clear();sections.clear()
        for(e in home.catalog.apps){
            if(query.isNotEmpty()&&!e.sort.contains(query)&&!e.title.contains(query,true)&&!e.pkg.contains(query,true)&&!(e.secondary&&"分身".contains(query)))continue
            if(query.isBlank()&&e.section !in sections){
                sections[e.section]=rows.size;rows.add(AppEntry("",e.section))
            }
            rows.add(e)
        }
        refreshSelection()
        // The catalog is populated asynchronously after the first layout.
        if(home.catalog.apps.isNotEmpty())pendingPosition?.let{
            pendingPosition=null
            list.setSelectionFromTop(it.first,it.offset)
        }
    }
    fun reset(){
        pendingPosition=null
        if(multi)setSelecting(false)
        home.hideKeyboard()
        search.clearFocus()
        if(search.text.isNotEmpty())search.setText("")
        list.setSelection(0)
    }
    fun clearSearch():Boolean{
        if(search.hasFocus()||search.text.isNotEmpty()){
            home.hideKeyboard();search.clearFocus();search.setText("");return true
        }
        if(multi){setSelecting(false);return true}
        return false
    }
    private fun jump(){
        val box=home.column().apply{pad(14,14)}
        val dlg=AlertDialog.Builder(home).setView(box).create()
        "#ABCDEFGHIJKLMNOPQRSTUVWXYZ   ".toList().chunked(5).forEach{chunk->
            box.addView(home.row().apply{
                chunk.forEach{letter->
                    val pos=sections[letter.toString()]
                    val b=home.label(letter.toString(),24,Color.WHITE).apply{
                        gravity=Gravity.CENTER
                        if(letter!=' ')setBackgroundColor(if(pos!=null)home.accent else home.palette.disabled)
                        if(pos!=null)press{dlg.dismiss();list.setSelection(pos)}else setTextColor(home.palette.muted)
                    }
                    addView(b,LayoutParams(0,home.dp(48),1f).apply{setMargins(4,4,4,4)})
                }
            })
        }
        dlg.show()
    }
}
