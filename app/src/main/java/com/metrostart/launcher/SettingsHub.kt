package com.metrostart.launcher

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.TextUtils
import android.view.*
import android.widget.*

/** Keep both groups attached, including focused controls, when the window resizes. */
internal class SettingsPair(a:HomeActivity,start:View,end:View?,private val tiles:Boolean=false):LinearLayout(a){
    init {
        orientation=VERTICAL
        isBaselineAligned=false
        addView(start,FILL,AUTO)
        addView(end?:Space(a),FILL,AUTO)
    }

    override fun onMeasure(widthSpec:Int,heightSpec:Int){
        val widthDp=(MeasureSpec.getSize(widthSpec)/resources.displayMetrics.density).toInt()
        val wide=SettingsColumns.fits(widthDp,resources.configuration.fontScale,tiles)
        if(wide!=(orientation==HORIZONTAL)){
            orientation=if(wide)HORIZONTAL else VERTICAL
            for(i in 0..1){
                val params=getChildAt(i).layoutParams as LayoutParams
                params.width=if(wide)0 else FILL
                params.weight=if(wide)1f else 0f
                // Relative margins were resolved before this measurement pass.
                val gap=if(wide && i==1)context.dp(SettingsColumns.GAP_DP) else 0
                params.leftMargin=if(layoutDirection==LAYOUT_DIRECTION_RTL)0 else gap
                params.rightMargin=if(layoutDirection==LAYOUT_DIRECTION_RTL)gap else 0
            }
        }
        super.onMeasure(widthSpec,heightSpec)
    }
}

/** One page per task. The activity retains the actual parent so search and scroll survive Back. */
internal class MetroPanel(val a:HomeActivity,private val title:String) : LinearLayout(a) {
    val bar=a.row()
    private val back=a.symbol(R.drawable.g_back,tr("返回"))
    private val caption=a.label(title,32).apply{pad(9,0);fitLine(16,32)}
    val body=a.column()
    val scroll=ScrollView(a).apply{isVerticalScrollBarEnabled=false;addView(body)}
    var refresh:(()->Unit)?=null
    var status:(()->Unit)?=null
    var permissionResult:((Int)->Unit)?=null
    var consumeBack:(()->Boolean)?=null
    var saveState:(()->Bundle)?=null
    var restoreState:((Bundle)->Unit)?=null
    var guideReturn:((Boolean)->Unit)?=null
    init {
        orientation=VERTICAL
        setBackgroundColor(a.palette.background)
        val inset=maxOf(a.dp(17),(a.resources.displayMetrics.widthPixels-a.dp(660))/2)
        setPadding(inset,0,inset,0)
        bar.addView(back.apply{
            pad(8,8);press{if(consumeBack?.invoke()!=true)a.closePage()}
        },a.dp(44),a.dp(50))
        bar.weight(caption,a.dp(62))
        addView(bar,FILL,a.dp(66))
        addView(scroll,LayoutParams(FILL,0,1f))
        body.setPadding(0,0,0,a.dp(28))
    }
    fun asDetail(){
        back.visibility=GONE
        caption.pad(0,0)
        pad(0,0)
    }
    fun fitTitle(width:Int,shortTitle:String){
        val buttons=(0 until bar.childCount).sumOf{bar.getChildAt(it).layoutParams.width.coerceAtLeast(0)}
        val available=width-paddingLeft-paddingRight-buttons-caption.paddingLeft-caption.paddingRight
        val needed=caption.paint.measureText(title)*caption.autoSizeMinTextSize/caption.textSize
        val text=if(needed>available)shortTitle else title
        if(caption.text!=text)caption.text=text
    }
    fun heading(name:String):TextView {
        return a.label(name,16,a.accentInk).apply{
            setPadding(0,a.dp(14),0,a.dp(6))
            body.addView(this,FILL,AUTO)
        }
    }
    fun info(s:String)=body.addView(a.label(s,14,a.palette.muted).apply{pad(0,8)})

    /** Group an already built page at its section boundary. Keep any introduction full width. */
    fun columnsFrom(first:View,second:View){
        val start=body.indexOfChild(first)
        val middle=body.indexOfChild(second)
        require(start>=0 && middle>start)
        val left=a.column()
        val right=a.column()
        for(i in start until body.childCount){
            val child=body.getChildAt(start)
            body.removeViewAt(start)
            (if(i<middle)left else right).addView(child)
        }
        body.addView(SettingsPair(a,left,right),FILL,AUTO)
    }

    fun entry(title:String,desc:String="",icon:Int=0,mark:String?=null,click:()->Unit):TextView{
        val secondary=a.label(desc,14,a.palette.muted).apply{
            tag=mark;maxLines=2;ellipsize=TextUtils.TruncateAt.END
            if(desc.isBlank())visibility=View.GONE
        }
        body.addView(a.row().apply{
            if(icon!=0)addView(a.symbol(icon).apply{
                setPadding(0,0,a.dp(14),0)
            },a.dp(42),a.dp(28))
            weight(a.column().apply{
                addView(a.label(title,20).apply{
                    maxLines=2;ellipsize=TextUtils.TruncateAt.END
                })
                addView(secondary)
            })
            addView(a.symbol(R.drawable.g_chev).apply{pad(4,2)},a.dp(24),a.dp(22))
            pad(0,9)
            minimumHeight=a.dp(51);press(click)
        })
        return secondary
    }
}
internal enum class SettingsSection {
    TILES, TILE_APPS, TILE_DEFAULTS, MOTION, APPEARANCE, DRAWER, LANGUAGES, ICONS, ORGANIZE, ACTIVATION, PERMISSIONS,
    FOOTER, DEFAULT_HOME, NAVIGATION, GESTURES, PREVIEWS, LISTENER, GUIDE, HOME_HELP, GESTURE_HELP, RESET, LAYOUT;

    companion object {
        fun tiles(tab:Int)=when(tab){1->TILE_APPS;2->TILE_DEFAULTS;else->TILES}
    }

    fun create(a:HomeActivity,embedded:Boolean):View = with(a){
        val page=when(this@SettingsSection){
            TILES->tileCenter()
            TILE_APPS->tileCenter(1)
            TILE_DEFAULTS->tileCenter(2)
            MOTION->motionSettings()
            APPEARANCE->appearanceSettings()
            DRAWER->drawerPanel()
            LANGUAGES->languageSettings()
            ICONS->IconGallery(a,null,embedded=embedded)
            ORGANIZE->organizeSettings()
            ACTIVATION->activationPanel()
            PERMISSIONS->permissionCenter()
            FOOTER->footerSettings()
            DEFAULT_HOME->defaultHomePanel()
            NAVIGATION->if(compatibleOS&&!useGestures&&!NavigationBar(a).pending()&&!hasNavGrant)
                defaultHomePanel(navigationOnly=true) else gestureSettings()
            GESTURES->gestureSettings()
            PREVIEWS->previewSettings()
            LISTENER->listenerSettings()
            GUIDE,HOME_HELP,GESTURE_HELP->instructions(this@SettingsSection)
            RESET->resetSettings()
            LAYOUT->settingsLayout()
        }
        page.tag=this@SettingsSection
        if(embedded && page is MetroPanel)page.asDetail()
        page
    }
}

private data class Destination(val group:String,val name:String,val detail:String,val icon:Int,
                               val tag:String?=null,val section:SettingsSection?=null,
                               val summary:String="",val launch:()->Unit)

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
    fun item(group:String,title:String,detail:String,icon:Int,go:()->Unit){
        add(Destination(group,title,detail,icon,launch=go))
    }
    fun section(group:String,title:String,detail:String,icon:Int,page:SettingsSection,summary:String="",tag:String?=null){
        add(Destination(group,title,detail,icon,tag,page,if(tag==null)summary else detail){openSetting(page)})
    }
    section(tr("开始屏幕"),tr("磁贴"),tr("外观、内置磁贴与单独定制"),R.drawable.g_cells,SettingsSection.TILES)
    section(tr("开始屏幕"),tr("固定与整理"),tr("批量固定、文件夹、聚合与小组件"),R.drawable.g_pin,SettingsSection.ORGANIZE)
    section(tr("开始屏幕"),tr("应用列表"),tr("排列、分组、搜索和快捷操作"),R.drawable.g_apps,SettingsSection.DRAWER)
    if (boardFormat.tablet || prefs.contains(BoardLayout.LANDSCAPE.key)) {
        val title = tr("横屏底部按钮")
        val choices = listOf(tr("自动隐藏"), tr("常显"))
        val selected = if (prefs.getBoolean(PIN_FOOTER, false)) 1 else 0
        val detail = if (selected == 0) choices[0] + " · " + tr("上滑显示「设置」和「所有应用」，下滑收起。")
            else choices[1] + " · " + tr("桌面设置") + " / " + tr("所有应用")
        section(tr("开始屏幕"),title,detail,R.drawable.g_footer,SettingsSection.FOOTER,choices[selected])
    }
    section(tr("个性化"),tr("颜色与壁纸"),tr("深浅模式、自定义主题色、磁贴透景和透明度"),R.drawable.g_theme,SettingsSection.APPEARANCE)
    section(tr("个性化"),tr("Metro 图标库"),tr("图标包")+" · "+tr("自动匹配、自定义图片或分层图标"),R.drawable.g_photo,SettingsSection.ICONS)
    section(tr("个性化"),tr("动画"),tr("应用启动、页面切换与动态磁贴"),R.drawable.g_motion,SettingsSection.MOTION)
    section(tr("系统"),tr("默认桌面"),homeCaption(),R.drawable.g_home,SettingsSection.DEFAULT_HOME,tag="homeStatus")
    section(tr("系统"),if(compatibleOS)tr("手势导航") else tr("手势兼容模式"),gestureStatus(),R.drawable.g_swipe,SettingsSection.NAVIGATION,tag="gestureStatus")
    section(tr("系统"),tr("增强服务"),tr("分屏、小窗、无线 ADB 和 Shizuku"),R.drawable.g_widget,SettingsSection.ACTIVATION,tr("分屏")+" · "+tr("小窗"))
    val language=languageCaption()
    section(tr("系统"),if (I18n.locale.language=="zh") tr("语言")+" / Language" else tr("语言"),language,R.drawable.g_language,SettingsSection.LANGUAGES,language)
    section(tr("数据与权限"),tr("磁贴通知预览"),previewStatus(),R.drawable.g_bell,SettingsSection.PREVIEWS,tag="previewStatus")
    section(tr("数据与权限"),tr("权限与数据来源"),tr("人脉、照片、日历、通知与位置"),R.drawable.g_privacy,SettingsSection.PERMISSIONS)
    section(tr("帮助与管理"),tr("使用指南"),tr("桌面手势、应用分身与常见问题"),R.drawable.g_help,SettingsSection.GUIDE)
    section(tr("帮助与管理"),tr("恢复初始布局"),tr("保留应用和个性化设置"),R.drawable.g_reset,SettingsSection.RESET)
    if(more){
        item(tr("个性化"),tr("调整壁纸位置"),tr("颜色与壁纸"),R.drawable.g_edit){
            if(prefs.getString("wall","").isNullOrBlank())pickPictures(true) else editWallpaper()
        }
        section(tr("个性化"),tr("隐藏状态栏"),tr("颜色与壁纸 · 仅在 Metro 桌面内生效"),R.drawable.g_theme,SettingsSection.APPEARANCE)
        item(tr("磁贴"),tr("人脉头像"),tr("照片、名字首字、布局、收藏和通讯录"),R.drawable.g_people){customizeApp("people")}
        item(tr("磁贴"),tr("照片轮播"),tr("相册和图片来源"),R.drawable.g_photo){album.options()}
        item(tr("磁贴"),tr("日历日程"),tr("读取本机日历"),R.drawable.g_calendar){deviceData.manageCalendar()}
        item(tr("磁贴"),tr("日历自填提醒"),tr("无日程时展示"),R.drawable.g_calendar){memo(true)}
        item(tr("磁贴"),tr("天气磁贴"),tr("和风天气、城市、定位、API 配置"),R.drawable.g_weather){weatherSettings()}
        item(tr("磁贴"),tr("指定磁贴打开的应用"),tr("选择默认应用"),R.drawable.g_apps){manageAppLinks()}
        section(tr("数据与权限"),tr("通知与音乐"),tr("通知使用权和播放控制"),R.drawable.g_music,SettingsSection.LISTENER)
        item(tr("动效"),tr("动态磁贴动画"),tr("翻转、探出、卡片滑动、淡变与缩放"),R.drawable.g_clock){globalLiveStyle()}
        section(tr("动效"),tr("动画速度"),tr("整体、启动、页面、跟随系统与减少动态效果"),R.drawable.g_swipe,SettingsSection.MOTION)
        item(tr("开始屏幕"),tr("批量固定应用"),tr("多选添加到桌面"),R.drawable.g_apps){batchMode()}
        item(tr("开始屏幕"),tr("自动布局"),tr("固定与整理")+" · "+tr("随机布局"),R.drawable.g_cells){autoLayout()}
        section(tr("开始屏幕"),tr("在桌面展开文件夹"),tr("固定与整理"),R.drawable.g_files,SettingsSection.ORGANIZE)
        item(tr("开始屏幕"),tr("新建文件夹"),tr("合并多个应用"),R.drawable.g_files){createGroup(false)}
        item(tr("开始屏幕"),tr("新建聚合磁贴"),tr("立方体，最多六个应用"),R.drawable.g_cells){createGroup(true)}
        item(tr("开始屏幕"),tr("固定内置磁贴"),tr("添加缺少的系统磁贴"),R.drawable.g_pin){pinBuiltins()}
        item(tr("开始屏幕"),tr("添加 Android 小组件"),tr("按应用浏览或搜索小组件"),R.drawable.g_widget){widgets.choose()}
        item(tr("开始屏幕"),tr("编辑开始屏幕"),tr("整理、移动和调整大小"),R.drawable.g_edit){home();board.edit()}
        section(tr("开始屏幕"),tr("应用分组"),tr("类别、按名称首字母、最近添加、最近使用、应用分身、板块排序"),R.drawable.g_apps,SettingsSection.DRAWER)
        section(tr("开始屏幕"),tr("应用列表图标样式"),tr("统一主题色、跟随磁贴外观、原始应用图标"),R.drawable.g_apps,SettingsSection.DRAWER)
        section(tr("个性化"),tr("图标大小"),tr("Metro 图标库")+" · "+tr("原始应用图标"),R.drawable.g_photo,SettingsSection.ICONS)
        section(tr("动效"),tr("按压磁贴时倾斜"),tr("按下、触摸、下沉"),R.drawable.g_swipe,SettingsSection.MOTION)
        section(tr("开始屏幕"),tr("搜索位置"),tr("顶部搜索栏、左上、左下、下拉搜索、搜索联系人姓名"),R.drawable.g_find,SettingsSection.DRAWER)
        section(tr("动效"),tr("应用启动动画"),tr("Turnstile 波浪、缩放、单块翻转、回到桌面、页面切换"),R.drawable.g_swipe,SettingsSection.MOTION)
        section(tr("动效"),tr("减少动态效果"),tr("禁用旋转、改用淡变、系统动画速度"),R.drawable.g_swipe,SettingsSection.MOTION)
        section(tr("动效"),tr("编辑时轻微摆动"),tr("天气动画、音乐封面动画"),R.drawable.g_edit,SettingsSection.MOTION)
        section(tr("开始屏幕"),tr("磁贴背景"),tr("全局默认、原色、分层图标背景、透明、标签名称"),R.drawable.g_theme,SettingsSection.TILE_DEFAULTS)
        section(tr("开始屏幕"),tr("磁贴背景图片"),tr("单块磁贴的图片、透明度、遮罩、饱和度与模糊"),R.drawable.g_photo,SettingsSection.TILE_APPS)
        section(tr("个性化"),tr("设置布局"),tr("按类别或简单列表显示"),R.drawable.g_settings,SettingsSection.LAYOUT)
    }
}
private fun HomeActivity.matches(query:String)=settingsDestinations(true)
    .filter{(it.name+it.detail+it.group).contains(query.trim(),true)}
    .sortedByDescending{it.name.contains(query.trim(),true)}
internal fun HomeActivity.settingsMatches(query:String):List<Pair<String,()->Unit>> =
    if(query.isBlank())emptyList() else matches(query).map{it.name to it.launch}

private fun HomeActivity.choicePage(title:String,key:String,off:Pair<String,String>,on:Pair<String,String>,
                                    changed:()->Unit={}):MetroPanel{
    val page=MetroPanel(this,title)
    val buttons=RadioGroup(this).apply{orientation=LinearLayout.VERTICAL}
    val offId=View.generateViewId()
    val onId=View.generateViewId()
    fun choice(optionId:Int,content:Pair<String,String>){
        val option=RadioButton(this).apply{
            id=optionId
            text=content.first
            textSize=19f
            minimumHeight=dp(52)
            setTextColor(palette.foreground)
        }
        buttons.addView(option,FILL,AUTO)
        buttons.addView(label(content.second,15,palette.muted).apply{
            setPadding(dp(33),0,0,dp(14))
            press{buttons.check(option.id)}
        },FILL,AUTO)
    }
    choice(offId,off)
    choice(onId,on)
    buttons.check(if(prefs.getBoolean(key,false))onId else offId)
    buttons.setOnCheckedChangeListener{_,id->
        prefs.edit().putBoolean(key,id==onId).apply()
        changed()
        refreshSettingsMenu()
    }
    page.body.addView(buttons,FILL,AUTO)
    return page
}

private fun HomeActivity.footerSettings()=choicePage(tr("横屏底部按钮"),PIN_FOOTER,
    tr("自动隐藏") to tr("上滑显示「设置」和「所有应用」，下滑收起。"),
    tr("常显") to tr("桌面设置")+" / "+tr("所有应用")){
    board.configureFooter()
}

private fun HomeActivity.settingsLayout():MetroPanel{
    val entries=settingsDestinations(false)
    val groups=entries.map{it.group}.distinct()
    return choicePage(tr("设置布局"),"plainSettings",
        tr("按类别分组") to groups.joinToString(" · "),
        tr("简单列表") to entries.take(4).joinToString(" · ",postfix=" …"){it.name})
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

internal data class SettingsPosition(val query:String,val menuY:Int,val pages:List<SettingPage>)

// Store only page data. A nested page can move between the phone stack and
// tablet pane on rotation, without keeping listeners or the old activity alive.
internal data class SettingPage(val section:SettingsSection,val scrollY:Int=0,val state:Bundle?=null){
    fun restore(page:View){
        if(page !is MetroPanel)return
        state?.let{page.restoreState?.invoke(it)}
        if(page.scroll.parent!=null)page.scroll.post{page.scroll.scrollTo(0,scrollY)}
    }
}

internal fun View.settingPage():SettingPage?{
    val section=tag as? SettingsSection?:return null
    val panel=this as? MetroPanel
    return SettingPage(section,panel?.scroll?.scrollY?:0,panel?.saveState?.invoke())
}

/** Only the current detail is attached. Editors pushed on top still use the normal page stack. */
internal class SettingsHub(private val home:HomeActivity, saved:SettingsPosition?):LinearLayout(home) {
    val menu=MetroPanel(home,tr("桌面设置"))
    private val field=home.searchField(tr("搜索设置"))
    private val split=home.boardFormat.tablet && home.boardFormat.horizontal
    private var selectedRow:View?=null
    private val heads=linkedMapOf<String,View>()
    private val trail=java.util.ArrayDeque<SettingPage>()
    var detail:View?=null
        private set

    init {
        setBackgroundColor(home.palette.background)
        menu.bar.addView(home.symbol(R.drawable.g_apps,tr("设置布局")).apply{
            pad(10,10);press{select(SettingsSection.LAYOUT,nested=true)}
        },home.dp(48),home.dp(48))
        menu.search(field)
        if(saved!=null)field.setText(saved.query)
        field.onQuery{query->
            populate()
            menu.scroll.scrollTo(0,0)
            if(query.isEmpty())restoreMenu(0)
        }
        menu.refresh={populate()}
        if(split){
            addView(menu,0,FILL)
            addView(View(home).apply{setBackgroundColor(home.palette.disabled)},home.dp(1),FILL)
            val pages=saved?.pages.orEmpty()
            trail.addAll(pages.dropLast(1))
            val initial=pages.lastOrNull()?.section?:SettingsSection.TILES
            attachDetail(initial)
            val clearQuery=menu.consumeBack
            menu.consumeBack={
                when{
                    (detail as? MetroPanel)?.consumeBack?.invoke()==true->true
                    trail.isNotEmpty()->{
                        val previous=trail.removeLast()
                        home.hideKeyboard()
                        attachDetail(previous.section)
                        home.refreshVisiblePage()
                        restoreMenu(menu.scroll.scrollY)
                        previous.restore(requireNotNull(detail))
                        home.animatePage(requireNotNull(detail),back=true)
                        true
                    }
                    else->clearQuery?.invoke()==true
                }
            }
        }else addView(menu,FILL,FILL)
    }

    // Insets, a taskbar and window resizing can change the actual width without
    // changing the board's lane count. Keep these margins local to the settings view.
    override fun onMeasure(widthSpec:Int,heightSpec:Int){
        val width=MeasureSpec.getSize(widthSpec)
        if(split){
            val widthDp=(width/resources.displayMetrics.density).toInt()
            val menuDp=home.boardFormat.settingsMenuDp(widthDp)
            menu.layoutParams.width=home.dp(menuDp)
            menu.pad(if(menuDp<300)10 else 16,0)
            val gap=home.dp(maxOf((widthDp/36).coerceIn(16,32),(widthDp-menuDp-960)/2))
            (detail?.layoutParams as? LayoutParams)?.setMargins(gap,0,gap,0)
        }
        menu.fitTitle(if(split)menu.layoutParams.width else width,tr("设置"))
        super.onMeasure(widthSpec,heightSpec)
    }

    private fun attachDetail(section:SettingsSection){
        detail?.let{removeView(it)}
        val page=section.create(home,embedded=true)
        addView(page,LayoutParams(0,FILL,1f))
        detail=page
    }

    fun restoreMenu(y:Int){
        menu.scroll.post{
            val row=selectedRow
            val target=when{
                row==null->y
                row.top<y->row.top
                row.bottom>y+menu.scroll.height->row.bottom-menu.scroll.height
                else->y
            }
            menu.scroll.scrollTo(0,target)
        }
    }

    // Category jumps only scroll the index. Keep the active editor and its back stack intact.
    private fun showCategories(anchor:View){
        home.hideKeyboard()
        val popup=PopupMenu(home,anchor,Gravity.START)
        for((name,header) in heads){
            popup.menu.add(name).setOnMenuItemClickListener{
                menu.scroll.smoothScrollTo(0,header.top)
                true
            }
        }
        popup.show()
    }

    fun select(section:SettingsSection,nested:Boolean=false){
        if(!split){
            home.showPage(section.create(home,embedded=false))
            return
        }
        home.hideKeyboard()
        requestFocus()
        if(!nested)trail.clear()
        if(detail?.tag==section)return
        if(nested)detail?.settingPage()?.let{trail.addLast(it)}
        attachDetail(section)
        home.refreshVisiblePage()
        if(nested || section==SettingsSection.HOME_HELP || section==SettingsSection.GESTURE_HELP)
            restoreMenu(menu.scroll.scrollY)
        home.animatePage(requireNotNull(detail))
    }

    private fun category(title:String)=with(home){
        row().apply{
            val edge=if(split)dp(14) else 0
            setPadding(edge,dp(11),0,dp(3))
            minimumHeight=dp(44)
            addView(label(title,15,accentInk).apply{
                typeface=android.graphics.Typeface.create("sans-serif-medium",0)
            })
            addView(symbol(R.drawable.g_chev).apply{
                setColorFilter(accentInk);rotation=90f
            },dp(22),dp(15))
            contentDescription=title+" · "+tr("跳至分类")
            if(android.os.Build.VERSION.SDK_INT>=28)isAccessibilityHeading=true
            press{showCategories(this)}
        }
    }

    private fun navigationRow(d:Destination,summary:String,selected:Boolean)=with(home){
        row().apply{
            isSelected=selected
            minimumHeight=dp(if(split)48 else 54)
            if(split){
                if(selected)setBackgroundColor((accentInk and 0x00ffffff) or 0x19000000)
                addView(View(home).apply{if(selected)setBackgroundColor(accentInk)},dp(4),dp(26))
            }
            val size=if(split)22 else 25
            val left=if(split)10 else 0
            addView(symbol(d.icon).apply{
                setColorFilter(if(selected)accentInk else palette.muted)
                setPadding(dp(left),0,dp(14),0)
            },dp(left+size+14),dp(size))
            weight(column().apply{
                pad(0,if(summary.isEmpty())5 else 8)
                addView(label(d.name,if(split)17 else 19,if(selected)accentInk else palette.foreground))
                if(summary.isNotEmpty())addView(label(summary,if(split)13 else 14,palette.muted).apply{
                    tag=d.tag
                })
            })
            when(d.tag){
                "gestureStatus","homeStatus"->{
                    val topic=if(d.tag=="gestureStatus") SettingsSection.GESTURE_HELP else SettingsSection.HOME_HELP
                    addView(helpButton(d.name){select(topic)},dp(48),dp(48))
                }
                else->if(!split)addView(symbol(R.drawable.g_chev).apply{
                    setColorFilter(palette.muted)
                },dp(20),dp(16))
            }
            if(split)setPadding(0,0,dp(8),0)
            press{hideKeyboard();d.launch()}
        }
    }

    private fun populate()=with(home){
        val q=field.text.toString().trim()
        val all=if(q.isEmpty())settingsDestinations(false)else matches(q)
        val plain=prefs.getBoolean("plainSettings",false)
        val active=when(val current=detail?.tag){
            SettingsSection.TILE_APPS,SettingsSection.TILE_DEFAULTS->SettingsSection.TILES
            SettingsSection.GESTURES->SettingsSection.NAVIGATION
            SettingsSection.LISTENER->trail.peekLast()?.section?:SettingsSection.PERMISSIONS
            SettingsSection.HOME_HELP,SettingsSection.GESTURE_HELP->SettingsSection.GUIDE
            else->current
        }
        menu.body.removeAllViews()
        selectedRow=null
        heads.clear()
        if(q.isNotEmpty())menu.heading(if(all.isEmpty())tr("找不到相关设置") else tr("搜索结果 · {0}", all.size))
        for(d in all){
            if(!plain && q.isEmpty() && d.group !in heads){
                val header=category(d.group)
                heads[d.group]=header
                menu.body.addView(header,FILL,AUTO)
            }
            val selected=split && q.isEmpty() && d.section==active
            val summary=when{
                q.isNotEmpty()->d.detail
                plain->""
                else->d.summary
            }
            val row=navigationRow(d,summary,selected)
            if(selected)selectedRow=row
            menu.body.addView(row,FILL,AUTO)
        }
        if(q.isEmpty())menu.info("Metro Launcher   "+packageManager.getPackageInfo(packageName,0).versionName)
    }

    fun position()=SettingsPosition(field.text.toString(),menu.scroll.scrollY,trail+listOfNotNull(detail?.settingPage()))
}

internal fun HomeActivity.settings(saved:SettingsPosition?=null) {
    val hub=SettingsHub(this,saved)
    showPage(hub,animate=saved==null)
    if(saved==null)return
    hub.restoreMenu(saved.menuY)
    val detail=hub.detail
    if(detail!=null)saved.pages.lastOrNull()?.restore(detail)
    else for(item in saved.pages){
        val page=item.section.create(this,embedded=false)
        showPage(page,animate=false)
        item.restore(page)
    }
}

private fun HomeActivity.organizeSettings():MetroPanel{
    val p=MetroPanel(this,tr("固定与整理"))
    val add=p.heading(tr("添加"))
    p.entry(tr("批量固定应用"),tr("从应用列表一次选择多个"),R.drawable.g_apps){batchMode()}
    p.entry(tr("固定内置磁贴"),tr("把移除的系统磁贴添加回来"),R.drawable.g_pin){pinBuiltins()}
    p.entry(tr("添加 Android 小组件"),tr("按应用浏览或搜索小组件"),R.drawable.g_widget){widgets.choose()}
    val arrange=p.heading(tr("整理"))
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
    p.columnsFrom(add,arrange)
    return p
}

private fun HomeActivity.permissionCenter():MetroPanel{
    val p=MetroPanel(this,tr("权限与数据来源"))
    p.info(tr("需要时再开启。关闭某项后，仍能用磁贴打开对应应用。"))
    val local=p.heading(tr("本机数据"))
    val contacts=p.entry(tr("人脉头像"),"…",R.drawable.g_people){deviceData.manageContacts()}
    val search=p.entry(tr("联系人搜索"),"…",R.drawable.g_find){openSetting(SettingsSection.DRAWER)}
    val calendar=p.entry(tr("日历日程"),"…",R.drawable.g_calendar){deviceData.manageCalendar()}
    val photos=p.entry(tr("照片轮播"),"…",R.drawable.g_photo){album.options()}
    val notification=p.entry(tr("通知与音乐"),"…",R.drawable.g_bell,"listenerStatus"){authorize()}
    val weatherHeading=p.heading(tr("天气"))
    val location=p.entry(tr("当前位置"),"…",R.drawable.g_weather){weatherSettings()}
    val weatherInfo=p.entry(tr("和风天气"),"…",R.drawable.g_settings,"weatherStatus"){weatherSettings()}
    p.columnsFrom(local,weatherHeading)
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
    return p
}

internal fun HomeActivity.globalLiveStyle(){
    livePicker(prefs.getString("liveStyle","flip")?:"flip"){
        prefs.edit().putString("liveStyle",it).apply()
        refreshCatalogFaces()
        refreshVisiblePage()
    }
}
