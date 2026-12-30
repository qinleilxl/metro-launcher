package com.metrostart.launcher

import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.LauncherActivityInfo
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.icu.text.Transliterator
import android.os.Build
import android.os.CancellationSignal
import android.provider.ContactsContract.Contacts
import android.text.*
import android.view.*
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import java.util.Locale
import kotlin.math.abs

internal class AppsPane(private val home:HomeActivity):LinearLayout(home) {
    private val config=DrawerOptions(home)
    private val actions=DrawerActions(home,config)
    private val edge=home.column()
    private val head=home.row()
    private val search=EditText(home)
    private val categoryStrip=home.row()
    private val categoryNames=home.row()
    private val categories=HorizontalScrollView(home)
    private val list=ListView(home)
    private val empty=home.label("",18,home.palette.muted).apply { pad(8,26) }
    private val tools=home.row()
    private val checkAll=home.label(tr("全选"),16)
    private val submit=home.label("",16)
    private val uninstall=home.label(tr("卸载"),16)
    private var arrow:ImageView?=null
    private var pageFraction=0f
    private var expandedAdded=false
    private var expandedUsed=false
    private val expanded get()=searching||multi
    private var searching=false
    var multi=false
        private set
    private val selected=linkedSetOf<String>()
    private var fixed=setOf<String>()
    private var faceIds=emptyMap<String,String>()
    private var selectedKeys=setOf<String>()
    private val sections=linkedMapOf<String,Int>()
    private var beforeSearch:Position?=null
    private var peopleQuery:CancellationSignal?=null
    private var contacts=emptyList<Row>()
    private var workApps=emptyList<Row>()
    private var workToken=0
    private var pullX=0f
    private var pullY=0f
    private var pull=false

    private data class Row(
        val title:String, val app:AppEntry?=null, val letter:Boolean=false,
        val icon:Int=0, val work:LauncherActivityInfo?=null,
        val open:(()->Unit)?=null, val details:(()->Unit)?=null
    ) {
        val kind get()=when {letter->0;app!=null||work!=null||icon!=0->1;else->2}
    }
    private val rows=ArrayList<Row>()
    private val adapter=object:BaseAdapter(){
        override fun getCount()=rows.size
        override fun getItem(i:Int)=rows[i]
        override fun getItemId(i:Int)=i.toLong()
        override fun getViewTypeCount()=3
        override fun getItemViewType(i:Int)=rows[i].kind
        override fun areAllItemsEnabled()=false
        override fun isEnabled(position:Int)=rows[position].let{it.app!=null||it.letter||it.open!=null}
        override fun getView(i:Int,old:View?,parent:ViewGroup):View {
            val item=rows[i]
            if(item.kind==2)return (old as? TextView ?: home.label("",19).apply {
                setPadding(0,home.dp(13),0,home.dp(7))
                minHeight=home.dp(48)
            }).apply { text=item.title;setTextColor(home.accentInk) }

            val line=old as? LinearLayout?:home.row().apply {
                pad(0,5)
                if(item.letter)addView(home.label("",25).apply{gravity=Gravity.CENTER},home.dp(43),home.dp(43))
                else {
                    addView(AppIconView(home),home.dp(43),home.dp(43))
                    weight(home.label("",21).apply{pad(13,0);isSingleLine=true;ellipsize=TextUtils.TruncateAt.END})
                    addView(home.label("",14).apply{gravity=Gravity.CENTER})
                }
            }
            if(item.letter)(line.getChildAt(0) as TextView).apply {
                text=item.title.lowercase(Locale.ROOT)
                contentDescription=tr("跳转到字母 · ")+item.title
                background=GradientDrawable().also{it.setStroke(home.dp(2),home.accentInk)}
                setTextColor(home.accentInk)
            }else {
                val app=item.app
                (line.getChildAt(0) as AppIconView).apply {
                    when{
                        app!=null->bindApp(app,config.iconStyle,faceIds[home.catalog.pinKey(app.id)] ?: app.id)
                        item.work!=null->bind(home.catalog.profileIcon(item.work,
                            if(config.iconStyle==2)100 else home.catalog.appIconScale),config.iconStyle==2)
                        else->bind(home.getDrawable(item.icon))
                    }
                }
                (line.getChildAt(1) as TextView).text=item.title
                (line.getChildAt(2) as TextView).apply {
                    visibility=if(multi&&app!=null)VISIBLE else GONE
                    if(multi&&app!=null) {
                        val key=home.catalog.pinKey(app.id)
                        val checked=key in selectedKeys
                        val taken=key in fixed
                        layoutParams=LayoutParams(home.dp(if(taken&&!checked)55 else 26),home.dp(26))
                        setTextColor(when{checked->Color.WHITE;taken->home.palette.muted;else->home.palette.foreground})
                        text=when{checked->"✓";taken->tr("已固定");else->""}
                        contentDescription=if(checked)tr("已选择") else if(taken)tr("已固定") else tr("未选择")
                        background=when{
                            checked->android.graphics.drawable.ColorDrawable(home.accent)
                            taken->null
                            else->GradientDrawable().also{it.setStroke(home.dp(2),home.palette.muted)}
                        }
                    }
                }
            }
            return line
        }
    }

    init {
        orientation=VERTICAL
        isFocusableInTouchMode=true
        setBackgroundColor(home.palette.background)
        setPadding(home.dp(8),home.dp(6),home.dp(15),0)
        addView(head,FILL,AUTO)
        val body=home.row().apply { gravity=Gravity.TOP }
        addView(body,LayoutParams(FILL,0,1f))
        body.addView(edge,home.dp(58),FILL)
        val content=home.column()
        body.weight(content,FILL)

        categories.isHorizontalScrollBarEnabled=false
        categories.addView(categoryNames)
        categoryStrip.weight(categories,FILL)
        categoryStrip.addView(home.symbol(R.drawable.g_edit,tr("管理类别")).apply{
            pad(12,12);press{config.manageCategories()}
        },home.dp(48),home.dp(48))
        content.addView(categoryStrip,FILL,home.dp(51))
        list.divider=null
        list.isVerticalScrollBarEnabled=false
        list.adapter=adapter
        list.setOnItemClickListener{_,_,i,_->activate(i,false)}
        list.setOnItemLongClickListener{_,v,i,_->activate(i,true,v);true}
        content.addView(FrameLayout(home).apply {
            addView(list,FILL,FILL);addView(empty,FILL,AUTO)
        }, FILL,FILL)
        list.emptyView=empty
        search.apply {
            hint=tr("搜索应用");setTextColor(home.palette.foreground);setHintTextColor(home.palette.hint);textSize=18f
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
            imeOptions=EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _,_,_ ->
                if(multi||text.isBlank())home.hideKeyboard()
                else activate(rows.indexOfFirst{it.kind==1},false)
                true
            }
            addTextChangedListener(object:TextWatcher{
                override fun afterTextChanged(s:Editable?){
                    clearContacts();refresh()
                    val origin=beforeSearch.takeIf{multi&&!searching&&s.isNullOrBlank()}
                    if(origin!=null)list.setSelectionFromTop(origin.first,origin.offset)
                    else list.setSelection(0)
                    queueContacts()
                }
                override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){}
                override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            })
        }
        tools.apply{
            visibility=GONE;setBackgroundColor(home.palette.panel)
            checkAll.gravity=Gravity.CENTER
            checkAll.press{
                val ids=available()
                val keys=ids.mapTo(HashSet(),home.catalog::pinKey)
                if(selectedKeys.containsAll(keys))selected.removeAll{home.catalog.pinKey(it) in keys}
                else selected.addAll(ids.filter{home.catalog.pinKey(it) !in selectedKeys})
                home.hideKeyboard();refreshSelection()
            }
            weight(checkAll,FILL)
            uninstall.gravity=Gravity.CENTER
            uninstall.press { actions.uninstall(selection()) }
            addView(uninstall,home.dp(74),FILL)
            submit.gravity=Gravity.CENTER
            submit.press { commitSelection() }
            addView(submit,home.dp(134),FILL)
        }
        addView(tools,FILL,home.dp(55))
        chrome()
    }

    private fun button(icon:Int,desc:String,ring:Boolean=false,action:()->Unit)=
        home.symbol(icon,desc).apply {
            if(ring)background=android.graphics.drawable.InsetDrawable(
                GradientDrawable().apply{shape=GradientDrawable.OVAL;setStroke(home.dp(2),home.palette.foreground)},home.dp(6))
            // Installing an InsetDrawable resets the image padding on Android.
            val inset=if (ring) 13 else 6
            pad(inset,inset)
            press(action)
        }
    private fun LinearLayout.icon(v:View)=addView(v,home.dp(48),home.dp(48))

    private fun chrome(){
        head.removeAllViews();edge.removeAllViews()
        val side=!expanded&&config.placement!=2
        head.visibility=if(side)GONE else VISIBLE
        edge.visibility=if(side)VISIBLE else GONE
        val controls=if(side)edge else head
        controls.gravity=if(!side)Gravity.CENTER_VERTICAL else Gravity.CENTER_HORIZONTAL or
            if(config.placement==1)Gravity.BOTTOM else Gravity.TOP
        arrow=null
        if(expanded) {
            head.icon(button(R.drawable.g_back,tr("退出搜索或选择")){clearSearch()})
            head.weight(search,home.dp(53))
            head.icon(button(R.drawable.g_close,tr("清空搜索")){
                if(search.length()>0)search.setText("")else clearSearch()
            })
        } else {
            if(config.enabled("back")) {
                val v=button(R.drawable.g_arr,tr("返回开始屏幕")){home.pages.go(false)}
                arrow=v;fraction(pageFraction);controls.icon(v)
            }
            if(side)edge.icon(button(R.drawable.g_find,tr("搜索应用"),true){openSearch()})
            else {
                val field=home.row().apply {
                    setBackgroundColor(home.palette.field)
                    addView(home.symbol(R.drawable.g_find).apply{pad(10,10)},home.dp(42),home.dp(42))
                    weight(home.label(tr("搜索应用"),17,home.palette.hint))
                    press{openSearch()}
                }
                head.weight(field,home.dp(42))
            }
            if(config.enabled("settings"))controls.icon(button(R.drawable.g_settings,tr("桌面设置"),side){home.settings()})
        }
        if(multi) {
            controls.addView(home.label(tr("取消"),15).apply{
                gravity=Gravity.CENTER
                minWidth=home.dp(48)
                isSingleLine=true
                contentDescription=tr("取消选择")
                press{setSelecting(false)}
            },AUTO,home.dp(48))
        } else {
            controls.icon(button(R.drawable.g_more,tr("更多应用选项")){showOptions()})
        }
        head.setPadding(0,0,0,home.dp(6))
        categoryStrip.visibility=if(config.grouping==2&&!expanded)VISIBLE else GONE
    }

    private fun showOptions(){
        home.choose(tr("应用列表"),listOf(tr("选择多个应用"),tr("应用列表设置"),tr("添加内置磁贴"),tr("桌面设置"))) { i ->
            when(i) {
                0->setSelecting(true)
                1->home.drawerSettings()
                2->home.pinBuiltins()
                else->home.settings()
            }
        }
    }

    fun fraction(value:Float) {
        pageFraction=value
        arrow?.rotation=180f*value
    }
    private fun activate(index:Int,long:Boolean,anchor:View?=null) {
        val item=rows.getOrNull(index)?:return
        val app=item.app
        when {
            item.letter->jump()
            app==null->if(long&&item.details!=null)item.details.invoke() else item.open?.invoke()
            multi->toggle(app.id)
            long && anchor!=null->{
                pull=false
                actions.menu(app,anchor,adapter.getView(index,null,list)){setSelecting(true);toggle(app.id)}
            }
            else->home.open(app.id)
        }
    }
    fun applyOptions() {
        clearContacts()
        chrome();update();queueContacts()
        if(pageFraction==1f)loadWork()
    }
    fun enter() {
        refresh()
        loadWork()
    }
    fun recordLaunch(id:String)=config.record(id)
    fun uninstallResult(code:Int)=actions.uninstallResult(code)

    private fun openSearch(){
        if(!expanded){
            beforeSearch=position()
            searching=true
            chrome();refresh();list.setSelection(0)
        }
        search.requestFocus()
        search.post{
            if(search.isShown&&search.hasFocus())home.getSystemService(InputMethodManager::class.java)?.showSoftInput(search,InputMethodManager.SHOW_IMPLICIT)
        }
    }

    // A ListView disallows parent intercept as soon as it starts overscrolling.
    // Observe only pulls that begin at the top, cancel the row before showing
    // the keyboard, and leave normal vertical and horizontal scrolling alone.
    private var consumedPull=false
    override fun dispatchTouchEvent(event:MotionEvent):Boolean {
        if(event.actionMasked==MotionEvent.ACTION_DOWN)consumedPull=false
        if(consumedPull)return true
        // The gesture that opened the menu still targets this list until UP.
        if(home.pages.appMenu!=null) {
            pull=false
            consumedPull=true
            val cancel=MotionEvent.obtain(event)
            cancel.action=MotionEvent.ACTION_CANCEL
            super.dispatchTouchEvent(cancel)
            cancel.recycle()
            return true
        }
        when(event.actionMasked) {
            MotionEvent.ACTION_DOWN->{
                pull=!expanded&&config.enabled("pull")&&!list.canScrollVertically(-1)&&
                    event.x>=(if(edge.visibility==VISIBLE)edge.right else 0)&&
                    event.y>paddingTop+(if(categoryStrip.visibility==VISIBLE)categoryStrip.height else 0)+
                        (if(head.visibility==VISIBLE)head.height else 0)
                pullX=event.x;pullY=event.y
            }
            MotionEvent.ACTION_MOVE -> if(pull){
                val dx=abs(event.x-pullX)
                val dy=event.y-pullY
                if(dy < -home.dp(9)||dx>home.dp(24))pull=false
                else if(dy>home.dp(68)) {
                    pull=false
                    consumedPull=true
                    val cancel=MotionEvent.obtain(event)
                    cancel.action=MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    post{if(pageFraction==1f)openSearch()}
                    return true
                }
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP->pull=false
        }
        return super.dispatchTouchEvent(event)
    }
    override fun onTouchEvent(event:MotionEvent)=true

    private fun fixedIds():Set<String> = home.board.tiles.flatMap {
        if(it.stack||it.folder)it.members else listOf(it.id)
    }.filter(String::isNotBlank).mapTo(HashSet(),home.catalog::pinKey)
    private fun available()=rows.mapNotNull{it.app?.id}.filter{home.catalog.pinKey(it) !in fixed}.distinctBy(home.catalog::pinKey)
    private fun selection()=selected.mapNotNull(home.catalog::find)
    private fun toggle(id:String){
        val key=home.catalog.pinKey(id)
        val previous=selected.firstOrNull{home.catalog.pinKey(it)==key}
        if(previous!=null)selected.remove(previous)else selected.add(id)
        refreshSelection()
    }
    private fun refreshSelection(){
        if(multi){
            val keys=available().mapTo(HashSet(),home.catalog::pinKey)
            selectedKeys=selected.mapTo(HashSet(),home.catalog::pinKey)
            val all=keys.isNotEmpty()&&selectedKeys.containsAll(keys)
            checkAll.text=when{
                all->tr("取消全选")
                search.text.isBlank()->tr("全选")
                else->tr("全选结果")
            }
            checkAll.isEnabled=keys.isNotEmpty()
            checkAll.alpha=if(checkAll.isEnabled)1f else .45f
            uninstall.isEnabled=actions.canRemove(selection())
            uninstall.alpha=if(uninstall.isEnabled)1f else .45f
            val count=selectedKeys.count{it !in fixed}
            submit.isEnabled=count>0
            submit.text=tr("固定到桌面 ({0})", count)
            submit.setTextColor(if(submit.isEnabled)home.accentText else home.palette.muted)
            submit.setBackgroundColor(if(submit.isEnabled)home.accent else home.palette.disabled)
        }
        adapter.notifyDataSetChanged()
    }
    fun setSelecting(on:Boolean){
        home.hideKeyboard()
        if(on&&!expanded)beforeSearch=position()
        if(!on&&!searching&&search.length()>0)search.setText("")
        multi=on;selected.clear()
        clearContacts()
        tools.visibility=if(on)VISIBLE else GONE
        chrome();update()
        if(!on){
            queueContacts()
            if(!searching)restoreScroll()
            home.applyPendingConfiguration()
        }
    }
    private fun commitSelection(){
        val current=home.catalog.apps.mapTo(HashSet()){it.id}
        val fixed=fixedIds()
        val ids=selected.filter{it in current&&home.catalog.pinKey(it) !in fixed}
        if(ids.isEmpty()){update();return}
        home.pages.go(false,false)
        val n=home.board.pinAll(ids)
        home.toast(tr("已固定 {0} 个应用，可一次撤销", n))
    }
    internal data class Position(val query:String,val first:Int,val offset:Int,val search:Boolean)
    private var pending:Position?=null
    fun position()=pending?:Position(search.text.toString(),list.firstVisiblePosition,list.getChildAt(0)?.top?:0,expanded)
    fun restore(position:Position){
        searching=position.search
        chrome()
        search.setText(position.query)
        search.setSelection(search.length())
        pending=position
        update()
    }
    private fun restoreScroll(){
        beforeSearch?.let{list.setSelectionFromTop(it.first,it.offset)}
        beforeSearch=null
    }
    fun reset(){
        pending=null;beforeSearch=null
        clearContacts();actions.clearQueue();workApps=emptyList();workToken++
        home.hideKeyboard();search.clearFocus()
        if(expanded) {
            searching=false
            if(search.text.isNotEmpty())search.setText("")
            if(multi)setSelecting(false) else {chrome();refresh()}
        }
        list.setSelection(0)
    }
    fun clearSearch():Boolean {
        if(multi){setSelecting(false);return true}
        if(!searching)return false
        home.hideKeyboard();search.clearFocus();clearContacts()
        searching=false;search.setText("")
        chrome();refresh();restoreScroll()
        return true
    }


    private val transliterator by lazy {
        runCatching{Transliterator.getInstance("Han-Latin; NFD; [:Nonspacing Mark:] Remove; NFC")}.getOrNull()
    }
    private var source:List<AppEntry>?=null
    private var names=emptyList<AppEntry>()
    private var addedIds=emptyList<String>()
    private var addedSource:List<AppEntry>?=null
    private fun rebuildNames(){
        if(source===home.catalog.apps)return
        source=home.catalog.apps
        var renamed=false
        val entries=home.catalog.apps.map{app->
            val title=home.prefs.getString("face.${app.id}.name",null)?.takeIf{it.isNotBlank()} ?: app.title
            if(title==app.title)app else {
                renamed=true
                val base=if(Build.VERSION.SDK_INT>=29&&title.any{it.code>255})
                    runCatching{transliterator?.transliterate(title)}.getOrNull()?:title else title
                app.copy(title=title,sort=base.uppercase(Locale.ROOT).replace(" ",""))
            }
        }
        names=if(renamed)entries.sortedWith(compareBy({it.section},{it.sort},{it.secondary},{it.id}))else entries
        // LauncherActivityInfo.firstInstallTime may perform a binder call.
        // Read once per package off the UI thread, never in the comparator.
        val entriesNow=home.catalog.apps
        if(addedSource!==entriesNow){
            addedSource=entriesNow
            home.io.execute {
                val ids=entriesNow.asSequence().filter{!it.secondary&&it.activity?.applicationInfo?.flags?.and(ApplicationInfo.FLAG_SYSTEM)==0}
                    .distinctBy{it.pkg}
                    .map{it.id to runCatching{it.activity?.firstInstallTime?:0L}.getOrDefault(0L)}
                    .filter{it.second>0L}.sortedByDescending{it.second}.take(12).map{it.first}.toList()
                home.runOnUiThread {
                    if(!home.isDestroyed&&addedSource===entriesNow&&addedIds!=ids) {
                        addedIds=ids
                        refresh()
                    }
                }
            }
        }
    }

    fun update() {
        source=null
        refresh()
    }
    private fun refresh() {
        rebuildNames()
        faceIds=home.board.rules.faceIds(home.board.tiles)
        val query=search.text.toString().trim()
        rows.clear();sections.clear()
        if(multi){
            fixed=fixedIds()
            selected.retainAll(names.mapTo(HashSet()){it.id})
        }
        empty.text=when {
            query==tr("分身")->tr("没有找到可用的分身。请先在系统设置里开启应用分身。")
            query.isNotEmpty()->tr("没有找到匹配项")
            expanded&&!multi->tr("输入关键词开始搜索")
            else->tr("暂无可显示的应用")
        }
        // Selecting exposes the search field, but keeps the original sections
        // until a query is entered. A search opened explicitly stays a search.
        if(searching||query.isNotEmpty()) {
            categoryStrip.visibility=GONE
            val weatherSearch=SamsungWeather.matches(query)
            val matching=when{
                query.isNotEmpty()->names.filter{app->app.title.contains(query,true)||app.sort.contains(query,true)||
                    weatherSearch&&app.pkg==SamsungWeather.PACKAGE||
                    app.pkg.contains(query,true)||app.secondary&&tr("分身").contains(query,true)}
                !multi&&!config.enabled("showAll")->if(config.show(DrawerSection.USED))history()else emptyList()
                else->names
            }
            val settings=if(!multi&&query.isNotEmpty()&&config.enabled("findSettings"))
                home.settingsMatches(query) else emptyList()
            val work=if(!multi&&query.isNotBlank())workApps.filter{it.title.contains(query,true)}else emptyList()
            if(matching.isNotEmpty()&&(settings.isNotEmpty()||work.isNotEmpty()||contacts.isNotEmpty()))rows.add(Row(tr("应用")))
            if(matching.isNotEmpty()&&!multi&&query.isEmpty()&&!config.enabled("showAll"))rows.add(Row(tr("最近使用")))
            appendApps(matching)
            if(!multi&&weatherSearch&&home.catalog.samsungWeatherWidgetsOnly){
                rows.add(Row(SamsungWeather.widgetTitle,icon=R.drawable.g_widget,open={
                    home.hideKeyboard()
                    home.chooseWidgetsFor(SamsungWeather.PACKAGE)
                }))
            }
            if(work.isNotEmpty()){rows.add(Row(tr("工作应用")));rows.addAll(work)}
            if(settings.isNotEmpty()){
                rows.add(Row(tr("桌面设置")))
                settings.forEach{(title,open)->rows.add(Row(title,icon=R.drawable.g_settings,open=open))}
            }
            if(contacts.isNotEmpty()&&!multi&&query.isNotEmpty()&&config.contactsAllowed()) {
                rows.add(Row(tr("联系人")))
                rows.addAll(contacts)
            }
        }else{
            val ordered=config.order().filter(config::show)
            val separate=DrawerSection.DUAL in ordered
            val all=if(separate)names.filterNot{it.secondary}else names
            val grouped=config.grouping
            for(section in ordered){
                when(section){
                    DrawerSection.ADDED,DrawerSection.USED->{
                        val installed=section==DrawerSection.ADDED
                        val items=if(installed)entriesFor(addedIds) else history()
                        if(items.isEmpty())continue
                        val more=if(installed)expandedAdded else expandedUsed
                        if(items.size<=3)rows.add(Row(section.title))else
                            rows.add(Row(section.title+if(more)"    −" else "    ＋",open={
                                if(installed)expandedAdded=!expandedAdded else expandedUsed=!expandedUsed
                                refresh()
                            }))
                        appendApps(if(more)items else items.take(3))
                    }
                    DrawerSection.WORK->if(!multi&&workApps.isNotEmpty()){
                        rows.add(Row(section.title))
                        rows.addAll(workApps)
                    }
                    DrawerSection.DUAL->{
                        val copies=names.filter{it.secondary}
                        if(copies.isNotEmpty()){rows.add(Row(section.title));appendApps(copies)}
                    }
                    DrawerSection.ALL->{
                        if(rows.isNotEmpty())rows.add(Row(section.title))
                        when(grouped){
                            1->appendApps(all,true)
                            2->{
                                val byName=all.groupBy(config::category)
                                for(name in config.categories()){
                                    val group=byName[name]?:continue
                                    sections[name]=rows.size
                                    rows.add(Row(config.categoryTitle(name)))
                                    appendApps(group)
                                }
                            }
                            else->appendApps(all)
                        }
                    }
                }
            }
            // The settings shortcut can start multi-select with every section hidden.
            if(multi&&rows.isEmpty())appendApps(names)
            categoryStrip.visibility=if(grouped==2&&DrawerSection.ALL in ordered)VISIBLE else GONE
            if(categoryStrip.visibility==VISIBLE)renderCategories()
        }
        refreshSelection()
        if(names.isNotEmpty())pending?.let{pending=null;list.setSelectionFromTop(it.first,it.offset)}
    }

    private fun history()=entriesFor(config.history())
    private fun entriesFor(ids:List<String>):List<AppEntry> {
        if(ids.isEmpty())return emptyList()
        val byId=names.associateBy{it.id}
        return ids.mapNotNull(byId::get)
    }
    private fun appendApps(apps:List<AppEntry>,letters:Boolean=false){
        for(app in apps){
            if(letters && app.section !in sections) {
                sections[app.section]=rows.size
                rows.add(Row(app.section,letter=true))
            }
            rows.add(Row(app.title,app))
        }
    }
    private fun renderCategories(){
        categoryNames.removeAllViews()
        for(name in sections.keys){
            categoryNames.addView(home.label(config.categoryTitle(name),18,home.accentInk).apply {
                pad(10,0);gravity=Gravity.CENTER;isSingleLine=true
                press{sections[name]?.let{list.setSelection(it)}}
            },AUTO,home.dp(48))
        }
    }
    private fun jump(){
        val box=home.column().apply{pad(14,14)}
        val dlg=AlertDialog.Builder(home).setView(box).create()
        "#ABCDEFGHIJKLMNOPQRSTUVWXYZ   ".toList().chunked(5).forEach{chunk->
            box.addView(home.row().apply{
                chunk.forEach{letter->
                    val pos=sections[letter.toString()]
                    val b=home.label(letter.lowercase(),24,home.accentText).apply{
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

    private fun clearContacts(){
        removeCallbacks(findPeople)
        peopleQuery?.cancel();peopleQuery=null
        contacts=emptyList()
    }
    private fun queueContacts(){
        if(searching&&!multi&&config.contactsAllowed()&&search.text.isNotBlank())postDelayed(findPeople,180)
    }
    override fun onWindowFocusChanged(hasWindowFocus:Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if(!hasWindowFocus) {
            workToken++
            if(workApps.isNotEmpty()){workApps=emptyList();refresh()}
        }else if(pageFraction==1f)loadWork()
        if(!searching)return
        if(hasWindowFocus)queueContacts() else {
            clearContacts();refresh()
        }
    }
    private val findPeople=Runnable{
        val q=search.text.toString().trim()
        if(q.any{it!='%'&&it!='_'}&&searching&&!multi&&config.contactsAllowed()&&hasWindowFocus()&&!home.isDestroyed){
            val token=CancellationSignal()
            peopleQuery?.cancel();peopleQuery=token
            home.io.execute {
                val matches=runCatching {
                    val uri=Contacts.CONTENT_URI.buildUpon().appendQueryParameter(android.provider.ContactsContract.LIMIT_PARAM_KEY,"12").build()
                    val data=ArrayList<Row>()
                    home.contentResolver.query(uri,arrayOf(Contacts._ID,Contacts.DISPLAY_NAME_PRIMARY,Contacts.LOOKUP_KEY),
                        Contacts.DISPLAY_NAME_PRIMARY+" LIKE ?",arrayOf("%"+q.replace("%","").replace("_","")+"%"),Contacts.SORT_KEY_PRIMARY,token)?.use { cursor ->
                        while(data.size<12&&cursor.moveToNext()&&!token.isCanceled){
                            val name=cursor.getString(1)?.trim()?.takeIf{it.isNotEmpty()}?:continue
                            val key=cursor.getString(2)?:continue
                            val target=Contacts.getLookupUri(cursor.getLong(0),key)?:continue
                            data.add(Row(name,icon=R.drawable.g_people,open={
                                if(config.contactsAllowed())home.external(Intent(Intent.ACTION_VIEW,target))
                            }))
                        }
                    }
                    data
                }.getOrNull().orEmpty()
                home.runOnUiThread {
                    if(peopleQuery===token&&!home.isDestroyed&&hasWindowFocus()&&config.contactsAllowed()){
                        contacts=matches
                        refresh()
                    }
                }
            }
        }
    }

    private fun loadWork(){
        val token=++workToken
        if(!config.show(DrawerSection.WORK)||Build.VERSION.SDK_INT<35){
            if(workApps.isNotEmpty()){ workApps=emptyList();refresh() }
            return
        }
        val launcher=home.getSystemService(LauncherApps::class.java)?:return
        home.io.execute {
            val records=config.managedProfiles().flatMap{profile->
                runCatching {
                    launcher.getActivityList(null,profile).map { info ->
                        val c=info.componentName
                        Row(info.label.toString(),work=info,open={
                            runCatching{launcher.startMainActivity(c,profile,null,null)}
                                .onSuccess { home.launchedFromHome() }.onFailure{home.toast(tr("工作应用不可用"))}
                        },details={
                            runCatching{launcher.startAppDetailsActivity(c,profile,null,null)}.onFailure{home.toast(tr("工作应用信息不可用"))}
                        })
                    }
                }.getOrNull().orEmpty()
            }.sortedBy{it.title}
            home.runOnUiThread{
                if(!home.isDestroyed&&token==workToken&&(records.isNotEmpty()||workApps.isNotEmpty())) {
                    workApps=records;refresh()
                }
            }
        }
    }
}
