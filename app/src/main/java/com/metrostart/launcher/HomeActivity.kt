package com.metrostart.launcher

import android.animation.ValueAnimator
import android.app.Activity
import android.content.*
import android.content.pm.ActivityInfo
import android.content.pm.LauncherApps
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.*
import android.provider.Settings
import android.view.*
import android.view.inputmethod.InputMethodManager
import android.widget.*
import org.json.JSONArray
import java.util.concurrent.Executors

@Suppress("DEPRECATION")
class HomeActivity:Activity(){
    internal val prefs by lazy{getSharedPreferences("metro.v1",MODE_PRIVATE)}
    internal val catalog:Catalog by lazy{Catalog(this,prefs,changes::rescan)}
    internal val pictures by lazy{Pictures(this)}
    internal val artwork by lazy{Artwork(this)}
    internal val peopleFrost = WallpaperFrost(this)
    internal val widgets by lazy{WidgetShelf(this)}
    internal val album by lazy{Album(this)}
    internal val deviceData by lazy{DeviceData(this)}
    internal val weather by lazy { Weather(this) }
    internal val accent get()=prefs.getInt("accent",AccentColors.default)
    internal val accentInk get()=palette.accentInk(accent)
    internal lateinit var palette:MetroPalette
        private set
    internal lateinit var backgroundMode:BackgroundMode
        private set
    internal var wallVisible=false
        private set
    internal val board by lazy{Board(this)}
    internal lateinit var boardFormat:BoardFormat
        private set
    internal val pages by lazy{Pages(this)}
    internal val io=Executors.newSingleThreadExecutor()
    private val ui=Handler(Looper.getMainLooper())
    private val root by lazy{FrameLayout(this)}
    private var homePreview:HomePreview?=null
    private val wallpaper by lazy{WallpaperLayer(this)}
    internal var wallPosition=WallpaperPosition()
        private set
    // Keep the opaque canvas and wallpaper in the frame captured during app handoff.
    private val contentLayer by lazy{FrameLayout(this)}
    // Only the bare white Start canvas needs compensation. Never fade the
    // window, a full-screen wallpaper, a folder or a settings page.
    internal val returnCanvas: ColorDrawable?
        get() = if (palette.light && wallpaper.image == null && dialogPage == null && board.folder == null)
            root.background as? ColorDrawable else null
    internal val stackCubes=mutableMapOf<String,StackCube>()
    private var dialogPage:View?=null
    private val pageContent get()=(dialogPage as? SettingsHub)?.detail?:dialogPage
    private val parents = java.util.ArrayDeque<View>()
    internal var inlineFolders: Boolean
        get() = prefs.getBoolean("inlineFolders", false)
        set(value) { prefs.edit().putBoolean("inlineFolders", value).apply() }
    // A nested appearance editor detaches the page temporarily. Its folder
    // must still receive member changes without becoming part of the board grid.
    internal val folderPage: FolderPage? get() = dialogPage as? FolderPage
        ?: parents.lastOrNull { it is FolderPage } as? FolderPage
    private val tilesVisible get() = dialogPage == null || dialogPage is FolderPage
    internal val canAnimateTiles get() = active && !board.editing && !pages.drawer &&
        tilesVisible && board.folder?.editing != true && !tileMotion.running
    private val iconTints = android.util.LruCache<String, Int>(96)
    internal fun appTint(id:String):Int {
        val app=catalog.find(id) ?: return accent
        return iconTints[app.id] ?: catalog.dominantColor(app)?.also { iconTints.put(app.id,it) } ?: accent
    }
    internal val gestureDialogs = mutableSetOf<android.app.Dialog>()
    internal val windowLaunch = WindowLaunch(this)
    internal var navigationTrial: NavigationTrial? = null
    internal fun updateHomeStatus() {
        dialogPage?.findViewWithTag<TextView>("homeStatus")?.text = homeCaption()
    }
    private var introduceHome = false
    private val refreshHome = Runnable {
        if (!active || isDestroyed || isFinishing) return@Runnable
        val returned = consumeGuideVisit()
        val visited = returned == GuideReturn.NAVIGATION
        val first = introduceHome
        introduceHome = false
        updateHomeStatus()
        val update = (pageContent as? MetroPanel)?.guideReturn
        if (update != null) update(visited)
        else if (navigationTrial == null && gestureDialogs.isEmpty() && (visited ||
            (returned == GuideReturn.HOME && homeStatus().selected) ||
            (first && dialogPage == null && !homeStatus().selected))) {
            openSetting(SettingsSection.DEFAULT_HOME)
            (pageContent as? MetroPanel)?.guideReturn?.invoke(visited)
        }
    }
    private var active=false
    private data class Status(val charge:Int?,val charging:Boolean,val freeSpace:String?,
                              val ringMode:String?,val nextAlarm:String?)
    private var status=Status(null,false,null,null,null)
    internal val charge get()=status.charge
    internal val charging get()=status.charging
    internal val freeSpace get()=status.freeSpace
    internal val ringMode get()=status.ringMode
    internal val nextAlarm get()=status.nextAlarm
    private var statusRequest=0L
    private var pendingStatus:Status?=null

    // Binder calls and StatFs must not delay the first frame when Home resumes.
    private fun refreshStatus(){
        val request=++statusRequest
        io.execute {
            val result=runCatching{readStatus()}.getOrNull() ?: return@execute
            ui.post {
                if(active && !isDestroyed && request==statusRequest){
                    pendingStatus=result
                    applyTileUpdates()
                }
            }
        }
    }
    private fun readStatus():Status{
        val battery=getSystemService(android.os.BatteryManager::class.java)
        val charge=battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf{it in 0..100}
        val charging=battery?.isCharging==true
        val freeSpace=runCatching{
            val space=StatFs(Environment.getDataDirectory().path)
            android.text.format.Formatter.formatShortFileSize(this,space.availableBytes)
        }.getOrNull()
        val ringMode=runCatching {
            val audio=getSystemService(android.media.AudioManager::class.java)?:return@runCatching null
            when(audio.ringerMode){
                android.media.AudioManager.RINGER_MODE_SILENT -> tr("静音")
                android.media.AudioManager.RINGER_MODE_VIBRATE -> tr("振动")
                android.media.AudioManager.RINGER_MODE_NORMAL -> {
                    val ring=android.media.AudioManager.STREAM_RING
                    val max=audio.getStreamMaxVolume(ring).coerceAtLeast(1)
                    tr("铃声 {0}%", 100*audio.getStreamVolume(ring)/max)
                }
                else -> null
            }
        }.getOrNull()
        val nextAlarm=runCatching{
            getSystemService(android.app.AlarmManager::class.java)?.nextAlarmClock?.triggerTime
                ?.takeIf{it>System.currentTimeMillis()}?.let{at->
                    val d=java.util.Date(at)
                    val day=java.text.SimpleDateFormat("EEE",I18n.locale).format(d)
                    day+" "+android.text.format.DateFormat.getTimeFormat(this).format(d)
                }
        }.getOrNull()
        return Status(charge,charging,freeSpace,ringMode,nextAlarm)
    }
    private var tick=0
    private var touching=false
    private var alignReturnTouch=false
    private fun applyLanguageUpdate(): Boolean {
        if (!LanguagePacks.pendingRefresh || touching || !hasWindowFocus() || isFinishing || isDestroyed ||
            board.editing || board.folder != null || pages.drawer || tileMotion.running ||
            (dialogPage != null && pageContent?.tag != SettingsSection.LANGUAGES)) return false
        LanguagePacks.init(this)
        recreate()
        return true
    }
    private var lastScan=0L
    private var wasAway=false
    private var initialEntry=false
    private val tileEntry=TileWave.Entry()
    internal fun launchedFromHome() = tileEntry.launched(SystemClock.uptimeMillis())
    private var awaitingReturnFocus=false
    private var returnTile:String?=null
    private var gestureEntry:HomeGesture.Return?=null
    private val gestureReturn=TileWave.GestureReturn()
    private val endHomePause=Runnable { if(gestureReturn.endPause())pauseHome() }
    private var pendingCatalog:Catalog.Scan?=null
    private var pendingFeed=false
    private val tileMotion by lazy { TileMotion(contentLayer, ::queueTileUpdates) }
    private fun queueTileUpdates(){
        if(pendingCatalog!=null || pendingStatus!=null || pendingFeed)ui.post { applyTileUpdates() }
    }
    private val releaseTouch = Runnable {
        touching=false
        queueTileUpdates()
    }
    private fun applyTileUpdates(){
        // DOWN can finish the wave. Keep the same child and app binding
        // through UP, including ListView's delayed item click.
        if(isDestroyed || tileMotion.running || touching)return
        val previous=status
        pendingStatus?.let{status=it;pendingStatus=null}
        val data=pendingCatalog
        if(data!=null){
            pendingCatalog=null
            catalog.apply(data)
            if(prefs.getString("face.photo.bg",null)=="adaptive")album.sync()
            iconTints.evictAll()
            refreshCatalogFaces()
            (pageContent as? MetroPanel)?.takeIf{it.tag==SettingsSection.PREVIEWS}?.status?.invoke()
        }else if(previous!=status){
            for(face in faces())when(face.key){
                "battery","files","settings","clock"->face.invalidate()
            }
        }
        if(pendingFeed && active){
            pendingFeed=false
            syncPreviewTargets()
            LiveFeed.retryNow()
        }
    }
    internal fun refreshCatalogFaces(){
        board.refreshFaces()
        pages.apps.update()
        syncPreviewTargets()
    }
    private val scan=Runnable{
        if(!isDestroyed){
            lastScan=SystemClock.elapsedRealtime()
            io.execute {
                val data=runCatching{catalog.scan()}.getOrNull()
                runOnUiThread{
                    if(!isDestroyed&&data!=null){
                        // Keep the newest scan; matching aliases and clearing
                        // icons mid-wave is as disruptive as rebinding the views.
                        pendingCatalog=data
                        applyTileUpdates()
                    }
                }
            }
        }
    }
    private val changes=object:LauncherApps.Callback(){
        fun rescan(){ui.removeCallbacks(scan);ui.postDelayed(scan,300)}
        override fun onPackageAdded(pkg:String,user:UserHandle){rescan()}
        override fun onPackageRemoved(pkg:String,user:UserHandle){rescan()}
        override fun onPackageChanged(pkg:String,user:UserHandle){rescan()}
        override fun onPackagesAvailable(pkgs:Array<String>,user:UserHandle,replacing:Boolean){rescan()}
        override fun onPackagesUnavailable(pkgs:Array<String>,user:UserHandle,replacing:Boolean){rescan()}
    }
    private val timer=object:Runnable{
        override fun run(){
            if(!active)return
            if(applyLanguageUpdate())return
            tick++
            if(tick%60==0)LanguagePacks.checkForUpdate(this@HomeActivity)
            val peopleTick = tick % PeopleGrid.INTERVAL_SECONDS == 0
            if (peopleTick && prefs.getBoolean("live",true)) (dialogPage as? TileEditor)?.pulsePeople()
            if (tick%15==0 && dialogPage!=null) updateNotificationStatus()
            if (tick%15==0 && !touching && !tileMotion.running && !pendingFeed) LiveFeed.checkConnection()
            if(!board.editing&&board.folder?.editing!=true&&tilesVisible&&!pages.drawer){
                if(tick%15==0)refreshStatus()
                if(tick%60==0 && dialogPage == null) {
                    weather.refreshIfDue()
                    weatherChanged()
                }
                val animate=ValueAnimator.areAnimatorsEnabled()
                val motion=animate&&prefs.getBoolean("live",true)
                for(f in (dialogPage as? FolderPage)?.panel?.faces() ?: faces()){
                    if(!tileMotion.running && f.advancePreview(animate))continue
                    if(motion&&!tileMotion.running&&(f.key=="people"&&peopleTick||f.key=="photo"))f.pulse()
                    if(f.key=="clock"||f.key=="calendar"||(tick%15==0&&(f.key=="battery"||f.key=="files"||f.key=="settings"||f.key !in builtinMap)))f.invalidate()
                }
            }

            ui.postDelayed(this,1000)
        }
    }
    private fun isLight(config:Configuration) =
        backgroundMode.isLight((config.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES)

    internal var statusBarHidden:Boolean
        get()=prefs.getBoolean("hideStatusBar",false)
        set(hidden){
            prefs.edit().putBoolean("hideStatusBar",hidden).apply()
            applySystemBars()
        }

    // The board keeps its origin in edit mode. Only its handles avoid the camera.
    private var startTop=0
    private var controlsTop=0
    internal val boardControlsInset get() = controlsTop - startTop
    internal fun updateTopInset(){
        if(Build.VERSION.SDK_INT<28)return
        val top=if(dialogPage==null || dialogPage is WallpaperEditor)startTop else controlsTop
        if(root.paddingTop!=top)root.setPadding(root.paddingLeft,top,root.paddingRight,root.paddingBottom)
        // Keep the two pages at their own heights throughout a horizontal swipe.
        pages.apps.apply {
            val safeTop=controlsTop-top+dp(6)
            if(paddingTop!=safeTop)setPadding(paddingLeft,safeTop,paddingRight,paddingBottom)
        }
    }

    private var managedNavigation = false
    // Some systems accept both settings yet keep drawing buttons. Limit the
    // immersive request to Metro's window and release it with the transaction.
    private fun updateNavigationVisibility(){
        if(!active || !compatibleOS)return
        val bar = NavigationBar(this)
        val hide = bar.checkHidden() && homeStatus().selected
        if(hide == managedNavigation)return
        managedNavigation = hide
        applySystemBars(updateNavigation = true)
    }

    private fun applySystemBars(updateNavigation:Boolean=false){
        val hidden=statusBarHidden
        if(Build.VERSION.SDK_INT>=28){
            val mode=when {
                !hidden->WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                Build.VERSION.SDK_INT>=30->WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else->WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            val params=window.attributes
            if(params.layoutInDisplayCutoutMode!=mode){
                params.layoutInDisplayCutoutMode=mode
                window.attributes=params
            }
        }
        if(Build.VERSION.SDK_INT>=30){
            val controller=window.insetsController?:return
            controller.systemBarsBehavior=if(hidden || managedNavigation)
                WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE else WindowInsetsController.BEHAVIOR_DEFAULT
            if(hidden)controller.hide(WindowInsets.Type.statusBars())
            else controller.show(WindowInsets.Type.statusBars())
            if(managedNavigation)controller.hide(WindowInsets.Type.navigationBars())
            else if(updateNavigation)controller.show(WindowInsets.Type.navigationBars())
        }else{
            // Keep the theme flags and let adjustResize continue to handle the keyboard.
            val decor=window.decorView
            val status=View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            val nav=View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            val sticky=View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            var flags=decor.systemUiVisibility and (status or nav or sticky).inv()
            if(hidden)flags=flags or status
            if(managedNavigation)flags=flags or nav
            if(hidden || managedNavigation)flags=flags or sticky
            decor.systemUiVisibility=flags
        }
        root.requestApplyInsets()
    }

    private fun Configuration.format():BoardFormat{
        if(Build.VERSION.SDK_INT>=30){
            val current=windowManager.currentWindowMetrics
            val bounds=current.bounds
            val scale=if(Build.VERSION.SDK_INT>=34)current.density else resources.displayMetrics.density
            // Keep the same lane budget as screenWidthDp/screenHeightDp. For our
            // target SDK, Android 15+ counts the bars. Never include a transient IME.
            val bars=if(Build.VERSION.SDK_INT>=35)android.graphics.Insets.NONE else
                current.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            BoardFormat.window(bounds.width(),bounds.height(),scale,bars.left+bars.right,bars.top+bars.bottom,
                compactWideScreen(bounds.width(),bounds.height(),scale))
                ?.let{return it}
        }
        return BoardFormat(smallestScreenWidthDp,screenWidthDp,screenHeightDp,
            orientation==Configuration.ORIENTATION_LANDSCAPE)
    }
    private fun needsRecreation(config:Configuration, next:BoardFormat=config.format()):Boolean{
        return palette.light!=isLight(config) || boardFormat.tablet!=next.tablet ||
            boardFormat.horizontal!=next.horizontal || boardFormat.lanes!=next.lanes
    }
    private fun updateOrientation(format:BoardFormat){
        var wideDisplay = false
        val displayShortDp = if(Build.VERSION.SDK_INT>=30 && !format.tablet){
            val display=windowManager.maximumWindowMetrics
            val bounds=display.bounds
            val scale=if(Build.VERSION.SDK_INT>=34)display.density else resources.displayMetrics.density
            wideDisplay=compactWideScreen(bounds.width(),bounds.height(),scale)
            (minOf(bounds.width(),bounds.height())/scale).toInt()
        } else 0
        val orientation=if(wideDisplay || format.allowRotation(displayShortDp,isInMultiWindowMode))
            ActivityInfo.SCREEN_ORIENTATION_FULL_USER else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        if(requestedOrientation!=orientation)requestedOrientation=orientation
    }
    internal fun selectBackground(mode:BackgroundMode){
        if(mode == backgroundMode)return
        backgroundMode=mode
        prefs.edit().putString("backgroundMode",mode.name).apply()
        ui.removeCallbacks(refreshConfiguration)
        if(needsRecreation(resources.configuration))recreate()
    }
    override fun onConfigurationChanged(newConfig:Configuration){
        homePreview?.dismiss()
        super.onConfigurationChanged(newConfig)
        applyPendingConfiguration()
    }
    // Read the latest window after layout, including resizes without an Activity
    // callback. Never infer grid dimensions from the keyboard-reduced board.
    private val refreshConfiguration=Runnable{
        if(!active || isFinishing || isDestroyed || isChangingConfigurations)return@Runnable
        val config=resources.configuration
        val next=config.format()
        updateOrientation(next)
        if(needsRecreation(config,next) && hasWindowFocus() && !board.editing && !pages.apps.multi &&
            (dialogPage==null || dialogPage is SettingsHub || dialogPage?.tag is SettingsSection)){
            recreate()
        }
    }
    internal fun applyPendingConfiguration(){
        ui.removeCallbacks(refreshConfiguration)
        ui.post(refreshConfiguration)
    }
    // Retain data across configuration changes, never old views or activities.
    private fun settingsPosition():SettingsPosition?{
        val page=dialogPage?:return null
        if(page is SettingsHub)return page.position()
        val active=page.settingPage()?:return null
        val path=mutableListOf(active)
        for(parent in parents.descendingIterator()){
            if(parent is SettingsHub){
                val hub=parent.position()
                return hub.copy(pages=hub.pages+path.asReversed())
            }
            path.add(parent.settingPage()?:break)
        }
        return SettingsPosition("",0,path.asReversed())
    }
    private data class Position(val board:Board.Session, val cubes:Map<String,StackCube>,
                                val drawer:AppsPane.Position?, val settings:SettingsPosition?,
                                val trial:NavigationTrial?)
    override fun onRetainNonConfigurationInstance():Any =
        Position(board.session(),stackCubes.toMap(),if(pages.drawer)pages.apps.position() else null,
            settingsPosition(),navigationTrial)

    override fun onCreate(state:Bundle?){
        introduceHome = state == null && !prefs.contains("deviceOnlyV2") && !prefs.contains("layout") &&
            intent.hasCategory(Intent.CATEGORY_LAUNCHER) && !intent.hasCategory(Intent.CATEGORY_HOME)
        val savedMode=prefs.getString("backgroundMode",null)
        backgroundMode=BackgroundMode.read(savedMode,prefs.contains("deviceOnlyV2")||prefs.contains("layout"))
        if(savedMode!=backgroundMode.name)prefs.edit().putString("backgroundMode",backgroundMode.name).apply()
        palette=MetroPalette(isLight(resources.configuration))
        setTheme(if(palette.light) R.style.MetroLight else R.style.Metro)
        super.onCreate(state)
        boardFormat=resources.configuration.format()
        updateOrientation(boardFormat)
        root.addOnLayoutChangeListener { _,l,t,r,b,oldL,oldT,oldR,oldB ->
            if(r-l!=oldR-oldL || b-t!=oldB-oldT)applyPendingConfiguration()
        }
        val position=lastNonConfigurationInstance as? Position
        // Android may recreate Home after reclaiming its process behind another app.
        wasAway=position==null && intent.hasCategory(Intent.CATEGORY_HOME)
        initialEntry=wasAway
        if(wasAway)gestureEntry=HomeGesture.take(this,intent,null,cold=true)
        // Preserve the previous master animation choice when splitting the switches.
        if(!prefs.contains("launchFlip")){
            val wasEnabled=prefs.getBoolean("live",true)
            prefs.edit().putBoolean("launchFlip",wasEnabled).putBoolean("returnFlip",wasEnabled).apply()
        }
        // Preserve user media, notes and coordinates from 0.1; discard unavailable demo backgrounds.
        if(!prefs.getBoolean("deviceOnlyV2",false)){
            val changes=prefs.edit().putBoolean("deviceOnlyV2",true)
            if(prefs.getString("wall","")!="localWall")changes.remove("wall")
            for(key in listOf("temperature","coords","condition","city","updated"))changes.remove(key)
            changes.apply()
        }
        // Old builds could show a second lock screen after the real keyguard.
        if (prefs.contains("cover.enabled") || prefs.contains("cover.wall") ||
            prefs.contains("cover.music") || prefs.contains("cover.counts") || prefs.contains("cover.pos")) {
            prefs.edit().remove("cover.enabled").remove("cover.wall").remove("cover.music")
                .remove("cover.counts").remove("cover.pos").apply()
        }
        root.setBackgroundColor(palette.background)
        window.setBackgroundDrawable(ColorDrawable(palette.background))
        // In edge-to-edge mode the opaque root already fills both insets.
        // Let it draw a continuous canvas instead of flashing two white strips.
        val barColor=if(Build.VERSION.SDK_INT>=30 && palette.light)Color.TRANSPARENT else palette.background
        window.statusBarColor=barColor
        window.navigationBarColor=barColor
        if(Build.VERSION.SDK_INT>=29){
            window.isStatusBarContrastEnforced=false
            window.isNavigationBarContrastEnforced=false
        }
        if(Build.VERSION.SDK_INT>=30){
            window.setDecorFitsSystemWindows(false)
            root.setOnApplyWindowInsetsListener{v,insets->
                val hidden=statusBarHidden
                val bars=if(hidden)WindowInsets.Type.navigationBars() or WindowInsets.Type.captionBar()
                    else WindowInsets.Type.systemBars()
                val p=insets.getInsets(bars or WindowInsets.Type.ime())
                val cutout=insets.getInsets(WindowInsets.Type.displayCutout())
                controlsTop=maxOf(p.top,cutout.top)
                startTop=if(hidden)maxOf(p.top,insets.displayCutout?.waterfallInsets?.top?:0) else controlsTop
                v.setPadding(maxOf(p.left,cutout.left),v.paddingTop,maxOf(p.right,cutout.right),maxOf(p.bottom,cutout.bottom))
                updateTopInset()
                insets
            }
        }else{
            if(palette.light)window.decorView.systemUiVisibility=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            if(Build.VERSION.SDK_INT>=28)root.setOnApplyWindowInsetsListener{_,insets->
                controlsTop=if(statusBarHidden)insets.displayCutout?.safeInsetTop?:0 else 0
                updateTopInset()
                insets
            }
        }
        root.addView(wallpaper,FILL,FILL)
        board.rules=TileRules(catalog::pinKey)
        board.canGroup=catalog::canGroup
        board.face={tile->when{
            tile.workspace!=null->StageFace(this,tile)
            tile.id.startsWith("widget:")->widgets.view(tile)
            tile.folder->FolderFace(this,tile)
            tile.stack->StackFace(this,tile)
            else->TileFace(this,tile)
        }}
        board.onOpen={tile,holder->
            when{
                tile.workspace!=null->windowLaunch.start(tile.id, split=true)
                tile.folder->board.openFolder(tile)
                tile.stack->open(((holder as ViewGroup).getChildAt(0) as StackFace).key,fromTile=true)
                else->open(tile.id,fromTile=true)
            }
        }
        board.onConfigure=::configureTile
        board.onEdit={editing->
            syncPreviewTargets()
            if(!editing){
                applyPendingConfiguration()
                if(active)weather.refreshIfDue()
            }
        }
        board.onRemoveFace=::removeStackApp
        board.onApps={pages.go(true)}
        board.onSettings={settings()}
        board.onSave=::save
        board.accent=accent
        if(position!=null)stackCubes.putAll(position.cubes)
        artwork.prune()
        loadBoard()
        widgets.cleanup(board.tiles)
        contentLayer.addView(pages,FILL,FILL)
        root.addView(contentLayer,FILL,FILL)
        setContentView(root)
        // PhoneWindow needs an installed decor view before it can supply the controller.
        if(Build.VERSION.SDK_INT>=30){
            val bars=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if(palette.light)bars else 0,bars)
        }
        if(statusBarHidden)applySystemBars()
        updateWall()
        // A rotation must not restore the other grid's scroll axis or undo history.
        val session=position?.board
        if(session!=null && session.horizontal==boardFormat.horizontal && session.lanes==boardFormat.lanes)
            board.restore(session)
        else board.restoreOffset(prefs.getInt(boardFormat.layout.offsetKey,0))
        if(position!=null){
            position.drawer?.let{pages.go(true,false);pages.apps.restore(it)}
            position.settings?.let{settings(it)}
            position.trial?.attach(this)
        }
        runCatching{getSystemService(LauncherApps::class.java)?.registerCallback(changes,ui)}
        scan.run()
    }
    private fun loadBoard(){
        val saved=mutableMapOf<BoardLayout,List<Tile>>()
        for(layout in BoardLayout.entries)load(layout.key)?.let{saved[layout]=it}

        // Migrate before any edit, even when the first launch after upgrade
        // is on the cover. Keep the six-column view the old version showed.
        val phone=BoardLayout.PHONE
        val wide=BoardLayout.WIDE
        val legacy=saved[phone]
        if(wide !in saved && legacy!=null && legacy.usesWideColumns()){
            val cover=TileGrid.normalize(legacy)
            saved[wide]=legacy
            saved[phone]=cover
            prefs.edit().putString(wide.key,encodeLayout(legacy)).putString(phone.key,encodeLayout(cover))
                .putInt(wide.offsetKey,prefs.getInt(phone.offsetKey,0)).remove(phone.offsetKey).apply()
        }

        val layout=boardFormat.layout
        val stored=saved[layout]
        board.load(layout.initial(saved) ?: initialTiles())
        // Commit the first placement of new pins, but don't overwrite a
        // custom layout just because a temporary resize displaced a tile.
        if((stored==null && (boardFormat.tablet || saved.isNotEmpty())) ||
            stored?.any { it.x<0 || it.y<0 }==true)save(board.tiles)
    }
    private fun encodeLayout(items:List<Tile>):String{
        val arr=JSONArray()
        items.forEach{
            val row=JSONArray().put(it.id).put(it.size).put(it.x).put(it.y)
            if(it.folder||it.stack)row.put(JSONArray(it.members)).put(it.title)
            it.workspace?.let { preset -> row.put(StagePins.encode(preset)).put(it.title) }
            arr.put(row)
        }
        return arr.toString()
    }
    private fun save(items:List<Tile>){
        val edit=prefs.edit().putString(boardFormat.layout.key,encodeLayout(items))
        // Sync pins, widget IDs and group contents atomically across existing layouts.
        for(layout in BoardLayout.entries){
            if(layout==boardFormat.layout)continue
            val other=load(layout.key) ?: continue
            val synced=items.withPlacements(other)
            if(synced!=other)edit.putString(layout.key,encodeLayout(synced))
        }
        edit.apply()
        stackCubes.keys.retainAll(items.filter{it.stack}.map{it.id}.toSet())
        syncPreviewTargets()
        album.sync()
    }
    private fun load(key:String):List<Tile>?=runCatching{
        val arr=JSONArray(prefs.getString(key,null)?:return@runCatching null)
        (0 until arr.length()).mapNotNull{i->
            val row=arr.optJSONArray(i)?:return@mapNotNull null
            val t=Tile(row.optString(0),row.optString(1,"m"),row.optInt(2,-1),row.optInt(3,-1))
            if(t.id.startsWith("workspace:")){
                val preset=StagePins.decode(row.optJSONArray(4))?:return@mapNotNull null
                return@mapNotNull t.copy(title=row.optString(5),workspace=preset)
            }
            if(!t.folder&&!t.stack)t else{
                val members=row.optJSONArray(4)?:return@mapNotNull null
                TileGrid.group(t.id,row.optString(5),(0 until members.length()).map{members.optString(it)},t,legacy=true)
            }
        }
    }.getOrNull()
    internal fun reset(){
        val edit=prefs.edit()
        StagePins.clearPending(prefs)
        for(layout in BoardLayout.entries)edit.remove(layout.key).remove(layout.offsetKey)
        edit.apply()
        val list=initialTiles()
        board.load(list);save(board.tiles);widgets.cleanup(board.tiles)
        home();board.top()
    }
    internal fun updateWall(){
        val name=prefs.getString("wall","").orEmpty()
        val bitmap=if(prefs.getBoolean("showWall",true))pictures.get(name) else null
        if(name=="localWall" && bitmap!=null)SavedWallpaper.remember(bitmap)
        renderWallpaper(bitmap, prefs.savedWallpaperPosition())
        widgets.refreshTheme()
        board.accent=accent;pages.apps.update()
    }
    internal fun renderWallpaper(bitmap:android.graphics.Bitmap?,position:WallpaperPosition){
        wallPosition=position
        wallVisible=bitmap!=null
        peopleFrost.source(bitmap)
        val cut=prefs.getBoolean("windowTiles",true)
        board.cutout=if(cut)bitmap else null
        wallpaper.image=if(cut)null else bitmap
        invalidateFaces()
    }
    internal fun moveWallpaper(position:WallpaperPosition){
        wallPosition=position
        wallpaper.invalidate()
        board.invalidateWallpaper()
    }
    private fun contentViews()=board.tileViews().mapNotNull{(it as? ViewGroup)?.getChildAt(0)}
    private fun faces()=contentViews().mapNotNull{if(it is StackFace)it.current else it as? TileFace}+
        board.folder?.faces().orEmpty()
    internal fun invalidateFaces(){
        (pageContent as? MetroPanel)?.status?.invoke()
        (dialogPage as? TileEditor)?.updateData()
        for(f in faces())f.refreshNotice()
        for(f in contentViews())if(f is FolderFace||f is StackFace||f is StageFace)f.invalidate()
    }
    // Limit notification text to the unlocked foreground and eligible tile packages.
    // Closed folders carry only a count. A cube may expose any of its app faces.
    internal fun syncPreviewTargets(){
        val folder = board.folder
        if (!active || board.editing || folder?.editing == true || pages.drawer || !tilesVisible ||
            !previewsEnabled || getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked != false) {
            LiveFeed.showPreviewsFor(emptySet())
            faces().forEach { it.clearPreview() }
            return
        }
        // Enabling text previews schedules another read of active notifications.
        if(pendingFeed)return
        val ids = if (folder?.page != null) folder.group.members else board.tiles.filter { it.canPreview }.flatMap {
            if (it.stack) it.members else listOf(it.id)
        }
        val blocked = hiddenPreviews
        val targets = ids.mapNotNullTo(mutableSetOf()) { id ->
            val entry = catalog.find(id) ?: return@mapNotNullTo null
            if (entry.secondary || entry.pkg in blocked) return@mapNotNullTo null
            if (id == "people" && catalog.pinKey(id) == "action:contacts") null else entry.pkg
        }
        LiveFeed.showPreviewsFor(targets)
    }
    internal fun updateNotificationStatus(){
        (pageContent as? MetroPanel)?.takeIf{it.tag==SettingsSection.LISTENER}?.status?.invoke()
        val page=dialogPage?:return
        page.findViewWithTag<TextView>("listenerStatus")?.text=listenerStatus()
        val preview=previewStatus()
        page.findViewWithTag<TextView>("previewStatus")?.text=preview
        (page as? SettingsHub)?.detail?.findViewWithTag<TextView>("previewStatus")?.text=preview
    }
    internal fun weatherChanged() {
        faces().filter { it.key == "weather" }.forEach { it.invalidate() }
        dialogPage?.findViewWithTag<TextView>("weatherStatus")?.text = weather.status()
    }
    internal fun refreshGestureStatus(){
        dialogPage?.findViewWithTag<TextView>("gestureStatus")?.text=gestureStatus()
        updateNavigationVisibility()
    }
    internal fun hideKeyboard(){
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(root.windowToken,0)
    }
    private fun revealPage(v:View, back:Boolean, animate:Boolean) {
        pages.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        v.isClickable=true
        v.isFocusableInTouchMode=true
        contentLayer.addView(v,FILL,FILL)
        // A full-page folder keeps its plain background even as its tiles leave.
        wallpaper.visibility=if(v is WallpaperEditor)View.VISIBLE else View.INVISIBLE
        dialogPage=v
        updateTopInset()
        v.requestFocus()
        refreshVisiblePage()
        syncPreviewTargets()
        if(animate){
            if(v is SettingsHub){
                animatePage(v.menu,back)
                v.detail?.let{animatePage(it,back)}
            }else animatePage(v,back)
        }
    }
    internal fun openSetting(section:SettingsSection,nested:Boolean=false){
        val hub=dialogPage as? SettingsHub
        if(hub!=null)hub.select(section,nested) else showPage(section.create(this,embedded=false))
    }
    internal fun refreshSettingsMenu(){
        (dialogPage as? SettingsHub)?.menu?.refresh?.invoke()
    }
    internal fun refreshVisiblePage(){
        refreshSettingsMenu()
        (pageContent as? MetroPanel)?.refresh?.invoke()
        (dialogPage as? TileEditor)?.returned()
    }
    internal fun closePage(){
        val v=dialogPage?:return
        hideKeyboard()
        contentLayer.removeView(v)
        dialogPage=null
        val previous=parents.pollLast()
        if(previous!=null)revealPage(previous,back=true,animate=true) else{
            wallpaper.visibility=View.VISIBLE
            updateTopInset()
            pages.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            syncPreviewTargets()
        }
        if((v is TileEditor || v is IconGallery) && dialogPage !is TileEditor)artwork.prune()
        applyPendingConfiguration()
    }
    internal fun showPage(v:View,animate:Boolean=true){
        board.resetFooter()
        hideKeyboard()
        dialogPage?.let {
            if(it===v)return
            parents.addLast(it)
            contentLayer.removeView(it)
        }
        revealPage(v,back=false,animate=animate)
    }
    internal fun dismissPages(){
        if(parents.any{it is TileEditor || it is IconGallery})artwork.prune()
        parents.clear()
        closePage()
    }
    internal fun home(){
        // The trial prompt is separate: testing the Home swipe must not cancel it.
        gestureDialogs.toList().asReversed().forEach { it.dismiss() }
        // HOME is also delivered when another app hands the user back to us.
        dismissPages();board.dismissPreview();board.closeFolder();board.finishEdit();pages.go(false,false)
    }
    internal fun pin(id:String,size:String="m"){
        dismissPages();pages.go(false,false);board.pin(id,size)
    }
    internal fun external(intent:Intent):Boolean=runCatching{
        startActivity(intent)
        launchedFromHome()
        true
    }.getOrElse{toast(tr("该设备没有提供此入口"));false}

    internal fun open(id:String,fromTile:Boolean=false){
        if(!active||isFinishing||isDestroyed||tileMotion.leaving)return
        tileMotion.finish()
        if (fromTile && FloatingWindowService.activeApp != null && FloatingWindowService.expandForTile(windowApp(id))) {
            launchedFromHome()
            pages.apps.recordLaunch(id)
            return
        }
        when(id){
            "theme"->{settings();return}
            "note"->{memo(false);return}
            "weather" -> {
                if (weather.localOnly && catalog.find(id) == null) {
                    bind(id, missing = true)
                    return
                }
                if (!weather.localOnly && (!weather.enabled || catalog.find(id) == null)) {
                    weatherSettings(fromTile = true)
                    return
                }
            }
        }
        if(fromTile)playTiles(id){
            val started=launch(id)
            if(started)returnTile=id
            started
        } else launch(id)
    }

    private fun launch(id:String):Boolean {
        if(!active||isFinishing||isDestroyed)return false
        // Recents can deliver the tap to Home while it still owns focus. A
        // launch then can succeed and immediately be covered by Home again.
        if(awaitingReturnFocus && !hasWindowFocus() && !isInMultiWindowMode){
            tileMotion.whenFocused { launch(id) }
            return true
        }
        // Only a completed Metro flip requests a cut. Direct launches retain system motion.
        val flags=if(tileMotion.dispatched)Intent.FLAG_ACTIVITY_NO_ANIMATION else 0
        if(id=="settings")return external(Intent(Settings.ACTION_SETTINGS).addFlags(flags))
        if(id=="battery")return external(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS).addFlags(flags))
        if(catalog.launch(id,flags)){launchedFromHome();pages.apps.recordLaunch(id);return true}
        if(AppInstance.secondary(id))toast(tr("分身不可用，请检查系统的应用分身设置"))
        else if(id in assignable)bind(id,true)
        else if(board.tiles.none{it.id==id})toast(tr("应用已不可用，请编辑磁贴移除或更换"))
        else choose(tr("应用已不可用"),listOf(tr("从开始屏幕取消固定"))){board.unpin(id)}
        return false
    }

    internal fun openWorkspace(id:String, intent:Intent) {
        playTiles(id) {
            // Some task switches still shrink HOME over a white wallpaper
            // despite NO_ANIMATION. Keep its last frame still under the board.
            val started = FloatingWindowService.dismiss(intent) || runCatching {
                val options=android.app.ActivityOptions.makeCustomAnimation(this,
                    if(reducedMotion()) 0 else R.anim.workspace_enter,
                    if(reducedMotion()) 0 else R.anim.workspace_hold)
                startActivity(intent, options.toBundle())
                true
            }.getOrElse { toast(tr("该设备没有提供此入口")); false }
            if(started)launchedFromHome()
            started
        }
    }
    private fun playTiles(tapped:String?=null,launch:(()->Boolean)?=null){
        val key=if(launch==null)"returnFlip" else "launchFlip"
        if(board.editing||pages.drawer||!tilesVisible||board.folder?.editing==true||
            !prefs.getBoolean(key,true)||!ValueAnimator.areAnimatorsEnabled()){
            launch?.invoke()
            return
        }
        val panel=board.folder
        if(panel!=null)tileMotion.play(panel.motionTiles(),panel.motionHeader(),tapped,launch)
        else tileMotion.play(board.motionTiles(),board.motionFooter(),tapped,launch)
    }
    override fun dispatchTouchEvent(event:MotionEvent):Boolean {
        val action=event.actionMasked
        if(action==MotionEvent.ACTION_DOWN){
            homePreview?.dismiss()
            if(tileMotion.leaving && (!active || !tileMotion.acceptsDown(event.downTime)))return true
            ui.removeCallbacks(releaseTouch)
            touching=true
            // Restore hit rectangles and pass this same DOWN to the real child.
            val returning=tileMotion.running && !tileMotion.leaving
            tileMotion.finish()
            alignReturnTouch=returning && dialogPage==null && !pages.drawer && !isInMultiWindowMode &&
                event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN) && board.returnTouchMissedTile(event)
        }else if(tileMotion.leaving)return true
        // Keep the whole gesture in the settled grid's coordinates. Dispatch
        // through the usual tap, long-press and scroll handlers exactly once.
        val handled=if(!alignReturnTouch)super.dispatchTouchEvent(event) else {
            val aligned=MotionEvent.obtain(event)
            try {
                aligned.setLocation(event.rawX,event.rawY)
                super.dispatchTouchEvent(aligned)
            } finally { aligned.recycle() }
        }
        if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL)alignReturnTouch=false
        if(action==MotionEvent.ACTION_UP && pages.drawer){
            ui.postDelayed(releaseTouch,ViewConfiguration.getPressedStateDuration().toLong())
        }else if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL ||
            (action==MotionEvent.ACTION_DOWN && !handled))releaseTouch.run()
        return handled
    }
    override fun onEnterAnimationComplete(){
        super.onEnterAnimationComplete()
        tileMotion.entered()
    }
    override fun onWindowFocusChanged(focus:Boolean){
        super.onWindowFocusChanged(focus)
        homePreview?.dismiss()
        if(focus){
            awaitingReturnFocus=false
            if(gestureReturn.active)tileMotion.entered()
            gestureReturn.complete()
        }
        if(focus && (statusBarHidden || managedNavigation))applySystemBars()
        tileMotion.focusChanged(focus)
        if(focus){applyPendingConfiguration(); updateNavigationVisibility(); (pageContent as? MetroPanel)?.status?.invoke(); (dialogPage as? TileEditor)?.updateData()}
        if(focus && active){
            // On large screens HOME can stay resumed beside a separate workspace.
            StagePins.applyPending(prefs, board)
            windowLaunch.onFocus()
        }
        if(active)syncPreviewTargets()
    }
    override fun onStart(){
        super.onStart()
        LiveFeed.onUpdate={invalidateFaces();updateNotificationStatus()}
        LiveFeed.onUnlock=::syncPreviewTargets
        widgets.listen(true)
    }
    override fun onResume(){
        super.onResume()
        returnTile=null
        ui.removeCallbacks(endHomePause)
        if(gestureReturn.resumeDuplicate())return
        endHomePause.run()
        val gesture=gestureEntry
        gestureEntry=null
        if(gesture!=null && !hasWindowFocus()){
            gestureReturn.begin()
            if(gesture==HomeGesture.Return.PREVIEW && LocalBridge.homeReturnActive){
                val preview=homePreview ?: HomePreview(this,root,tileMotion::entered).also { homePreview=it }
                preview.show()
            }
        }
        MetroActivation.resume(this)
        StagePins.applyPending(prefs, board)
        LanguagePacks.checkForUpdate(this)
        active=true
        awaitingReturnFocus=wasAway && !hasWindowFocus()
        tileMotion.finish(keepHidden=wasAway)
        pendingFeed=wasAway && board.isLaidOut && LiveFeed.connected
        if(!pendingFeed)syncPreviewTargets()
        LiveFeed.resume(this,deferSnapshot=pendingFeed)
        refreshStatus()
        applyPendingConfiguration()
        weather.resume()
        if (dialogPage == null && !pages.drawer && !board.editing) weather.refreshIfDue()
        invalidateFaces();updateNotificationStatus()
        // Some ROMs update the default app after delivering the role result.
        ui.removeCallbacks(refreshHome)
        ui.postDelayed(refreshHome, 350)
        MetroGestures.ensureRunning()
        MetroGestures.onStatusChanged = ::refreshGestureStatus
        refreshGestureStatus()
        if(SystemClock.elapsedRealtime()-lastScan>60000)scan.run()
        deviceData.resume();album.resume();ui.postDelayed(timer,1000)
        val animateEntry=tileEntry.consume(wasAway) || initialEntry || gesture!=null
        wasAway=false
        initialEntry=false
        if(animateEntry){
            if(board.isLaidOut)revealHome(true) else board.addOnLayoutChangeListener(object:View.OnLayoutChangeListener{
                override fun onLayoutChange(v:View,l:Int,t:Int,r:Int,b:Int,ol:Int,ot:Int,or:Int,ob:Int){
                    v.removeOnLayoutChangeListener(this)
                    if(active&&!tileMotion.running)revealHome(true)
                }
            })
        }else revealHome(false)
        if(pendingFeed && !tileMotion.running)applyTileUpdates()
    }
    private fun revealHome(animate:Boolean){
        // Set the first return pose before showing the container, in the same draw.
        if(animate){
            playTiles()
            if(gestureReturn.active)tileMotion.waitForGesture()
        }
        contentLayer.alpha=1f
    }
    override fun onPause(){
        // ColorOS delivers the second HOME as one synchronous pause / new
        // intent / resume. A real departure is cleaned up on the next UI turn.
        if(gestureReturn.pause())ui.post(endHomePause) else pauseHome()
        super.onPause()
    }
    private fun pauseHome(){
        homePreview?.dismiss()
        pendingFeed=false
        pendingStatus=null
        LiveFeed.pause()
        MetroGestures.onStatusChanged = null
        ui.removeCallbacks(releaseTouch)
        touching=false
        alignReturnTouch=false
        pages.appMenu?.close(false)
        ui.removeCallbacks(refreshHome)
        // HOME activities can be recreated without saved instance state after process death.
        val offsetKey=boardFormat.layout.offsetKey
        if(board.isLaidOut && !board.editing && board.restingOffset != prefs.getInt(offsetKey,0))
            prefs.edit().putInt(offsetKey,board.restingOffset).apply()
        tileEntry.paused(SystemClock.uptimeMillis(),tileMotion.dispatched)
        if(tileMotion.dispatched)wasAway=true
        tileMotion.paused()
        active=false;weather.pause();syncPreviewTargets();deviceData.pause();album.pause();ui.removeCallbacks(timer)
    }
    override fun onStop(){
        endHomePause.run()
        gestureReturn.complete()
        homePreview?.dismiss()
        // An overview round trip still needs fresh data and focus checks.
        // TileWave.Entry decides independently whether to animate.
        wasAway=getSystemService(PowerManager::class.java)?.isInteractive==true
        // Restore the tiles behind the background-only exit frame until revealHome.
        tileMotion.finish(keepHidden=tileMotion.dispatched)
        LiveFeed.onUpdate=null;LiveFeed.onUnlock=null;widgets.listen(false);super.onStop()
    }
    override fun onDestroy(){
        homePreview?.dismiss()
        windowLaunch.cancel()
        navigationTrial?.detach(isChangingConfigurations)
        gestureDialogs.toList().forEach { it.dismiss() }
        runCatching{getSystemService(LauncherApps::class.java)?.unregisterCallback(changes)}
        pendingCatalog=null;pendingStatus=null;tileMotion.finish()
        weather.close();deviceData.close();album.close();io.shutdownNow();ui.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
    override fun onNewIntent(intent:Intent){
        super.onNewIntent(intent)
        val isHome=intent.action==Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)
        if(gestureReturn.duplicate(isHome && !hasWindowFocus() && !wasAway && !tileMotion.leaving)){
            setIntent(intent)
            return
        }
        endHomePause.run()
        gestureEntry=if(wasAway)HomeGesture.take(this,intent,returnTile) else null
        windowLaunch.cancel();setIntent(intent);tileMotion.finish(keepHidden=wasAway);home()
    }
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed(){
        if(tileMotion.leaving){tileMotion.finish();return}
        tileMotion.finish()
        when{
            pages.appMenu!=null->pages.appMenu?.close()
            dialogPage is FolderPage->(dialogPage as FolderPage).panel.back()
            dialogPage is TileEditor->(dialogPage as TileEditor).back()
            (dialogPage as? SettingsHub)?.menu?.consumeBack?.invoke()==true->Unit
            (dialogPage as? MetroPanel)?.consumeBack?.invoke()==true->Unit
            pageContent is IconGallery->(pageContent as IconGallery).back()
            dialogPage!=null->closePage()
            board.dismissPreview()->Unit
            board.editing->board.finishEdit()
            pages.drawer->{if(!pages.apps.clearSearch())pages.go(false)}
            board.folder!=null->board.folder?.back()
            board.dismissFooter()->Unit
            board.offset>0->board.top()
            else->{
                val homeIntent=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                val current=homeIntent.resolveActivity(packageManager)?.packageName
                if(current!=packageName&&current!=null&&current!="android")moveTaskToBack(true)
            }
        }
    }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode==740||requestCode==741)deviceData.permissionsResult(requestCode)
        if(requestCode in 742..744)album.permissionResult(requestCode)
        if(requestCode==Weather.LOCATION_PERMISSION)weather.permissionResult()
        if(requestCode==747) {
            val granted=checkSelfPermission(android.Manifest.permission.READ_CONTACTS)==android.content.pm.PackageManager.PERMISSION_GRANTED
            prefs.edit().putBoolean("drawer.contacts",granted).apply()
            dialogPage?.findViewWithTag<Switch>("drawerContacts")?.isChecked=granted
            pages.apps.applyOptions()
            if(!granted)toast(tr("联系人搜索未开启"))
        }
        (pageContent as? MetroPanel)?.permissionResult?.invoke(requestCode)
        (pageContent as? MetroPanel)?.status?.invoke()
    }
    override fun onActivityResult(request:Int,result:Int,data:Intent?){
        super.onActivityResult(request,result,data)
        when(request){
            WindowLaunch.OVERLAY -> windowLaunch.overlayResult()
            PICK_LANGUAGE->if(result==RESULT_OK)data?.data?.let(::importLanguagePack)
            REQUEST_DEFAULT_HOME -> if (result != RESULT_OK && !homeStatus().selected)
                toast(tr("可在系统的「默认应用」中选择桌面"))
            745->if(result==RESULT_OK){
                data?.data?.takeIf{it.scheme=="content"&&it.authority in setOf("com.android.contacts","contacts")}?.let{uri->
                    external(Intent(Intent.ACTION_VIEW,uri))
                }
            }
            752->pages.apps.uninstallResult(result)
            710,711->widgets.result(request,result)
            720,721->if(result==RESULT_OK&&data!=null)importPictures(data,request==720)
            PICK_ICON,PICK_BACKGROUND->if(result==RESULT_OK){
                val uri=data?.data
                if(uri==null)toast(tr("无法读取图片"))
                else if(request==PICK_ICON)(dialogPage as? IconGallery)?.importIcon(uri)
                else (dialogPage as? TileEditor)?.importBackground(uri)
            }
        }
    }
}
