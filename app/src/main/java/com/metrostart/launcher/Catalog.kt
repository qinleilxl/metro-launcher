package com.metrostart.launcher

import android.content.*
import android.content.pm.*
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.icu.text.Transliterator
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.*
import android.telecom.TelecomManager
import java.util.Locale

internal data class AppEntry(val id:String, val title:String, val pkg:String="", val sort:String="", val icon:Int=0,
    val activity:LauncherActivityInfo?=null){
    val secondary get()=AppInstance.secondary(id)
    val statusKey get()=AppInstance.packageKey(id,pkg)
    val section get()=sort.firstOrNull()?.takeIf{it in 'A'..'Z'}?.toString()?:"#"
}
internal val builtins by Localized { listOf(
 AppEntry("phone",tr("电话"),sort="DIANHUA",icon=R.drawable.g_phone),
 AppEntry("sms",tr("消息"),sort="XIAOXI",icon=R.drawable.g_sms),
 AppEntry("people",tr("人脉"),sort="RENMAI",icon=R.drawable.g_people),
 AppEntry("mail",tr("邮件"),sort="YOUJIAN",icon=R.drawable.g_mail),
 AppEntry("calendar",tr("日历"),sort="RILI",icon=R.drawable.g_calendar),
 AppEntry("photo",tr("照片"),sort="ZHAOPIAN",icon=R.drawable.g_photo),
 AppEntry("camera",tr("相机"),sort="XIANGJI",icon=R.drawable.g_camera),
 AppEntry("web",tr("浏览器"),sort="LIULANQI",icon=R.drawable.g_web),
 AppEntry("store",tr("应用商店"),sort="YINGYONGSHANGDIAN",icon=R.drawable.g_store),
 AppEntry("settings",tr("系统设置"),sort="XITONGSHEZHI",icon=R.drawable.g_settings),
 AppEntry("weather",tr("天气"),sort="TIANQI",icon=R.drawable.g_weather),
 AppEntry("music",tr("音乐"),sort="YINYUE",icon=R.drawable.g_music),
 AppEntry("clock",tr("时钟"),sort="SHIZHONG",icon=R.drawable.g_clock),
 AppEntry("calc",tr("计算器"),sort="JISUANQI",icon=R.drawable.g_calc),
 AppEntry("note",tr("便笺"),sort="BIANJIAN",icon=R.drawable.g_note),
 AppEntry("battery",tr("电池"),sort="DIANCHI",icon=R.drawable.g_battery),
 AppEntry("files",tr("文件"),sort="WENJIAN",icon=R.drawable.g_files),
 AppEntry("theme",tr("桌面设置"),sort="ZHUOMIANSHEZHI",icon=R.drawable.g_theme)
) }
internal val builtinMap by Localized { builtins.associateBy{it.id} }
internal fun initialTiles()=builtins.mapIndexed{i,e->
 Tile(e.id,when{i==4||i==5||i==10 -> "w";i in 6..9||i>=12 -> "s";else -> "m"},-1,-1)
}
internal val assignable=setOf("phone","sms","people","mail","calendar","photo","camera","web","store","weather","music","clock","calc","files")
internal class Catalog(private val a:HomeActivity,private val prefs:SharedPreferences,private val rescan:()->Unit){
    private val launcher=a.getSystemService(LauncherApps::class.java)!!
    private val pm=a.packageManager
    private val translit by lazy{runCatching{Transliterator.getInstance("Han-Latin; NFD; [:Nonspacing Mark:] Remove; NFC")}.getOrNull()}
    private val sortCache=HashMap<String,String>()
    private val users=a.getSystemService(UserManager::class.java)!!
    private val icons=android.util.LruCache<String,Drawable.ConstantState>(96)
    private val iconLayouts=android.util.LruCache<String,IconLayout>(256)
    val iconPacks = IconPacks(a)
    @Volatile var apps:List<AppEntry> = emptyList()
        private set
    var samsungWeatherWidgetsOnly=false
        private set
    data class Scan(val apps:List<AppEntry>,val samsungWeatherWidgetsOnly:Boolean)
    private var index=AppIndex(apps,AppEntry::id)
    private var aliases=mapOf<String,AppEntry>()
    private fun LauncherActivityInfo.isAppEntry(user:UserHandle) =
        this.user==user && componentName.packageName!=a.packageName && componentName.className!="android.app.AppDetailsActivity"

    fun scan():Scan{
        iconPacks.refresh()
        fun create(c:ComponentName,title:String,info:LauncherActivityInfo?=null,serial:Long?=null):AppEntry{
            val clean=title.trim().ifBlank{c.packageName}
            val key=sortCache.getOrPut(clean){
                val base=if(android.os.Build.VERSION.SDK_INT>=29&&clean.any{it.code>255})runCatching{translit?.transliterate(clean)}.getOrNull()?:clean else clean
                base.uppercase(Locale.ROOT).replace(" ","")
            }
            val id=AppInstance.id(c.flattenToShortString(),serial)
            val label=if(serial==null||clean.startsWith("Ⅱ"))clean else "Ⅱ · $clean"
            return AppEntry(id,label,c.packageName,key,activity=info)
        }
        val self=Process.myUserHandle()
        fun activities(user:UserHandle,serial:Long?=null)=runCatching {
            launcher.getActivityList(null,user).mapNotNull{info->
                val c=info.componentName
                if(!info.isAppEntry(user))null
                else create(c,runCatching{info.label.toString()}.getOrDefault(c.packageName),info,serial)
            }
        }.getOrDefault(emptyList())
        fun launcherEntries(pkg:String?=null):List<AppEntry>{
            // Use normal resolution so One UI's "Show Weather on Apps screen"
            // switch is respected, including aliases enabled after installation.
            val intent=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
            @Suppress("DEPRECATION")
            return pm.queryIntentActivities(intent,0).mapNotNull{result->
                val info=result.activityInfo?:return@mapNotNull null
                if(info.packageName==a.packageName || (pkg!=null && info.packageName!=pkg) ||
                    !info.exported || info.name=="android.app.AppDetailsActivity" ||
                    info.permission?.let{a.checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED}==true)
                    return@mapNotNull null
                val label=runCatching{result.loadLabel(pm).toString()}.getOrDefault(info.packageName)
                create(ComponentName(info.packageName,info.name),label)
            }
        }
        val list=activities(self).ifEmpty{launcherEntries()}.toMutableList()
        // A copy must have a real launcher entry in a visible profile. The serial
        // stays unique even when an Android user id is recycled after removal.
        val primary=list.mapTo(HashSet()){it.pkg}
        var widgetsOnly=false
        if(SamsungWeather.needsLookup(a.deviceFamily,primary)){
            val weather=runCatching{launcherEntries(SamsungWeather.PACKAGE)}.getOrDefault(emptyList())
            if(weather.isNotEmpty()){
                list.addAll(weather)
                primary.add(SamsungWeather.PACKAGE)
            }else widgetsOnly=a.widgets.hasWidgets(SamsungWeather.PACKAGE)
        }
        val copies=runCatching{launcher.profiles}.getOrDefault(emptyList()).filter{it!=self}.flatMap{user->
            runCatching {
                val serial=users.getSerialNumberForUser(user)
                if(serial<0L)return@runCatching emptyList()
                if(Build.VERSION.SDK_INT>=35){
                    val type=launcher.getLauncherUserInfo(user)?.userType
                    if(type!=UserManager.USER_TYPE_PROFILE_CLONE)return@runCatching emptyList()
                }
                activities(user,serial).filter{it.pkg in primary}
            }.getOrDefault(emptyList())
        }
        val apps=(list+copies).distinctBy{it.id}.sortedWith(compareBy({it.section},{it.sort},{it.secondary},{it.id}))
        return Scan(apps,widgetsOnly)
    }
    fun apply(scan:Scan){
        val list=scan.apps
        samsungWeatherWidgetsOnly=scan.samsungWeatherWidgetsOnly
        apps=list;index=AppIndex(list,AppEntry::id);icons.evictAll();iconLayouts.evictAll()
        val personal=list.filterNot{it.secondary}
        val dial=runCatching{a.getSystemService(TelecomManager::class.java)?.defaultDialerPackage}.getOrNull()
        val sms=runCatching{Telephony.Sms.getDefaultSmsPackage(a)}.getOrNull()
        val www=runCatching{Intent(Intent.ACTION_VIEW,Uri.parse("https://example.org/")).resolveActivity(pm)?.packageName}.getOrNull()
        val market=runCatching{Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MARKET).resolveActivity(pm)?.packageName}.getOrNull()
        val contacts=contactList().firstNotNullOfOrNull{intent->
            runCatching{intent.resolveActivity(pm)}.getOrNull()?.takeUnless{it.packageName=="android"}
        }
        val match=mapOf(
          "phone" to "dialer|contacts.dial|^拨号 |^电话 |^phone ",
          "sms" to "messaging|mms|messages|短信|^信息 |^消息 ","mail" to "gmail|android.gm |e?mail|邮箱|邮件",
          "camera" to "camera|相机","photo" to "gallery|photos|相册|图库","people" to "^(contacts|people|联系人|通讯录|聯絡人|通訊錄) ",
          "calendar" to "calendar|日历","clock" to "deskclock|clock|时钟|闹钟","calc" to "calculator|calculat|计算器",
          "files" to "filemanager|documentsui|myfiles|\\.files|文件管理|^files ",
          "weather" to "weather|^天气 |天气预报",
          "music" to "music|spotify|音乐","web" to "browser|chrome|firefox|浏览器",
          "store" to "vending|appmarket|appstore|com.xiaomi.market|应用商店|软件商店|应用市场",
          "settings" to "com.android.settings$"
        )
        aliases=match.mapNotNull{(key,expr)->
          val preferred=when(key){"phone"->dial;"sms"->sms;"web"->www
              "weather"->if(a.deviceFamily==DeviceFamily.SAMSUNG)SamsungWeather.PACKAGE else null
              "store"->if(personal.any{it.pkg=="com.android.vending"})"com.android.vending" else market
              else->null}
          val m=Regex(expr,RegexOption.IGNORE_CASE)
          val x=if(key=="people"){
              contacts?.let{index.exact(it.flattenToShortString())}
                  ?:personal.firstOrNull{m.containsMatchIn(it.title+" ")}
                  ?:personal.firstOrNull{it.pkg==contacts?.packageName&&it.pkg!=dial}
          }else personal.firstOrNull{it.pkg==preferred}?:personal.firstOrNull{m.containsMatchIn(it.title+" "+it.pkg)}
          if(x!=null)key to x else null
        }.toMap()
    }
    private fun binding(id:String)=if(id in assignable)index.resolve(prefs.getString("bind.$id","").orEmpty()) else null
    fun find(id:String):AppEntry?=index.resolve(id)?:binding(id)?:aliases[id]
    // Package identity covers activity aliases and hand-bound built-ins. In an
    // integrated contacts/dialer package the two dedicated actions remain distinct.
    fun pinKey(id:String):String {
        val app=find(id)
        val pkg=AppInstance.packageKey(id,app?.pkg)
        if (pkg.isEmpty()) return "tile:$id"
        if (id=="people" && (prefs.getBoolean("people.picker",false) || pkg==find("phone")?.pkg))
            return "action:contacts"
        return "app:$pkg"
    }
    fun canGroup(id:String) = Tile(id).appTile && find(id)!=null
    fun destination(id:String):String=when{
        id=="people"&&prefs.getBoolean("people.picker",false)->tr("联系人选择页")
        id=="people"&&binding(id)==null->tr("系统联系人列表")
        else->find(id)?.title?:tr("自动匹配")
    }
    fun label(id:String)=builtinMap[id]?.title?:index.resolve(id)?.title?:if(AppInstance.secondary(id))tr("Ⅱ · 分身不可用") else id.substringBefore('/').substringAfterLast('.').ifBlank{tr("应用")}
    var automaticIcons:Boolean
        get()=prefs.getBoolean(IconLibrary.AUTO_PREF,true)
        set(value){ prefs.edit().putBoolean(IconLibrary.AUTO_PREF,value).apply() }
    var appIconScale: Int
        get() = prefs.getInt(IconLibrary.SCALE_PREF,100).coerceIn(IconLibrary.MIN_SCALE,IconLibrary.MAX_SCALE)
        set(value) {
            prefs.edit().putInt(IconLibrary.SCALE_PREF,value.coerceIn(IconLibrary.MIN_SCALE,IconLibrary.MAX_SCALE)).apply()
        }
    fun iconChoice(entry:AppEntry):String? =
        IconLibrary.currentChoice(prefs.getString(IconLibrary.preference(entry.statusKey),null))
    fun chooseIcon(entry:AppEntry, choice:String?){
        require(entry.pkg.isNotBlank())
        require(IconLibrary.currentChoice(choice)==choice)
        prefs.edit().putString(IconLibrary.preference(entry.statusKey),choice).apply()
    }
    fun tileIcon(id:String):Drawable? {
        val entry=find(id)
        val shortcut=builtinMap[id]
        // Preserve live Metro shortcuts. A user's explicit choice also applies
        // to their static symbol, while the store follows its actual app.
        if(shortcut!=null && (entry==null || (id!="store" && iconChoice(entry)==null)))
            return defaultSymbol(id)
        return entry?.let{icon(it,true)} ?: shortcut?.let{a.getDrawable(it.icon)}
    }
    fun defaultSymbol(id:String):Drawable? {
        if(automaticIcons) find(id)?.let { app -> iconPacks.automatic(app)?.let { return it } }
        return builtinMap[id]?.let{a.getDrawable(it.icon)}
    }
    fun icon(entry:AppEntry,tile:Boolean=false):Drawable? = appIcon(entry,tile,iconChoice(entry))
    fun appIcon(entry:AppEntry,tile:Boolean,choice:String?):Drawable?{
        if(entry.icon!=0)return tileIcon(entry.id)
        if(choice==IconLibrary.FOREGROUND)return foreground(entry)?:sourceIcon(entry,tile)
        if(choice!=null && ArtworkKey.icon(choice))return a.artwork.icon(choice)?.let{BitmapDrawable(a.resources,it)}
            ?:sourceIcon(entry,tile)
        val manual = PackIcon.read(choice)
        if (manual != null) iconPacks.drawable(manual)?.let { return it }
        val automatic = automaticIcons
        if ((choice == null || manual != null) && automatic)
            iconPacks.automatic(entry)?.let { return it }
        val glyph=IconLibrary.resolve(entry.pkg,choice,automatic)
        if (glyph != null) return a.getDrawable(glyphResource(glyph.key))
        return sourceIcon(entry,tile)
    }

    // Original artwork bypasses Metro and packs, but uses the same shape in every view.
    fun sourceIcon(entry: AppEntry, tile: Boolean = false, percent: Int = appIconScale): AppSourceIcon? {
        if (entry.secondary) return entry.activity?.let { profileIcon(it, percent) }
        val source = originalIcon(entry,true) ?: (if (!tile) originalIcon(entry) else null) ?: return null
        return AppSourceIcon.create(source, percent, iconLayouts, entry.id)
    }

    fun profileIcon(info: LauncherActivityInfo, percent: Int = appIconScale): AppSourceIcon? {
        val dpi = android.util.DisplayMetrics.DENSITY_XXXHIGH
        val key = "profile/${info.user}/${info.componentName.flattenToShortString()}"
        return runCatching {
            val source = icons[key]?.newDrawable(a.resources) ?: info.getIcon(dpi).also { icon ->
                icon.constantState?.let { icons.put(key, it) }
            }
            val shaped = AppSourceIcon.create(source, percent, iconLayouts, key)
            AppSourceIcon.badged(shaped, pm.getUserBadgedIcon(shaped, info.user))
        }.getOrElse {
            runCatching { AppSourceIcon.create(info.getBadgedIcon(dpi), percent) }.getOrNull()
        }
    }
    // The app's original adaptive layers survive a user-selected glyph. Each
    // caller owns its bounds; the original icon cache is cleared on package scans.
    fun backgroundLayer(entry:AppEntry):Drawable? = runCatching {
        val layer=(originalIcon(entry,true) as? AdaptiveIconDrawable)?.background ?: return null
        (layer.constantState?.newDrawable(a.resources) ?: layer).mutate()
    }.getOrNull()

    // Sample only when choosing a layer. Labels sit along the bottom edge.
    fun lightBackground(entry:AppEntry):Boolean = runCatching {
        val layer=backgroundLayer(entry) ?: return false
        val bitmap=Bitmap.createBitmap(12,12,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(bitmap)
        canvas.drawColor(a.accent)
        layer.setBounds(0,0,12,12)
        layer.draw(canvas)
        var luminance=0f
        for(y in 9..11)for(x in 0..11)luminance+=android.graphics.Color.luminance(bitmap.getPixel(x,y))
        bitmap.recycle()
        luminance/36f>.18f
    }.getOrDefault(false)

    fun foreground(entry:AppEntry):Drawable? {
        val key="foreground/${entry.id}"
        icons[key]?.let{return it.newDrawable(a.resources)}
        val adaptive=originalIcon(entry,true) as? AdaptiveIconDrawable ?: return null
        val layer=adaptive.foreground?.mutate() ?: return null
        // Trim the transparent safe area without applying the system mask or stretching the artwork.
        return runCatching {
            val size=384
            val image=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888)
            layer.setBounds(0,0,size,size)
            layer.draw(Canvas(image))
            val pixels=IntArray(size*size)
            image.getPixels(pixels,0,size,0,0,size,size)
            val crop=foregroundBounds(pixels,size) ?: return null
            val square=Bitmap.createBitmap(image,crop.left,crop.top,crop.side,crop.side)
            BitmapDrawable(a.resources,square).also{icon->icon.constantState?.let{icons.put(key,it)}}
        }.getOrNull()
    }
    fun originalIcon(entry:AppEntry,tile:Boolean=false):Drawable?{
        if(entry.icon!=0)return a.getDrawable(entry.icon)
        val cacheKey=if(tile)"tile/${entry.id}" else entry.id
        return icons[cacheKey]?.newDrawable(a.resources)?:runCatching{
          val dpi=android.util.DisplayMetrics.DENSITY_XXXHIGH
          val source=when{
              entry.secondary -> entry.activity?.getBadgedIcon(dpi) ?: return null
              tile -> runCatching{entry.activity?.getIcon(dpi)}.getOrNull()
              else -> null
          }
          val d=source?:pm.getActivityIcon(ComponentName.unflattenFromString(entry.id)!!)
          d.constantState?.let{icons.put(cacheKey,it)}
          d
        }.getOrNull()
    }
    fun openCopy(entry:AppEntry,details:Boolean=false):Boolean {
        val info=entry.activity?:return false
        if(!entry.secondary || info.user==Process.myUserHandle())return false
        return runCatching {
            // Never redirect a missing or rejected copy to the personal account.
            val serial=users.getSerialNumberForUser(info.user)
            if(serial<0 || AppInstance.id(info.componentName.flattenToShortString(),serial)!=entry.id)return false
            if(details) launcher.startAppDetailsActivity(info.componentName,info.user,null,null)
            else launcher.startMainActivity(info.componentName,info.user,null,null)
            true
        }.getOrDefault(false)
    }
    private fun contactList()=listOf(
        Intent(Intent.ACTION_VIEW).setDataAndType(ContactsContract.Contacts.CONTENT_URI,ContactsContract.Contacts.CONTENT_TYPE),
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CONTACTS),
        Intent(Intent.ACTION_VIEW).setType(ContactsContract.Contacts.CONTENT_TYPE)
    )
    private fun openPicker(flags:Int)=runCatching{
        a.startActivityForResult(Intent(Intent.ACTION_PICK).setType(ContactsContract.Contacts.CONTENT_TYPE).addFlags(flags),745)
        true
    }.getOrDefault(false)

    private fun openPeople(flags:Int):Boolean{
        if(prefs.getBoolean("people.picker",false))return openPicker(flags)
        val custom=binding("people")
        val dialPackage=runCatching{a.getSystemService(TelecomManager::class.java)?.defaultDialerPackage}.getOrNull()
        // The default launcher activity of a combined phone/contacts package can be the dial pad.
        // Prefer the contact directory action even for a hand-selected component.
        for(intent in contactList()){
            if(custom!=null)intent.setPackage(custom.pkg)
            if(runCatching{a.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or flags));true}.getOrDefault(false))return true
        }
        if(custom!=null&&custom.pkg!=dialPackage&&custom.id!=find("phone")?.id)return launch(custom.id,flags)
        return openPicker(flags)
    }
    private fun launchPersonal(c:ComponentName,flags:Int,fromPackageManager:Boolean=false):Boolean {
        // LauncherApps has no Intent flags parameter. Retain it as fallback if the
        // explicit launcher Intent cannot be started on this device.
        fun systemLaunch()=runCatching{launcher.startMainActivity(c,Process.myUserHandle(),null,null)}.isSuccess
        // A component found only by PackageManager may be absent from LauncherApps.
        val systemFirst=!fromPackageManager&&flags==0
        if(systemFirst&&systemLaunch())return true
        val main=Intent.makeMainActivity(c).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or flags)
        if(runCatching{a.startActivity(main)}.isSuccess)return true
        return !systemFirst&&systemLaunch()
    }

    fun launch(id:String,flags:Int=0):Boolean{
        if(id=="people")return openPeople(flags)
        if(id=="phone"&&binding(id)==null&&runCatching{
            a.startActivity(Intent(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or flags));true
        }.getOrDefault(false))return true
        val e=find(id)
        if(e?.secondary==true)return openCopy(e)
        if(AppInstance.secondary(id))return false
        val c=ComponentName.unflattenFromString(e?.id?:id)
        if(c!=null){
            if(launchPersonal(c,flags,fromPackageManager=e!=null&&e.activity==null))return true
            // An alias may switch before the package callback or the first scan.
            // Only query Android after a failed launch, and retry at most once.
            val user=Process.myUserHandle()
            val current=runCatching {
                launcher.getActivityList(c.packageName,user).singleOrNull {
                    it.isAppEntry(user) && it.componentName.packageName==c.packageName
                }?.componentName
            }.getOrNull()
            if(current!=null && current!=c){
                rescan()
                if(launchPersonal(current,flags))return true
            }
        }
        val fallback=when(id){
            "phone"->Intent(Intent.ACTION_DIAL)
            "sms"->Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING)
            "mail"->Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_EMAIL)
            "photo"->Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_GALLERY)
            "camera"->Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            "web"->Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER)
            "calendar"->Intent(Intent.ACTION_VIEW,ContentUris.withAppendedId(CalendarContract.CONTENT_URI.buildUpon().appendPath("time").build(),System.currentTimeMillis()))
            "clock"->Intent(AlarmClock.ACTION_SHOW_ALARMS)
            "calc"->Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALCULATOR)
            "music"->Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC)
            "files"->Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_FILES)
            "store"->Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MARKET)
            else->return false
        }
        return runCatching{a.startActivity(fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or flags));true}.getOrDefault(false)
    }
}
