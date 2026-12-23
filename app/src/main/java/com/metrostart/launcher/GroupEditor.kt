package com.metrostart.launcher

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.text.*
import android.view.*
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*

internal val slotNames by Localized { listOf(tr("正面"),tr("上方"),tr("下方"),tr("左侧"),tr("右侧"),tr("背面")) }
private val slotLabels by Localized { listOf(tr("正面"),tr("上方 · 下滑"),tr("下方 · 上滑"),tr("左侧 · 右滑"),tr("右侧 · 左滑"),tr("背面 · 连滑")) }

private fun HomeActivity.memberIcon(id:String)=
    catalog.tileIcon(id)

internal fun HomeActivity.memberName(id:String)=
    if(id=="store")catalog.find(id)?.title?:catalog.label(id) else catalog.label(id)

private fun TextView.singleLineLabel(){
    isSingleLine=true
    ellipsize=TextUtils.TruncateAt.END
}

internal fun HomeActivity.groupEditor(stack:Boolean,old:Tile?,save:(String,List<String>)->Unit){
    val title=old?.title.orEmpty()
    val members=when {old==null -> emptyList();old.simple -> listOf(old.id);else -> old.members}
    val editingStack=old?.stack==true
    // Only "完成" commits positions. The nested editor saves the app's own style.
    val draft=if(stack)MutableList(TileGrid.FACE_COUNT){members.getOrNull(it).orEmpty()}
        else members.filter{it.isNotBlank()}.distinct().toMutableList()
    val name=EditText(this).apply{
        hint=tr("文件夹名称");setTextColor(palette.foreground);setHintTextColor(palette.hint);textSize=20f
        setSingleLine(true);imeOptions=EditorInfo.IME_ACTION_DONE
        setText(if(old?.folder==true && title=="文件夹") "" else title);setSelection(text.length)
    }
    val done=label(tr("完成"),17).apply{gravity=Gravity.CENTER}
    fun issue():String? {
        val ids=draft.filter{it.isNotBlank()}
        return when{
            editingStack&&ids.isEmpty()->tr("请至少保留一个应用")
            editingStack&&ids.size==1&&ids.first() in members->null
            stack&&!editingStack&&draft[0].isBlank()->tr("请选择正面应用")
            ids.size<2->if(stack)tr("请在周围再选一个应用") else tr("请至少选择两个应用")
            ids.distinctBy(catalog::pinKey).size<ids.size->tr("同一应用只能选择一次")
            else->null
        }
    }
    fun validate(){
        val ready=issue()==null
        done.setBackgroundColor(if(ready)accent else palette.panel)
        done.setTextColor(if(ready)accentText else palette.muted)
    }
    done.press{
        val error=issue()
        if(error!=null)toast(error) else{
            val result=if(stack)title.ifBlank{"聚合磁贴"} else name.text.toString().trim().ifBlank{"文件夹"}
            closePage()
            save(result,draft.toList())
        }
    }
    if(stack){
        val page=MetroPanel(this,tr("聚合磁贴"))
        page.bar.addView(done,dp(70),dp(48))
        val body=page.body
        val history=java.util.ArrayDeque<List<String>>()
        val refreshCells=mutableListOf<()->Unit>()
        val hint=label("",15,palette.muted).apply{singleLineLabel()}
        val undo=label(tr("撤销"),16,accentInk).apply{gravity=Gravity.CENTER}
        val resultHint=label("",15,palette.muted).apply{pad(0,12);setLineSpacing(dp(3).toFloat(),1f)}
        fun refresh(){
            refreshCells.forEach{it()}
            val ids=draft.filter(String::isNotBlank)
            hint.text=tr("已选 {0} / 6   ·   长按拖动换位", ids.size)
            undo.visibility=if(history.isEmpty())View.GONE else View.VISIBLE
            resultHint.text=when {
                editingStack&&ids.isEmpty()->tr("请至少保留一个应用。可点撤销恢复。")
                editingStack&&ids.size==1&&ids.first() in members->
                    tr("完成后，「{0}」将保留在原位，成为单独的磁贴。", memberName(ids.first()))
                editingStack&&draft[0].isBlank()&&ids.size>1->
                    tr("完成后，「{0}」将移到正面。也可以点正面另选应用。", memberName(ids.first()))
                else->tr("点图标更换应用，点右上角 × 移除，点右下角齿轮单独设置。点「完成」保存布局。")
            }
            validate()
        }
        fun changed(before:List<String>){
            if(before==draft)return
            history.addLast(before)
            if(history.size>60)history.removeFirst()
            refresh()
        }
        undo.press{
            if(history.isNotEmpty()){
                draft.clear()
                draft.addAll(history.removeLast())
                refresh()
            }
        }
        body.addView(row().apply{
            weight(hint)
            addView(undo,dp(58),dp(48))
        },FILL,dp(48))
        val drag=StackDrag(page,hint,draft){from,to->
            val before=draft.toList()
            val moved=TileGrid.moveFace(before,from,to)
            draft.clear()
            draft.addAll(moved)
            changed(before)
        }
        val handle=dp(42)
        val compact=resources.configuration.let{it.screenWidthDp<360 || it.fontScale>1.1f}
        for(line in listOf(listOf(-1,1,-1),listOf(3,0,4),listOf(-1,2,-1),listOf(-1,5,-1))){
            val strip=row()
            for(i in line){
                val params=LinearLayout.LayoutParams(0,AUTO,1f).apply{setMargins(dp(1),0,dp(1),0)}
                if(i<0){strip.addView(Space(this),params);continue}
                val icon=ImageView(this).apply{pad(5,5)}
                val caption=label("",15).apply{singleLineLabel();minimumHeight=dp(24)}
                val positionLabel=label(if(compact)slotNames[i] else slotLabels[i],14).apply{
                    gravity=Gravity.START or Gravity.CENTER_VERTICAL
                    maxLines=1
                    setAutoSizeTextTypeUniformWithConfiguration(10,14,1,android.util.TypedValue.COMPLEX_UNIT_SP)
                }
                val cell=column().apply{
                    gravity=Gravity.CENTER;pad(5,6)
                    addView(positionLabel,FILL,dp(23))
                    addView(icon,dp(47),dp(47))
                    addView(caption,FILL,AUTO)
                    press{
                        val before=draft.toList()
                        pickMembers(draft,i){changed(before)}
                    }
                }
                drag.bind(i,cell,icon)
                val settings=TileHandle(this,TileHandle.Action.SETTINGS).apply{
                    setOnClickListener{
                        val id=draft[i]
                        if(id.isNotBlank())showPage(TileEditor(this@groupEditor,Tile(id,old?.size?:"m"),stackMember=true))
                    }
                }
                val remove=TileHandle(this,TileHandle.Action.REMOVE).apply{
                    setOnClickListener{
                        val before=draft.toList()
                        draft[i]=""
                        changed(before)
                    }
                }
                refreshCells.add{
                    val id=draft[i]
                    val empty=id.isBlank()
                    val style=if(empty)null else faceStyle(id)
                    val color=when{
                        style==null->palette.panel
                        style.background=="transparent"->Color.BLACK
                        else->faceColor(id,style) or Color.BLACK
                    }
                    val ink=if(Color.luminance(color)>.34f)Color.BLACK else Color.WHITE
                    cell.setBackgroundColor(color)
                    cell.isLongClickable=!empty
                    val reserve=if(empty)0 else dp(20)
                    positionLabel.setPadding(dp(2),0,reserve,0)
                    caption.setPadding(dp(2),0,reserve,0)
                    caption.gravity=if(empty)Gravity.CENTER else Gravity.START or Gravity.CENTER_VERTICAL
                    positionLabel.setTextColor(ink)
                    caption.setTextColor(ink)
                    val picture=style?.picture
                    if(picture==null || icon.tag!=picture){
                        icon.tag=picture
                        icon.background=style?.let{catalog.styledBackground(id,it)}
                        if(picture!=null)artwork.render(picture,dp(47),dp(47)){bitmap->
                            if(icon.tag==picture && bitmap!=null)icon.background=BitmapDrawable(resources,bitmap)
                        }
                    }
                    if(empty){
                        icon.setImageResource(R.drawable.g_plus)
                        icon.setColorFilter(palette.foreground)
                    }else{
                        icon.setImageDrawable(if(style?.showIcon==false && (picture!=null || icon.background!=null))null else memberIcon(id))
                        icon.colorFilter=if(style?.darkIcon==true)darkIconFilter else null
                    }
                    caption.text=if(empty)tr("选择应用") else style?.title.orEmpty().ifBlank{memberName(id)}
                    cell.contentDescription="${slotLabels[i]}，${caption.text}"
                    remove.visibility=if(empty)View.GONE else View.VISIBLE
                    remove.contentDescription=tr("移除{0}的{1}", slotNames[i], caption.text)
                    settings.visibility=if(empty)View.GONE else View.VISIBLE
                    settings.contentDescription=tr("设置{0}的{1}", slotNames[i], caption.text)
                }
                // Same centers as the home editor: 6 dp inside the right edge,
                // 9 dp from the top and bottom. Keep touch targets inside the card.
                strip.addView(FrameLayout(this).apply{
                    addView(cell,FrameLayout.LayoutParams(FILL,AUTO).apply{
                        marginEnd=dp(15);topMargin=dp(12);bottomMargin=dp(12)
                    })
                    addView(remove,FrameLayout.LayoutParams(handle,handle,Gravity.TOP or Gravity.END))
                    addView(settings,FrameLayout.LayoutParams(handle,handle,Gravity.BOTTOM or Gravity.END))
                },params)
            }
            body.addView(strip,FILL,AUTO)
        }
        body.addView(resultHint)
        body.addView(label(tr("按住约 0.15 秒，等磁贴下沉再滑动。可以不松手连续转向，先横滑再竖滑，或先竖滑再横滑。上滑看下方，左滑看右侧。空位自动跳过。直接滑动仍可滚动桌面或查看所有应用。"),15,palette.muted).apply{
            setLineSpacing(dp(3).toFloat(),1f)
        })
        page.refresh=::refresh
        showPage(page)
    }else{
        val page=column().apply{setBackgroundColor(palette.background);pad(16,4)}
        page.addView(row().apply{
            addView(symbol(R.drawable.g_back,tr("取消")).apply{pad(8,8);press{closePage()}},dp(44),dp(48))
            weight(label(tr("磁贴文件夹"),30).apply{pad(6,0);singleLineLabel()})
            addView(done,dp(70),dp(48))
        },FILL,dp(66))
        page.addView(name,FILL,dp(56))
        page.addView(label(tr("拖动排序"), 15, palette.muted).apply { pad(0, 5) }, FILL, AUTO)
        val count=label("",16,palette.muted)
        val select=label(tr("＋  选择应用"),17,Color.WHITE).apply{gravity=Gravity.CENTER;setBackgroundColor(accent)}
        page.addView(row().apply{weight(count);addView(select,dp(130),dp(48))},FILL,dp(72))
        val list=ListView(this).apply{divider=null;itemsCanFocus=true}
        val dragToken = Any()
        var moving: String? = null
        val adapter=object:BaseAdapter(){
            override fun getCount()=draft.size
            override fun getItem(i:Int)=draft[i]
            override fun getItemId(i:Int)=i.toLong()
            fun refresh(){notifyDataSetChanged();count.text=tr("已选 {0} 个应用", draft.size);validate()}
            override fun getView(i:Int,old:View?,parent:ViewGroup):View{
                val id=getItem(i)
                val app=memberName(id)
                val r=row().apply{pad(0,5)}
                r.addView(AppIconView(this@groupEditor,dp(42)).apply{bindFace(id)},dp(42),dp(42))
                r.setOnLongClickListener {
                    moving = id
                    val started = r.startDragAndDrop(null, View.DragShadowBuilder(r.getChildAt(0)), dragToken, 0)
                    if (!started) moving = null
                    started
                }
                r.weight(label(app,18).apply{singleLineLabel();pad(9,0)})
                fun control(drawable:Int,desc:String,angle:Float,enabled:Boolean,click:()->Unit){
                    r.addView(symbol(drawable,"$desc$app").apply{
                        pad(11,11);rotation=angle
                        if(enabled)press(click) else{alpha=.2f;isEnabled=false}
                    },dp(46),dp(48))
                }
                fun move(by:Int){
                    val at=draft.indexOf(id)
                    if(at+by !in draft.indices||at<0)return
                    java.util.Collections.swap(draft,at,at+by)
                    refresh();list.smoothScrollToPosition(at+by)
                }
                control(R.drawable.g_chev,tr("上移"),-90f,i>0){move(-1)}
                control(R.drawable.g_chev,tr("下移"),90f,i<draft.lastIndex){move(1)}
                control(R.drawable.g_close,tr("移除"),0f,true){draft.remove(id);refresh()}
                return r
            }
        }
        val empty=label(tr("至少选择两个应用。保存后，应用会从原位置移入。"),16,palette.muted).apply{pad(0,12)}
        page.addView(empty)
        list.emptyView=empty
        list.adapter=adapter
        // This list edits only the draft. Cancelling the editor cancels its moves.
        var target: View? = null
        list.setOnDragListener { _, event ->
            if (event.localState !== dragToken) return@setOnDragListener false
            val at = list.pointToPosition(event.x.toInt(), event.y.toInt())
            when (event.action) {
                DragEvent.ACTION_DRAG_LOCATION -> {
                    target?.setBackgroundColor(Color.TRANSPARENT)
                    target = list.getChildAt(at - list.firstVisiblePosition)
                    target?.setBackgroundColor(palette.panel)
                    if (event.y < dp(32)) list.scrollListBy(-dp(6))
                    else if (event.y > list.height - dp(32)) list.scrollListBy(dp(6))
                }
                DragEvent.ACTION_DROP -> {
                    val from = draft.indexOf(moving)
                    if (from in draft.indices && at in draft.indices && from != at) {
                        draft.add(at, draft.removeAt(from))
                        adapter.refresh()
                    }
                }
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> {
                    target?.setBackgroundColor(Color.TRANSPARENT)
                    target = null
                    if (event.action == DragEvent.ACTION_DRAG_ENDED) moving = null
                }
            }
            true
        }
        page.addView(list,LinearLayout.LayoutParams(FILL,0,1f))
        if (old?.folder == true && board.folder?.group == old) {
            page.addView(label(tr("长按拖动排序，拖出文件夹可固定到开始屏幕。"), 14, palette.muted)
                .apply { pad(0, 6) }, FILL, AUTO)
            page.addView(label(tr("拆分到桌面"), 17, accentInk).apply {
                press { splitFolder(old) }
            }, FILL, dp(48))
        }
        select.press{pickMembers(draft,null){adapter.refresh()}}
        adapter.refresh()
        showPage(page)
    }
}

internal fun HomeActivity.pickMembers(draft:MutableList<String>,slot:Int?,changed:()->Unit){
    hideKeyboard()
    val selected=draft.toMutableSet()
    // Offer one row per app. Keep the existing face (including live Metro icons)
    // when it was already pinned under an alias.
    val canonical = (draft + board.tiles.flatMap {
        if (it.stack || it.folder) it.members else listOf(it.id)
    }).filter { catalog.canGroup(it) }.distinctBy(catalog::pinKey).associateBy(catalog::pinKey)
    val all=catalog.apps.distinctBy { catalog.pinKey(it.id) }.map {
        val pinned=canonical[catalog.pinKey(it.id)]
        val shortcut=builtinMap[pinned]
        if(shortcut==null)it else shortcut.copy(title=it.title,pkg=it.pkg,sort=it.sort)
    }
    fun same(a:String,b:String)=a.isNotBlank() && catalog.pinKey(a)==catalog.pinKey(b)
    fun position(id:String)=draft.indexOfFirst { same(it,id) }
    var rows=all
    val panel=column().apply{setBackgroundColor(palette.background);pad(14,6);isFocusableInTouchMode=true}
    val heading=label("",20)
    panel.addView(heading,FILL,dp(50))
    val search=EditText(this).apply{
        hint=tr("搜索应用");setTextColor(palette.foreground);setHintTextColor(palette.hint);textSize=17f
        setSingleLine(true);imeOptions=EditorInfo.IME_ACTION_SEARCH
        setOnEditorActionListener{v,_,_->
            getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(v.windowToken,0)
            true
        }
    }
    panel.addView(search,FILL,dp(52))
    val list=ListView(this).apply{divider=null}
    val empty=label(tr("没有匹配的应用"),16,palette.muted).apply{pad(0,12)}
    panel.addView(empty)
    list.emptyView=empty
    panel.addView(list,LinearLayout.LayoutParams(FILL,0,1f))
    val dialog=AlertDialog.Builder(this).setView(panel).create()
    fun accept(ids:List<String>){
        dialog.dismiss()
        draft.clear();draft.addAll(ids)
        changed()
    }
    fun assign(id:String){accept(draft.toMutableList().apply{set(requireNotNull(slot),id)})}
    val adapter=object:BaseAdapter(){
        override fun getCount()=rows.size
        override fun getItem(i:Int)=rows[i]
        override fun getItemId(i:Int)=i.toLong()
        override fun getView(i:Int,old:View?,parent:ViewGroup):View{
            val id=getItem(i).id
            val r=old as? LinearLayout?:row().apply{
                pad(0,5)
                addView(AppIconView(this@pickMembers,dp(42)),dp(42),dp(42))
                weight(column().apply{
                    pad(10,0)
                    addView(label("",17).apply{singleLineLabel()})
                    addView(label(tr("内置磁贴"),12,palette.muted))
                })
                addView(label("",14,Color.WHITE).apply{gravity=Gravity.CENTER})
            }
            (r.getChildAt(0) as AppIconView).bindFace(id)
            val captions=r.getChildAt(1) as LinearLayout
            (captions.getChildAt(0) as TextView).text=getItem(i).title
            val owner=board.owner(id)
            val location=when {
                owner==null -> ""
                owner.stack -> tr("已在聚合磁贴")
                owner.folder -> tr("已在文件夹")
                else -> tr("已在桌面")
            }
            (captions.getChildAt(1) as TextView).apply{
                text=listOf(if(id in builtinMap)memberName(id) else "",location).filter{it.isNotBlank()}.joinToString(" · ")
                visibility=if(text.isNotEmpty())View.VISIBLE else View.GONE
            }
            val occupied=if(slot==null)-1 else position(id)
            r.alpha=if(occupied>=0&&occupied!=slot).5f else 1f
            (r.getChildAt(2) as TextView).apply{
                val checked=selected.any{same(it,id)}
                text=when{occupied>=0->slotNames[occupied];checked->"✓";else->""}
                layoutParams=LinearLayout.LayoutParams(dp(if(slot==null)26 else 48),dp(26))
                background=GradientDrawable().also{
                    if(checked)it.setColor(accent) else if(slot==null)it.setStroke(dp(2),palette.muted)
                }
                contentDescription=if(occupied>=0)text else if(checked)tr("已选择") else tr("未选择")
            }
            return r
        }
    }
    fun refresh(){
        heading.text=if(slot==null)tr("已选 {0} 个应用", selected.size) else tr("{0}应用", slotNames[slot])
        adapter.notifyDataSetChanged()
    }
    list.adapter=adapter
    list.setOnItemClickListener{_,_,i,_->
        val id=rows[i].id
        if(slot==null){
            val previous=selected.firstOrNull{same(it,id)}
            if(previous==null)selected.add(id) else selected.remove(previous)
            refresh()
        }else{
            val occupied=position(id)
            if(occupied>=0&&occupied!=slot)toast(tr("该应用已用于{0}", slotNames[occupied])) else assign(id)
        }
    }
    search.addTextChangedListener(object:TextWatcher{
        override fun afterTextChanged(s:Editable?){
            val q=s.toString().trim()
            rows=all.filter{it.title.contains(q,true)||it.sort.contains(q,true)||it.pkg.contains(q,true)||(it.secondary&&tr("分身").contains(q))
                ||(it.id in builtinMap&&memberName(it.id).contains(q,true))}
            refresh();list.setSelection(0)
        }
        override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){}
        override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
    })
    panel.addView(row().apply{
        weight(label(tr("取消"),17).apply{gravity=Gravity.CENTER;press{dialog.dismiss()}},dp(48))
        if(slot==null)weight(label(tr("确定"),17,Color.WHITE).apply{
            gravity=Gravity.CENTER;setBackgroundColor(accent);press{accept(selected.toList())}
        },dp(48))
        else if(draft[slot].isNotBlank())weight(label(tr("清空位置"),17).apply{
            gravity=Gravity.CENTER;press{assign("")}
        },dp(48))
    },FILL,dp(60))
    refresh()
    @Suppress("DEPRECATION")
    dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    dialog.show()
    dialog.window?.setLayout(FILL,FILL)
    panel.requestFocus()
}
