package com.metrostart.launcher

import android.Manifest
import android.content.pm.PackageManager
import android.text.TextUtils
import android.view.*
import android.widget.*

/** One page per task. The activity retains the actual parent so search and scroll survive Back. */
internal class MetroPanel(val a:HomeActivity,title:String) : LinearLayout(a) {
    val bar=a.row()
    val body=a.column()
    val scroll=ScrollView(a).apply{isVerticalScrollBarEnabled=false;addView(body)}
    var refresh:(()->Unit)?=null
    var status:(()->Unit)?=null
    var consumeBack:(()->Boolean)?=null
    init {
        orientation=VERTICAL
        setBackgroundColor(a.palette.background)
        val inset=maxOf(a.dp(17),(a.resources.displayMetrics.widthPixels-a.dp(660))/2)
        setPadding(inset,0,inset,0)
        bar.addView(a.symbol(R.drawable.g_back,tr("返回")).apply{
            pad(8,8);press{if(consumeBack?.invoke()!=true)a.closePage()}
        },a.dp(44),a.dp(50))
        bar.weight(a.label(title,32).apply{pad(9,0);fitLine(16,32)},a.dp(62))
        addView(bar,FILL,a.dp(66))
        addView(scroll,LayoutParams(FILL,0,1f))
        body.setPadding(0,0,0,a.dp(28))
    }
    fun heading(name:String,action:(()->Unit)?=null):TextView {
        return a.label(if(action!=null)"$name  ﹀" else name,16,a.accentInk).apply{
            setPadding(0,a.dp(14),0,a.dp(6))
            if(action!=null)press(action)
            body.addView(this,FILL,AUTO)
        }
    }
    fun info(s:String)=body.addView(a.label(s,14,a.palette.muted).apply{pad(0,8)})
    fun entry(title:String,desc:String="",icon:Int=0,mark:String?=null,click:()->Unit):TextView{
        val secondary=a.label(desc,14,a.palette.muted).apply{
            tag=mark;maxLines=2;ellipsize=TextUtils.TruncateAt.END
            if(desc.isBlank())visibility=View.GONE
        }
        body.addView(a.row().apply{
            if(icon!=0)addView(a.symbol(icon).apply{setPadding(0,0,a.dp(14),0)},a.dp(42),a.dp(28))
            weight(a.column().apply{
                addView(a.label(title,20).apply{maxLines=2;ellipsize=TextUtils.TruncateAt.END})
                addView(secondary)
            })
            if(mark=="gestureStatus" || mark=="homeStatus"){
                val help=if(mark=="gestureStatus")a::gestureHelp else a::homeHelp
                addView(a.helpButton(title,help),a.dp(46),a.dp(46))
            }
            addView(a.symbol(R.drawable.g_chev).apply{pad(4,2)},a.dp(24),a.dp(22))
            pad(0,9);minimumHeight=a.dp(51);press(click)
        })
        return secondary
    }
}
private data class Destination(val group:String,val name:String,val detail:String,val icon:Int,
                               val tag:String?=null,val launch:()->Unit)

private fun HomeActivity.openNavigation(){
    if(compatibleOS&&!useGestures&&!NavigationBar(this).pending()&&!hasNavGrant)defaultHome(navigationOnly=true)
    else gestureSettings()
}
internal fun HomeActivity.manageAppLinks(){
    val ids=assignable.toList()
    choose(tr("指定打开的应用"),ids.map{catalog.label(it)+"　"+catalog.destination(it)}){bind(ids[it])}
}
private fun HomeActivity.batchMode(){
    dismissPages()
    pages.go(true,false)
    pages.apps.setSelecting(true)
}
private fun HomeActivity.settingsDestinations(more:Boolean):List<Destination> = buildList {
    fun item(group:String,title:String,detail:String,icon:Int,tag:String?=null,go:()->Unit){
        add(Destination(group,title,detail,icon,tag,go))
    }
    item(tr("个性化"),tr("磁贴"),tr("外观、内置磁贴与单独定制"),R.drawable.g_cells){tileCenter()}
    item(tr("个性化"),tr("动画"),tr("应用启动、页面切换与动态磁贴"),R.drawable.g_swipe){motionSettings()}
    item(tr("个性化"),tr("颜色与壁纸"),tr("深浅模式、自定义主题色、磁贴透景和透明度"),R.drawable.g_theme){appearanceSettings()}
    item(tr("个性化"),tr("应用列表"),tr("排列、分组、搜索和快捷操作"),R.drawable.g_apps){drawerSettings()}
    item(tr("个性化"),if (I18n.locale.language=="zh") tr("语言")+" / Language" else tr("语言"),languageCaption(),R.drawable.g_web){languageSettings()}
    item(tr("个性化"),tr("Metro 图标库"),tr("图标包")+" · "+tr("自动匹配、自定义图片或分层图标"),R.drawable.g_photo){iconLibrary()}
    item(tr("开始屏幕"),tr("固定与整理"),tr("批量固定、文件夹、聚合与小组件"),R.drawable.g_pin){organizeSettings()}
    item(tr("开始屏幕"),tr("默认桌面"),homeCaption(),R.drawable.g_home,"homeStatus"){defaultHome()}
    item(tr("开始屏幕"),if(compatibleOS)tr("手势导航") else tr("手势兼容模式"),gestureStatus(),R.drawable.g_swipe,"gestureStatus"){openNavigation()}
    item(tr("数据与权限"),tr("权限与数据来源"),tr("人脉、照片、日历、通知与位置"),R.drawable.g_people){permissionCenter()}
    item(tr("数据与权限"),tr("磁贴通知预览"),previewStatus(),R.drawable.g_bell,"previewStatus"){previewSettings()}
    item(tr("帮助与管理"),tr("使用指南"),tr("桌面手势、应用分身与常见问题"),R.drawable.g_help){instructions()}
    item(tr("帮助与管理"),tr("恢复初始布局"),tr("保留应用和个性化设置"),R.drawable.g_reset){resetPrompt()}
    if(more){
        item(tr("个性化"),tr("调整壁纸位置"),tr("颜色与壁纸"),R.drawable.g_edit){
            if(prefs.getString("wall","").isNullOrBlank())pickPictures(true) else editWallpaper()
        }
        item(tr("个性化"),tr("隐藏状态栏"),tr("颜色与壁纸 · 仅在 Metro 桌面内生效"),R.drawable.g_theme){appearanceSettings()}
        item(tr("磁贴"),tr("人脉头像"),tr("照片、名字首字、布局、收藏和通讯录"),R.drawable.g_people){customizeApp("people")}
        item(tr("磁贴"),tr("照片轮播"),tr("相册和图片来源"),R.drawable.g_photo){album.options()}
        item(tr("磁贴"),tr("日历日程"),tr("读取本机日历"),R.drawable.g_calendar){deviceData.manageCalendar()}
        item(tr("磁贴"),tr("日历自填提醒"),tr("无日程时展示"),R.drawable.g_calendar){memo(true)}
        item(tr("磁贴"),tr("天气磁贴"),tr("和风天气、城市、定位、API 配置"),R.drawable.g_weather){weatherSettings()}
        item(tr("磁贴"),tr("指定磁贴打开的应用"),tr("选择默认应用"),R.drawable.g_apps){manageAppLinks()}
        item(tr("数据与权限"),tr("通知与音乐"),tr("通知使用权和播放控制"),R.drawable.g_music){authorize()}
        item(tr("动效"),tr("动态磁贴动画"),tr("翻转、探出、卡片滑动、淡变与缩放"),R.drawable.g_clock){globalLiveStyle()}
        item(tr("动效"),tr("动画速度"),tr("整体、启动、页面、跟随系统与减少动态效果"),R.drawable.g_swipe){motionSettings()}
        item(tr("开始屏幕"),tr("批量固定应用"),tr("多选添加到桌面"),R.drawable.g_apps){batchMode()}
        item(tr("开始屏幕"),tr("自动布局"),tr("固定与整理")+" · "+tr("随机布局"),R.drawable.g_cells){autoLayout()}
        item(tr("开始屏幕"),tr("在桌面展开文件夹"),tr("固定与整理"),R.drawable.g_files){organizeSettings()}
        item(tr("开始屏幕"),tr("新建文件夹"),tr("合并多个应用"),R.drawable.g_files){createGroup(false)}
        item(tr("开始屏幕"),tr("新建聚合磁贴"),tr("立方体，最多六个应用"),R.drawable.g_cells){createGroup(true)}
        item(tr("开始屏幕"),tr("固定内置磁贴"),tr("添加缺少的系统磁贴"),R.drawable.g_pin){pinBuiltins()}
        item(tr("开始屏幕"),tr("添加 Android 小组件"),tr("按应用浏览或搜索小组件"),R.drawable.g_widget){widgets.choose()}
        item(tr("开始屏幕"),tr("编辑开始屏幕"),tr("整理、移动和调整大小"),R.drawable.g_edit){home();board.edit()}
        item(tr("个性化"),tr("应用分组"),tr("类别、按名称首字母、最近添加、最近使用、应用分身、板块排序"),R.drawable.g_apps){drawerSettings()}
        item(tr("个性化"),tr("应用列表图标样式"),tr("统一主题色、跟随磁贴外观、原始应用图标"),R.drawable.g_apps){drawerSettings()}
        item(tr("动效"),tr("按压磁贴时倾斜"),tr("按下、触摸、下沉"),R.drawable.g_swipe){motionSettings()}
        item(tr("个性化"),tr("搜索位置"),tr("顶部搜索栏、左上、左下、下拉搜索、搜索联系人姓名"),R.drawable.g_find){drawerSettings()}
        item(tr("动效"),tr("应用启动动画"),tr("Turnstile 波浪、缩放、单块翻转、回到桌面、页面切换"),R.drawable.g_swipe){motionSettings()}
        item(tr("动效"),tr("减少动态效果"),tr("禁用旋转、改用淡变、系统动画速度"),R.drawable.g_swipe){motionSettings()}
        item(tr("动效"),tr("编辑时轻微摆动"),tr("天气动画、音乐封面动画"),R.drawable.g_edit){motionSettings()}
        item(tr("个性化"),tr("磁贴背景"),tr("全局默认、原色、分层图标背景、透明、标签名称"),R.drawable.g_theme){tileCenter(2)}
        item(tr("个性化"),tr("磁贴背景图片"),tr("单块磁贴的图片、透明度、遮罩、饱和度与模糊"),R.drawable.g_photo){tileCenter(1)}
        item(tr("个性化"),tr("设置布局"),tr("按类别或简单列表显示"),R.drawable.g_settings){settingsLayout()}
    }
}
private fun HomeActivity.matches(query:String)=settingsDestinations(true)
    .filter{(it.name+it.detail+it.group).contains(query.trim(),true)}
    .sortedByDescending{it.name.contains(query.trim(),true)}
internal fun HomeActivity.settingsMatches(query:String):List<Pair<String,()->Unit>> =
    if(query.isBlank())emptyList() else matches(query).map{it.name to it.launch}

private fun HomeActivity.settingsLayout(){
    choose(tr("设置布局"),listOf(tr("按类别分组"),tr("简单列表"))){i->
        prefs.edit().putBoolean("plainSettings",i==1).apply()
        refreshVisiblePage()
    }
}

internal fun MetroPanel.search(field:EditText) = with(a) {
    val clear=symbol(R.drawable.g_close,tr("清空搜索")).apply{pad(12,12);visibility=View.GONE;press{field.setText("")}}
    this@search.addView(row().apply{
        setBackgroundColor(palette.field)
        addView(symbol(R.drawable.g_find,tr("搜索")).apply{pad(11,11);press{field.requestFocus();getSystemService(android.view.inputmethod.InputMethodManager::class.java).showSoftInput(field,0)}},dp(43),dp(43))
        weight(field,dp(47));addView(clear,dp(44),dp(44))
    },1,LinearLayout.LayoutParams(FILL,dp(47)))
    field.onQuery{clear.visibility=if(field.text.isEmpty())View.GONE else View.VISIBLE}
    consumeBack={if(field.text.isNotEmpty()){field.setText("");hideKeyboard();this@search.requestFocus();true}else false}
}

internal fun HomeActivity.settings(restoreY:Int?=null) {
    val p=MetroPanel(this,tr("桌面设置"))
    val field=searchField(tr("搜索设置"))
    p.bar.addView(symbol(R.drawable.g_apps,tr("设置布局")).apply{pad(10,10);press{settingsLayout()}},dp(48),dp(48))
    p.search(field)
    p.scroll.tag="settingsScroll"
    fun populate(){
        val q=field.text.toString().trim()
        val all=if(q.isEmpty())settingsDestinations(false)else matches(q)
        val plain=prefs.getBoolean("plainSettings",false)
        p.body.removeAllViews()
        val heads=linkedMapOf<String,TextView>()
        if(q.isNotEmpty())p.heading(if(all.isEmpty())tr("找不到相关设置") else tr("搜索结果 · {0}", all.size))
        for(d in all){
            if(!plain && q.isEmpty() && d.group !in heads){
                heads[d.group]=p.heading(d.group){
                    choose(tr("跳至分类"),heads.keys.toList()){i->p.scroll.smoothScrollTo(0,heads.values.elementAt(i).top)}
                }
            }
            p.entry(d.name,if(plain&&q.isEmpty())"" else d.detail,d.icon,d.tag){hideKeyboard();d.launch()}
        }
        if(q.isEmpty())p.info("Metro Launcher   "+packageManager.getPackageInfo(packageName,0).versionName)
    }
    p.refresh={val y=p.scroll.scrollY;populate();p.scroll.post{p.scroll.scrollTo(0,y)}}
    field.onQuery{populate();p.scroll.scrollTo(0,0)}
    showPage(p,restoreY==null)
    if(restoreY!=null)p.scroll.post{p.scroll.scrollTo(0,restoreY)}
}

private fun HomeActivity.organizeSettings(){
    val p=MetroPanel(this,tr("固定与整理"))
    p.heading(tr("添加"))
    p.entry(tr("批量固定应用"),tr("从应用列表一次选择多个"),R.drawable.g_apps){batchMode()}
    p.entry(tr("固定内置磁贴"),tr("把移除的系统磁贴添加回来"),R.drawable.g_pin){pinBuiltins()}
    p.entry(tr("添加 Android 小组件"),tr("按应用浏览或搜索小组件"),R.drawable.g_widget){widgets.choose()}
    p.heading(tr("整理"))
    p.entry(tr("自动布局"),tr("预览并调整所有已固定磁贴的排列和大小"),R.drawable.g_cells){autoLayout()}
    p.entry(tr("编辑开始屏幕"),tr("移动、缩放、撤销和整理"),R.drawable.g_edit){home();board.edit()}
    p.entry(tr("新建文件夹"),tr("一块磁贴收纳多个应用"),R.drawable.g_files){createGroup(false)}
    p.body.addView(Switch(this).apply {
        text=tr("在桌面展开文件夹")
        textSize=19f
        setTextColor(palette.foreground)
        minimumHeight=dp(48)
        switchPadding=dp(12)
        isChecked=inlineFolders
        setOnCheckedChangeListener { _, enabled -> inlineFolders=enabled }
    },FILL,AUTO)
    p.info(tr("开启后在桌面显示 1×1 小磁贴。关闭时在独立页面打开。"))
    p.entry(tr("新建聚合磁贴"),tr("按住再滑动，最多六个应用"),R.drawable.g_cells){createGroup(true)}
    showPage(p)
}

private fun HomeActivity.permissionCenter(){
    val p=MetroPanel(this,tr("权限与数据来源"))
    p.info(tr("需要时再开启。关闭某项后，仍能用磁贴打开对应应用。"))
    p.heading(tr("本机数据"))
    val contacts=p.entry(tr("人脉头像"),"…",R.drawable.g_people){deviceData.manageContacts()}
    val search=p.entry(tr("联系人搜索"),"…",R.drawable.g_find){drawerSettings()}
    val calendar=p.entry(tr("日历日程"),"…",R.drawable.g_calendar){deviceData.manageCalendar()}
    val photos=p.entry(tr("照片轮播"),"…",R.drawable.g_photo){album.options()}
    val notification=p.entry(tr("通知与音乐"),"…",R.drawable.g_bell,"listenerStatus"){authorize()}
    p.heading(tr("天气"))
    val location=p.entry(tr("当前位置"),"…",R.drawable.g_weather){weatherSettings()}
    val weatherInfo=p.entry(tr("和风天气"),"…",R.drawable.g_settings,"weatherStatus"){weatherSettings()}
    fun status(permission:String,key:String)=when{
        checkSelfPermission(permission)!=PackageManager.PERMISSION_GRANTED->tr("未授权")
        prefs.getBoolean(key,false)->tr("已开启")
        else->tr("已授权，未开启")
    }
    p.status={
        contacts.text=deviceData.peopleStatus()
        search.text=if(DrawerOptions(this).contactsAllowed())tr("已开启 · 仅查询匹配的姓名") else tr("已关闭 · 在应用列表中单独开启")
        calendar.text=status(Manifest.permission.READ_CALENDAR,"use.calendarEvents")+tr(" · 下一项日程")
        photos.text=album.status()
        notification.text=listenerStatus()
        location.text=if(weather.hasLocationPermission())tr("已授权大致位置") else tr("未授权 · 可手动选择城市")
        weatherInfo.text=weather.status()
    }
    p.refresh=p.status
    showPage(p)
}

internal fun HomeActivity.globalLiveStyle(){
    livePicker(prefs.getString("liveStyle","flip")?:"flip"){
        prefs.edit().putString("liveStyle",it).apply()
        refreshCatalogFaces()
        refreshVisiblePage()
    }
}
