package com.metrostart.launcher

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Process
import android.os.UserManager
import android.content.pm.LauncherApps
import android.view.*
import android.widget.*
import org.json.JSONArray

internal enum class DrawerSection(private val source:String, val defaultVisible:Boolean=true) {
    ADDED("最近添加"), USED("最近使用",false), WORK("工作应用"), DUAL("应用分身"), ALL("所有应用");
    val title get() = tr(source)
}

internal fun drawerHistory(prefs: android.content.SharedPreferences): List<String> = runCatching {
    val array=JSONArray(prefs.getString("drawer.history","[]"))
    List(array.length()){array.getString(it)}
}.getOrDefault(emptyList())

internal class DrawerOptions(val home:HomeActivity) {
    private val prefs get() = home.prefs
    val grouping get() = prefs.getInt("drawer.group",1).coerceIn(0,2)
    val iconStyle get() = prefs.getInt("drawer.icons",0).coerceIn(0,2)
    val placement get() = prefs.getInt("drawer.search",0).coerceIn(0,2)
    fun enabled(option:String,fallback:Boolean=true) = prefs.getBoolean("drawer.$option",fallback)
    fun show(s:DrawerSection) = enabled(s.name,s.defaultVisible)
    fun order():List<DrawerSection> {
        val saved = prefs.getString("drawer.order","").orEmpty().split(',')
        return DrawerSection.values().sortedBy { saved.indexOf(it.name).takeIf { i -> i>=0 } ?: Int.MAX_VALUE }
    }
    fun contactsAllowed() = enabled("contacts",false) &&
        home.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    private val defaults = listOf("游戏","音频","视频","图像","社交","新闻","地图和导航","效率","无障碍")
    val other = "未分类"
    private fun custom() = prefs.getStringSet("drawer.categories",emptySet()).orEmpty().sorted()
    fun categories() = defaults + custom() + other
    fun categoryTitle(id:String) = if(id in defaults || id==other) tr(id) else id
    fun category(app:AppEntry):String = prefs.getString("drawer.category."+app.statusKey,null)
        ?: defaults.getOrNull(app.activity?.applicationInfo?.category ?: -1) ?: other

    fun moveTo(app:AppEntry) {
        val names = categories()
        home.choose(tr("移至类别"),names.map(::categoryTitle)+tr("＋ 新建类别")) { i ->
            if(i==names.size)createCategory(app) else {
                prefs.edit().putString("drawer.category."+app.statusKey,names[i]).apply()
                home.pages.apps.update()
            }
        }
    }
    private fun createCategory(app:AppEntry?=null) {
        val field = EditText(home).apply { hint=tr("类别名称");setSingleLine(true) }
        val box = home.column().apply { pad(22,6);addView(field) }
        AlertDialog.Builder(home).setTitle(tr("添加类别")).setView(box)
            .setNegativeButton(tr("取消"),null).setPositiveButton(tr("确定")) { _,_ ->
                val name = field.text.toString().trim()
                if(name.isEmpty()||name.length>24)home.toast(tr("请输入 1 至 24 个字符"))
                else if(name in categories())home.toast(tr("已经有这个类别了"))
                else {
                    val edit=prefs.edit().putStringSet("drawer.categories",(custom()+name).toSet())
                    if(app!=null)edit.putString("drawer.category."+app.statusKey,name)
                    edit.apply()
                    home.pages.apps.update()
                }
            }.show()
    }
    fun manageCategories() {
        val names=custom()
        home.choose(tr("管理类别"),listOf(tr("＋ 添加类别"))+names.map{tr("删除「{0}」", it)}) { i ->
            if(i==0)createCategory() else {
                val name=names[i-1]
                AlertDialog.Builder(home).setTitle(tr("删除「{0}」？", name))
                    .setMessage(tr("此类别下的应用将移至「未分类」，不会卸载应用。"))
                    .setNegativeButton(tr("取消"),null).setPositiveButton(tr("删除")) { _,_ ->
                        val edit=prefs.edit().putStringSet("drawer.categories",(names-name).toSet())
                        prefs.all.forEach { (key,value) ->
                            if(key.startsWith("drawer.category.")&&value==name)edit.putString(key,other)
                        }
                        edit.apply()
                        home.pages.apps.update()
                    }.show()
            }
        }
    }
    fun history():List<String> = drawerHistory(prefs)
    fun record(id:String) {
        if(!show(DrawerSection.USED))return
        val app=home.catalog.find(id)?:return
        val recent=(listOf(app.id)+history()).distinct().take(8)
        prefs.edit().putString("drawer.history",JSONArray(recent).toString()).apply()
    }
    fun managedProfiles() = if(Build.VERSION.SDK_INT<35)emptyList() else runCatching {
        val launcher=home.getSystemService(LauncherApps::class.java)!!
        launcher.profiles.filter { it!=Process.myUserHandle() &&
            launcher.getLauncherUserInfo(it)?.userType==UserManager.USER_TYPE_PROFILE_MANAGED }
    }.getOrDefault(emptyList())
}

internal fun HomeActivity.drawerSettings() = showPage(drawerPanel())

internal fun HomeActivity.drawerPanel(): MetroPanel {
    val options=DrawerOptions(this)
    val page=MetroPanel(this,tr("应用列表"))
    val body=page.body
    fun refresh()=pages.apps.applyOptions()
    fun radio(title:String,key:String,values:List<String>,initial:Int) {
        lateinit var info:TextView
        info=page.entry(title,values[initial]) {
            choose(title,values) { index ->
                prefs.edit().putInt("drawer.$key",index).apply()
                info.text=values[index]
                refresh()
            }
        }
    }
    fun toggle(title:String,key:String,desc:String="",default:Boolean=true) {
        body.addView(Switch(this).apply {
            text=title;textSize=18f;setTextColor(palette.foreground);minHeight=dp(52)
            isChecked=options.enabled(key,default)
            if(key=="contacts"){
                tag="drawerContacts"
                isChecked=options.contactsAllowed()
            }
            setOnCheckedChangeListener { button,value ->
                if(key=="contacts" && value && checkSelfPermission(Manifest.permission.READ_CONTACTS)!=PackageManager.PERMISSION_GRANTED) {
                    button.isChecked=false
                    AlertDialog.Builder(this@drawerPanel).setTitle(tr("在应用列表搜索联系人？"))
                        .setMessage(tr("输入关键词时在本机查找匹配的联系人姓名。不会保存搜索记录，也不会自动开启头像轮播。"))
                        .setNegativeButton(tr("取消"),null)
                        .setPositiveButton(tr("继续")){_,_->requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS),747)}.show()
                } else {
                    prefs.edit().putBoolean("drawer.$key",value).apply()
                    refresh()
                }
            }
        })
        if(desc.isNotEmpty())body.addView(label(desc,14,palette.muted).apply{setPadding(0,0,0,dp(8))})
    }
    val layout=page.heading(tr("布局"))
    radio(tr("应用列表图标样式"),"icons",listOf(tr("统一主题色"),tr("跟随磁贴外观"),tr("原始应用图标")),options.iconStyle)
    radio(tr("应用分组"),"group",listOf(tr("不分组"),tr("按名称首字母"),tr("按类别")),options.grouping)
    radio(tr("搜索位置"),"search",listOf(tr("左上角按钮"),tr("左下角按钮"),tr("顶部搜索栏")),options.placement)
    toggle(tr("显示返回按钮"),"back")
    toggle(tr("显示设置按钮"),"settings")
    toggle(tr("长按显示应用快捷方式"),"shortcuts",tr("仅在已设为默认桌面且应用提供快捷方式时可用。"))
    val search=page.heading(tr("搜索"))
    toggle(tr("在列表顶部下拉搜索"),"pull")
    toggle(tr("搜索结果包含桌面设置"),"findSettings")
    toggle(tr("打开搜索时显示所有应用"),"showAll")
    toggle(tr("搜索结果包含联系人"),"contacts",tr("仅在已授权并输入关键词时搜索本机联系人姓名，不保存搜索记录。"),false)

    page.heading(tr("板块"))
    body.addView(label(tr("拖动右侧手柄调整顺序。关闭分身板块后，分身仍在所有应用中。"),14,palette.muted))
    val sections=column()
    body.addView(sections)
    val order=options.order().filter{it!=DrawerSection.WORK||options.managedProfiles().isNotEmpty()}.toMutableList()
    fun saveOrder() {
        prefs.edit().putString("drawer.order",order.joinToString(","){it.name}).apply()
        refresh()
    }
    for(section in order.toList()) {
        val item=row()
        val sw=Switch(this).apply {
            text=section.title;textSize=18f;setTextColor(palette.foreground)
            isChecked=options.show(section)
            setOnCheckedChangeListener { _,value ->
                if(section==DrawerSection.ALL && !value)toast(tr("仍可通过搜索找到所有应用"))
                val edit=prefs.edit().putBoolean("drawer."+section.name,value)
                if(section==DrawerSection.USED && !value)edit.remove("drawer.history")
                edit.apply()
                refresh()
            }
        }
        item.weight(sw,FILL)
        val handle=label("≡",26,palette.muted).apply {
            contentDescription=tr("移动{0}", section.title);gravity=Gravity.CENTER
        }
        fun move(to:Int) {
            val from=order.indexOf(section)
            if(to==from||to !in order.indices)return
            order.add(to,order.removeAt(from))
            sections.removeView(item)
            sections.addView(item,to)
        }
        handle.press {
            choose(tr("将{0}移到", section.title),order.indices.map{tr("第 {0} 位", it+1)}){to->move(to);saveOrder()}
        }
        var initial=0
        var down=0f
        handle.setOnTouchListener { v,ev ->
            when(ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    down=ev.rawY;initial=order.indexOf(section)
                    v.parent.requestDisallowInterceptTouchEvent(true)
                    item.setBackgroundColor(palette.panel);item.elevation=dp(3).toFloat()
                }
                MotionEvent.ACTION_MOVE -> {
                    val delta=ev.rawY-down
                    item.translationY=delta.coerceIn(-item.top.toFloat(),(sections.height-item.bottom).toFloat())
                }
                MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL -> {
                    val distance=item.translationY
                    val to=(initial+Math.round(distance/item.height.coerceAtLeast(1))).coerceIn(order.indices)
                    item.translationY=0f;item.elevation=0f;item.setBackgroundColor(Color.TRANSPARENT)
                    v.parent.requestDisallowInterceptTouchEvent(false)
                    if(ev.actionMasked==MotionEvent.ACTION_UP) {
                        if(to!=initial){ move(to);saveOrder() }
                        else if(kotlin.math.abs(distance)<dp(7))v.performClick()
                    }
                }
            }
            true
        }
        item.addView(handle,dp(52),FILL)
        sections.addView(item,FILL,dp(56))
    }
    body.addView(label(tr("最近使用只记录开启后通过 Metro 打开的应用，关闭即清除。已停用的板块不影响搜索。"),14,palette.muted).apply{pad(0,12)})
    page.columnsFrom(layout,search)
    return page
}
