package com.metrostart.launcher

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.*
import android.view.*
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*

private val slotNames=listOf("正面","上方","下方","左侧","右侧","背面")
private val slotLabels=listOf("正面","上方 · 下滑","下方 · 上滑","左侧 · 右滑","右侧 · 左滑","背面 · 连滑")

private fun HomeActivity.memberIcon(id:String)=
    catalog.tileIcon(id)

internal fun HomeActivity.memberName(id:String)=
    if(id=="store")catalog.find(id)?.title?:catalog.label(id) else catalog.label(id)

private fun TextView.singleLineLabel(){
    isSingleLine=true
    ellipsize=TextUtils.TruncateAt.END
}

internal fun HomeActivity.groupEditor(stack:Boolean,title:String,members:List<String>,editingStack:Boolean,save:(String,List<String>)->Unit){
    // The page and its picker each work on a draft. Back never mutates the board.
    val draft=if(stack)MutableList(TileGrid.FACE_COUNT){members.getOrNull(it).orEmpty()}
        else members.filter{it.isNotBlank()}.distinct().toMutableList()
    val page=column().apply{setBackgroundColor(palette.background);pad(16,4)}
    val name=EditText(this).apply{
        hint="文件夹名称";setTextColor(palette.foreground);setHintTextColor(palette.hint);textSize=20f
        setSingleLine(true);imeOptions=EditorInfo.IME_ACTION_DONE
        setText(title);setSelection(text.length)
    }
    val done=label("完成",17).apply{gravity=Gravity.CENTER}
    fun issue():String? {
        val ids=draft.filter{it.isNotBlank()}
        return when{
            editingStack&&ids.isEmpty()->"请至少保留一个应用"
            editingStack&&ids.size==1&&ids.first() in members->null
            stack&&!editingStack&&draft[0].isBlank()->"请选择正面应用"
            ids.size<2->if(stack)"请在周围再选一个应用" else "请至少选择两个应用"
            ids.distinctBy(catalog::pinKey).size<ids.size->"同一应用只能选择一次"
            else->null
        }
    }
    fun validate(){
        val ready=issue()==null
        done.setBackgroundColor(if(ready)accent else palette.panel)
        done.setTextColor(if(ready)Color.WHITE else palette.muted)
    }
    done.press{
        val error=issue()
        if(error!=null)toast(error) else{
            val result=if(stack)title.ifBlank{"聚合磁贴"} else name.text.toString().trim().ifBlank{"文件夹"}
            closePage()
            save(result,draft.toList())
        }
    }
    page.addView(row().apply{
        addView(symbol(R.drawable.g_back,"取消").apply{pad(8,8);press{closePage()}},dp(44),dp(48))
        weight(label(if(stack)"聚合磁贴" else "磁贴文件夹",30).apply{pad(6,0);singleLineLabel()})
        addView(done,dp(70),dp(48))
    },FILL,dp(66))
    if(stack){
        val body=column()
        val history=java.util.ArrayDeque<List<String>>()
        val refreshCells=mutableListOf<()->Unit>()
        val hint=label("",15,palette.muted).apply{singleLineLabel()}
        val undo=label("撤销",16,accentInk).apply{gravity=Gravity.CENTER}
        val resultHint=label("",15,palette.muted).apply{pad(0,12);setLineSpacing(dp(3).toFloat(),1f)}
        fun refresh(){
            refreshCells.forEach{it()}
            val ids=draft.filter(String::isNotBlank)
            hint.text="已选 ${ids.size} / 6   ·   点 × 移除应用"
            undo.visibility=if(history.isEmpty())View.GONE else View.VISIBLE
            resultHint.text=when {
                editingStack&&ids.isEmpty()->"请至少保留一个应用。可点撤销恢复。"
                editingStack&&ids.size==1&&ids.first() in members->
                    "完成后，「${memberName(ids.first())}」将保留在原位，成为单独的磁贴。"
                editingStack&&draft[0].isBlank()&&ids.size>1->
                    "完成后，「${memberName(ids.first())}」将移到正面。也可以点正面另选应用。"
                editingStack->"点图标更换应用，点完成保存。移除的应用仍可从“所有应用”打开。"
                else->"点选位置。完成后，应用会从原位置移入。"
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
        for(line in listOf(listOf(-1,1,-1),listOf(3,0,4),listOf(-1,2,-1),listOf(-1,5,-1))){
            val strip=row()
            for(i in line){
                val params=LinearLayout.LayoutParams(0,AUTO,1f).apply{val m=dp(3);setMargins(m,m,m,m)}
                if(i<0){strip.addView(Space(this),params);continue}
                val icon=ImageView(this).apply{pad(5,5)}
                val caption=label("",15).apply{gravity=Gravity.CENTER;singleLineLabel()}
                val positionLabel=label(slotLabels[i],14).apply{
                    gravity=Gravity.START or Gravity.CENTER_VERTICAL
                    setPadding(dp(3),0,dp(25),0)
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
                // A separate touch target keeps the close control out of the picker.
                val remove=FrameLayout(this).apply{
                    addView(symbol(R.drawable.g_close).apply{
                        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        background=GradientDrawable().apply{
                            shape=GradientDrawable.OVAL
                            setColor(palette.background);setStroke(dp(1).coerceAtLeast(1),palette.foreground)
                        }
                        pad(4,4)
                    },FrameLayout.LayoutParams(dp(23),dp(23),Gravity.TOP or Gravity.END).apply{
                        topMargin=dp(5);marginEnd=dp(5)
                    })
                    press{
                        val before=draft.toList()
                        draft[i]=""
                        changed(before)
                    }
                }
                refreshCells.add{
                    val id=draft[i]
                    val empty=id.isBlank()
                    val ink=if(empty)palette.foreground else Color.WHITE
                    cell.setBackgroundColor(if(empty)palette.panel else accent)
                    positionLabel.setTextColor(ink)
                    caption.setTextColor(ink)
                    if(empty){
                        icon.setImageResource(R.drawable.g_plus)
                        icon.setColorFilter(palette.foreground)
                    }else{
                        icon.clearColorFilter()
                        icon.setImageDrawable(memberIcon(id))
                    }
                    caption.text=if(empty)"选择应用" else memberName(id)
                    cell.contentDescription="${slotLabels[i]}，${caption.text}"
                    remove.visibility=if(empty)View.GONE else View.VISIBLE
                    remove.contentDescription="移除${slotNames[i]}的${caption.text}"
                }
                strip.addView(FrameLayout(this).apply{
                    addView(cell,FILL,AUTO)
                    addView(remove,FrameLayout.LayoutParams(dp(44),dp(44),Gravity.TOP or Gravity.END))
                },params)
            }
            body.addView(strip,FILL,AUTO)
        }
        body.addView(resultHint)
        body.addView(label("直接滑动可滚动桌面或查看所有应用。翻转时，先按住约 0.15 秒，等磁贴轻轻下沉再滑动。上滑看下方，左滑看右侧。六面填满时，从正面向同一方向翻两次看背面。空位自动跳过。",15,palette.muted).apply{
            setLineSpacing(dp(3).toFloat(),1f)
        })
        refresh()
        page.addView(ScrollView(this).apply{addView(body)},LinearLayout.LayoutParams(FILL,0,1f))
    }else{
        page.addView(name,FILL,dp(56))
        val count=label("",16,palette.muted)
        val select=label("＋  选择应用",17,Color.WHITE).apply{gravity=Gravity.CENTER;setBackgroundColor(accent)}
        page.addView(row().apply{weight(count);addView(select,dp(130),dp(48))},FILL,dp(72))
        val list=ListView(this).apply{divider=null;itemsCanFocus=true}
        val adapter=object:BaseAdapter(){
            override fun getCount()=draft.size
            override fun getItem(i:Int)=draft[i]
            override fun getItemId(i:Int)=i.toLong()
            fun refresh(){notifyDataSetChanged();count.text="已选 ${draft.size} 个应用";validate()}
            override fun getView(i:Int,old:View?,parent:ViewGroup):View{
                val id=getItem(i)
                val app=memberName(id)
                val r=row().apply{pad(0,5)}
                r.addView(ImageView(this@groupEditor).apply{
                    setBackgroundColor(accent);pad(4,4);setImageDrawable(memberIcon(id))
                },dp(42),dp(42))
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
                control(R.drawable.g_chev,"上移",-90f,i>0){move(-1)}
                control(R.drawable.g_chev,"下移",90f,i<draft.lastIndex){move(1)}
                control(R.drawable.g_close,"移除",0f,true){draft.remove(id);refresh()}
                return r
            }
        }
        val empty=label("至少选择两个应用。保存后，应用会从原位置移入。",16,palette.muted).apply{pad(0,12)}
        page.addView(empty)
        list.emptyView=empty
        list.adapter=adapter
        page.addView(list,LinearLayout.LayoutParams(FILL,0,1f))
        select.press{pickMembers(draft,null){adapter.refresh()}}
        adapter.refresh()
    }
    showPage(page)
}

private fun HomeActivity.pickMembers(draft:MutableList<String>,slot:Int?,changed:()->Unit){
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
        hint="搜索应用";setTextColor(palette.foreground);setHintTextColor(palette.hint);textSize=17f
        setSingleLine(true);imeOptions=EditorInfo.IME_ACTION_SEARCH
        setOnEditorActionListener{v,_,_->
            getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(v.windowToken,0)
            true
        }
    }
    panel.addView(search,FILL,dp(52))
    val list=ListView(this).apply{divider=null}
    val empty=label("没有匹配的应用",16,palette.muted).apply{pad(0,12)}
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
                addView(ImageView(this@pickMembers).apply{pad(4,4);setBackgroundColor(accent)},dp(42),dp(42))
                weight(column().apply{
                    pad(10,0)
                    addView(label("",17).apply{singleLineLabel()})
                    addView(label("内置磁贴",12,palette.muted))
                })
                addView(label("",14,Color.WHITE).apply{gravity=Gravity.CENTER})
            }
            (r.getChildAt(0) as ImageView).setImageDrawable(memberIcon(id))
            val captions=r.getChildAt(1) as LinearLayout
            (captions.getChildAt(0) as TextView).text=getItem(i).title
            val owner=board.owner(id)
            val location=when {
                owner==null -> ""
                owner.stack -> "已在聚合磁贴"
                owner.folder -> "已在文件夹"
                else -> "已在桌面"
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
                contentDescription=if(occupied>=0)text else if(checked)"已选择" else "未选择"
            }
            return r
        }
    }
    fun refresh(){
        heading.text=if(slot==null)"已选 ${selected.size} 个应用" else "${slotNames[slot]}应用"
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
            if(occupied>=0&&occupied!=slot)toast("该应用已用于${slotNames[occupied]}") else assign(id)
        }
    }
    search.addTextChangedListener(object:TextWatcher{
        override fun afterTextChanged(s:Editable?){
            val q=s.toString().trim()
            rows=all.filter{it.title.contains(q,true)||it.sort.contains(q,true)||it.pkg.contains(q,true)||(it.secondary&&"分身".contains(q))
                ||(it.id in builtinMap&&memberName(it.id).contains(q,true))}
            refresh();list.setSelection(0)
        }
        override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){}
        override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
    })
    panel.addView(row().apply{
        weight(label("取消",17).apply{gravity=Gravity.CENTER;press{dialog.dismiss()}},dp(48))
        if(slot==null)weight(label("确定",17,Color.WHITE).apply{
            gravity=Gravity.CENTER;setBackgroundColor(accent);press{accept(selected.toList())}
        },dp(48))
        else if(draft[slot].isNotBlank())weight(label("清空位置",17).apply{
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
