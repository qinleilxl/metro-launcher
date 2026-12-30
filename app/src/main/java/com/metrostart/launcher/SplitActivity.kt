package com.metrostart.launcher

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsAnimation
import android.view.inputmethod.InputMethodManager
import android.widget.*
import org.json.JSONArray
import java.util.concurrent.Executors

/** A separate task keeps the HOME activity's orientation, layout and back stack independent. */
class SplitActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("metro.v1", MODE_PRIVATE) }
    private companion object {
        const val LAST_LAYOUT = "split.last_layout"
        const val RAIL_RIGHT = "split.rail_right"
        const val SESSION = "window.session"
    }
    private val bridge by lazy { WindowBridge(this) { if (it != null) toast(it); finishAndRemoveTask() } }
    private val root: FrameLayout by lazy {
        object : FrameLayout(this@SplitActivity) {
            override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                // A fold may deliver the new dimensions before the layout
                // callback. Don't measure the apps with the old header height.
                if (ready && stage && !ending && MeasureSpec.getMode(widthSpec) == MeasureSpec.EXACTLY &&
                    MeasureSpec.getMode(heightSpec) == MeasureSpec.EXACTLY) {
                    val w = MeasureSpec.getSize(widthSpec) - paddingLeft - paddingRight
                    val h = MeasureSpec.getSize(heightSpec) - paddingTop - paddingBottom
                    if (w > 0 && h > 0) {
                        val top = SplitGeometry(SplitPattern.STAGE, w, h, resources.displayMetrics.density).boardTop
                        if (top != boardTop) {
                            setBoardTop(top)
                            tools.reset()
                        }
                    }
                }
                super.onMeasure(widthSpec, heightSpec)
            }
        }
    }
    private val tools by lazy { SplitTools(this) }
    private val board by lazy { SplitPaneLayout(this) }
    private val slots = ArrayList<Slot>()
    private val sessions = StageSessions<Slot> { it.unload() }
    private val pin = StagePin()
    private val activeTile get() = pin.id
    private val stagePixelBudget by lazy {
        val memory = ActivityManager.MemoryInfo()
        getSystemService(ActivityManager::class.java)?.getMemoryInfo(memory)
        WindowSizing.pixelsPerStageApp(memory.totalMem)
    }
    private val appsWorker = Executors.newSingleThreadExecutor()
    private val appOrder by lazy { SplitAppOrder(prefs) }
    private val strip by lazy { StageStrip(this, appsWorker, appOrder, ::addToRail) }
    private val header by lazy {
        StageHeader(this, back = {
            tools.reset()
            val main = slots.first()
            focus(main)
            main.canvas?.back()
        }, switch = {
            tools.reset()
            changeMode(SplitPattern.STAGE)
        }, pin = {
            tools.reset()
            pinStage()
        }, expand = {
            val app = slots.first().canvas
            if (app != null && (!AppInstance.secondary(app.component) || app.opened)) leave(app.component)
        })
    }
    private val backdrop by lazy { StageBackground(root, window, prefs, appsWorker) }
    // One continuous fade, anchored at the board even when the app drawer unfolds.
    private val shade by lazy {
        View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.TRANSPARENT, 0x2e000000, 0x79000000, 0xab000000.toInt(), 0xd6000000.toInt()))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = View.GONE
        }
    }
    private var apps = emptyList<SplitApp>()
    private var naming: StageNameDialog? = null
    private var stage = false
    private var largePattern = SplitPattern.LEFT_RIGHT
    private var pattern = SplitPattern.TOP_BOTTOM
    private var large = false
    private var compactLandscape = false
    private var ready = false
    private var catalogReady = false
    private var initialState: Bundle? = null
    private var connecting = false
    private var startupAttempt = 0
    private val retryStartup = Runnable { startWhenReady() }
    private var waiting: TextView? = null
    private var pendingLaunch: Intent? = null
    private var recentRequest = 0
    private var ending = false
    private var focused: Slot? = null
    private var selecting: Slot? = null
    private var keyboard = 0
    private var imeMoving = false
    private var afterKeyboard: Slot? = null
    private val resumeSelection = Runnable {
        val slot = afterKeyboard
        afterKeyboard = null
        if (slot != null) selectPreview(slot)
    }
    private var stripIme = false
    private var dismissingStrip = false
    private var railTouch = false
    private val stripOrigin = IntArray(2)
    private var started = false
    internal val interaction = WindowInteraction()
    private val screen = WindowScreen(this, ::screenChanged)
    // A task can remain STARTED behind the keyguard. Also gate the callbacks
    // that load or exchange slots after the engine finishes connecting.
    private val stopped get() = !started || !screen.available
    private val modeMotion by lazy { SplitTransition(window, root, board) }
    private val stripMotion by lazy {
        FloatingMotion(this, "pageSpeed") { strip.translationY = (it - 1f) * strip.layoutParams.height }
    }

    override fun onCreate(state: Bundle?) {
        // Opt in before window creation only when the system wallpaper is needed.
        // A wallpaper task transition can otherwise flash over the launcher's photo.
        if (prefs.getBoolean("showWall", true) && prefs.getString("wall", "").isNullOrBlank())
            setTheme(R.style.Metro_Split)
        super.onCreate(state)
        initialState = state?.takeIf { it.containsKey("windows") }
        board.railOnRight = state?.getBoolean(RAIL_RIGHT) ?: prefs.getBoolean(RAIL_RIGHT, false)
        setContentView(root)
        screen.watch()
        // A virtual display can own input focus when Android completes the
        // outer-edge swipe. The legacy synthetic Back key is then dropped.
        if (Build.VERSION.SDK_INT >= 33) {
            val callback = if (Build.VERSION.SDK_INT >= 34) object : android.window.OnBackAnimationCallback {
                override fun onBackStarted(event: android.window.BackEvent) {
                    board.systemBackStarted(event.swipeEdge == android.window.BackEvent.EDGE_RIGHT, event.touchY)
                }
                override fun onBackCancelled() = board.clearSystemBack()
                override fun onBackInvoked() = onBackPressed()
            } else android.window.OnBackInvokedCallback { onBackPressed() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
        }
        @Suppress("DEPRECATION")
        setTaskDescription(ActivityManager.TaskDescription(tr("分屏")))
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            root.setWindowInsetsAnimationCallback(object : WindowInsetsAnimation.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                private var current: WindowInsetsAnimation? = null
                override fun onPrepare(animation: WindowInsetsAnimation) {
                    if (animation.typeMask and WindowInsets.Type.ime() == 0) return
                    current = animation
                    imeMoving = true
                }

                override fun onProgress(insets: WindowInsets, runningAnimations: MutableList<WindowInsetsAnimation>) = insets

                override fun onEnd(animation: WindowInsetsAnimation) {
                    if (current !== animation) return
                    current = null
                    imeMoving = false
                    if (ready && !ending) revealInput()
                    if (afterKeyboard != null && keyboard == 0) {
                        root.removeCallbacks(resumeSelection)
                        root.postOnAnimation(resumeSelection)
                    }
                }
            })
            root.setOnApplyWindowInsetsListener { view, insets ->
                val p = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                    or WindowInsets.Type.mandatorySystemGestures())
                val paddingChanged = view.paddingTop != p.top || view.paddingBottom != p.bottom ||
                    view.paddingLeft != p.left || view.paddingRight != p.right
                view.setPadding(p.left, p.top, p.right, p.bottom)
                val ime = (insets.getInsets(WindowInsets.Type.ime()).bottom - p.bottom).coerceAtLeast(0)
                if (ime != keyboard) tools.reset()
                if (ready && paddingChanged) root.post { reflow() }
                keyboard = ime
                if (stage) updateStrip()
                revealInput()
                insets
            }
        }
        root.setBackgroundColor(Color.BLACK)
        root.addView(shade, FILL, 0)
        root.addView(board, FILL, FILL)
        root.addView(header, FILL, dp(48))
        header.visibility = View.GONE
        root.addView(strip, FILL, dp(52))
        strip.visibility = View.GONE
        root.addView(tools, FILL, FILL)
        board.onMenu = ::showTools
        board.hasApp = { (it as Slot).canvas != null }
        board.onAppBack = { pane ->
            val slot = pane as Slot
            focus(slot)
            slot.canvas?.back()
        }
        board.rail.menu = ::showTools
        board.rail.isAddCard = { (it as Slot).canvas == null }
        board.rail.select = { view ->
            val slot = view as Slot
            if (stage && !ending && slot in slots && slots.first() !== slot) {
                if (slot.canvas == null) strip.expand()
                else if (afterKeyboard != null) afterKeyboard = slot
                else if (Build.VERSION.SDK_INT >= 30 && (imeMoving || keyboard > 0)) {
                    // A half-height snapshot would stretch as the keyboard
                    // retreats. Only the latest selection needs a full turn.
                    afterKeyboard = slot
                    root.postDelayed(resumeSelection, 500L) // OEMs can omit onEnd.
                    window.insetsController?.hide(WindowInsets.Type.ime())
                } else selectPreview(slot)
            }
        }
        board.rail.remove = { view ->
            if (stage && !ending && view in slots && slots.first() !== view && (view as Slot).canvas != null)
                view.clear()
        }
        board.accent = windowAccent
        board.onGeometry = ::bindWindowSizes
        board.onStackGrip = { if (!large) visibleSlots().forEach { it.canvas?.prepareStackDrag() } }
        board.onResizing = { motion -> visibleSlots().forEach { it.canvas?.dragDivider(motion) } }
        repeat(WindowSizing.MAX_WINDOWS) { slots.add(Slot()) }
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> reflow() }
    }

    private fun showOpening() {
        if (waiting != null) return
        waiting = windowLabel(tr("正在打开…")).apply {
            gravity = Gravity.CENTER
            root.addView(this, FrameLayout.LayoutParams(FILL, dp(48), Gravity.CENTER))
        }
    }

    // After an APK update Android can recreate the old task with a stripped
    // base intent, then deliver the user's tile via onNewIntent before resume.
    // Resolve the request only now, before we bind or open any old windows.
    private fun startWhenReady() {
        if (connecting || ending || stopped || isFinishing || isDestroyed) return
        root.removeCallbacks(retryStartup)
        val request = pendingLaunch ?: intent
        val restored = if (pendingLaunch == null) restoreSession() ?: initialState else null
        val saved = restored?.getStringArray("windows")
        val first = request.getStringExtra(WINDOW_APP)?.takeIf { AppInstance.component(it) != null }
        val service = enhancedState()
        val decision = WindowTaskPolicy.startup(first != null || saved != null,
            service == ShizukuState.ALLOWED, startupAttempt)
        if (decision == WindowTaskPolicy.Startup.WAIT) {
            showOpening()
            root.postDelayed(retryStartup, 100L shl startupAttempt.coerceAtMost(3))
            startupAttempt++
            return
        }
        if (decision != WindowTaskPolicy.Startup.OPEN) {
            android.util.Log.w("MetroWindows", "Workspace startup: $decision, service=$service")
            toast(if (decision == WindowTaskPolicy.Startup.UNAVAILABLE) tr("请检查增强服务后重试。")
                else tr("应用已不可用"))
            finishAndRemoveTask()
            return
        }
        connecting = true
        if (intent.getStringExtra(SESSION) == null) setIntent(request)
        pendingLaunch = null
        initialState = null
        val openingTile = if (restored == null) request.getStringExtra(StagePins.TILE)
            else restored.getString(StagePins.TILE)
        val preset = if (saved == null) request.getStringExtra(StagePins.EXTRA)?.let {
            runCatching { StagePins.decode(org.json.JSONArray(it)) }.getOrNull()
        } else null
        if (preset != null || restored?.getBoolean("stage") == true) {
            // A cold board can wait several frames for its app list. Keep
            // the wallpaper visible while the display service connects.
            stageBackground(true)
            board.visibility = View.INVISIBLE
            showOpening()
            waiting?.setBackgroundColor(0x99080b0e.toInt())
        }
        var connected = false
        fun startWindows() {
            if (ending || ready || !connected || (preset != null && !catalogReady)) return
            screen.refresh()
            waiting?.let { root.removeView(it) }
            waiting = null
            board.visibility = View.VISIBLE
            if (preset != null) {
                val available = preset.resolve(apps.map { it.id })
                if (available.isEmpty()) {
                    toast(tr("应用已不可用"))
                    leave()
                    return
                }
                if (available.size < preset.apps.size) {
                    val kept = available.map { it.substringBefore('/') }.toSet()
                    val missing = preset.apps.filter { it.substringBefore('/') !in kept }
                    toast(tr("应用已不可用") + " · " + missing.joinToString { it.substringBefore('/') })
                }
                // Fill in saved order before switching to stage mode. The normal add action
                // inserts at the front of the rail and would reverse a restored combination.
                available.forEachIndexed { i, name ->
                    slots[i].load(name)
                }
                stage = true
                board.railOnRight = preset.railOnRight
                board.rail.restorePosition(if (available.size == preset.apps.size) preset.railPosition else 0f)
                prefs.edit().putString(LAST_LAYOUT, SplitPattern.STAGE.name).apply()
            } else if (saved == null) {
                slots.first().load(checkNotNull(first))
                val last = prefs.getString(LAST_LAYOUT, null)
                val layout = SplitPattern.entries.firstOrNull { it.name == last } ?: SplitPattern.LEFT_RIGHT
                stage = layout == SplitPattern.STAGE
                if (!stage) largePattern = layout
            } else {
                saved.take(slots.size).forEachIndexed { i, name ->
                    if (AppInstance.component(name) != null) slots[i].load(name)
                }
                stage = restored.getBoolean("stage")
                largePattern = SplitPattern.entries.firstOrNull { it.name == restored.getString("pattern") }
                    ?: SplitPattern.LEFT_RIGHT
                board.restoreRatios(restored.getFloatArray("ratios"))
                focus(slots.getOrNull(restored.getInt("focused")))
                if (stage) board.rail.restorePosition(restored.getFloat("rail_position"))
            }
            pin.bind(openingTile, currentPreset())
            ready = true
            if (!stage) refreshRecentApps()
            reflow(force = true)
            applyPendingLaunch()
        }
        bridge.start {
            connected = true
            bridge.enqueue { engine ->
                val clones = engine.cloneApps().orEmpty().toList()
                bridge.publish {
                    if (!ending) appsWorker.execute {
                        val available = loadApps(clones)
                        runOnUiThread {
                            if (ending) return@runOnUiThread
                            apps = available
                            catalogReady = true
                            slots.forEach { it.loadDividerIcon() }
                            if (ready) {
                                if (stage) render() else updateEmpty()
                                applyPendingLaunch()
                            } else startWindows()
                        }
                    }
                }
            }
            startWindows()
        }
    }

    // Recents can replay the task's base intent. Never tear down a live board
    // for it. A new launcher selection has its own token and is handled below.
    override fun onNewIntent(next: Intent) {
        super.onNewIntent(next)
        if (ending || AppInstance.component(next.getStringExtra(WINDOW_APP).orEmpty()) == null) return
        if (!WindowTaskPolicy.acceptLaunch(intent.getStringExtra(SESSION), next.getStringExtra(SESSION),
                next.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0,
                connecting || pendingLaunch != null || initialState != null ||
                    AppInstance.component(intent.getStringExtra(WINDOW_APP).orEmpty()) != null)) return
        pendingLaunch = next
        applyPendingLaunch()
    }

    private fun applyPendingLaunch() {
        val next = pendingLaunch ?: return
        if (!ready || !catalogReady || ending) return
        pendingLaunch = null
        val first = next.getStringExtra(WINDOW_APP) ?: return
        val preset = next.getStringExtra(StagePins.EXTRA)?.let {
            runCatching { StagePins.decode(JSONArray(it)) }.getOrNull() ?: return
        }
        val available = preset?.resolve(apps.map { it.id }) ?: listOf(first)
        if (available.isEmpty()) return toast(tr("应用已不可用"))
        if (preset != null && available.size < preset.apps.size) toast(tr("应用已不可用"))
        cancelSelection()
        tools.reset()
        naming?.dismiss()
        strip.collapse(animate = false)
        // Keep the base intent's session key for a system recreation. Reuse
        // existing displays, including when the saved order has changed.
        savePin()
        if (stage && preset == null) {
            val existing = slots.indexOfFirst { it.canvas?.component == first }
            if (existing >= 0) {
                pin.bind(null, null)
                if (existing > 0) promote(existing)
                render()
                saveSession()
                return
            }
        }
        val tile = next.getStringExtra(StagePins.TILE)
        val current = slots.filter { it.canvas != null }.associateBy { it.canvas!!.component }
        val liveOrder = current.keys.toList()
        if (stage) sessions.remember(activeTile, liveOrder)
        val names = sessions.order(tile, available)
        if (stage && tile != null && activeTile == tile && names == liveOrder) return
        val instances = names.map { it.substringBefore('/') }.toSet()
        val ordered = names.map { current[it] ?: sessions.take(it) ?: Slot() }
        for ((component, slot) in current) {
            if (slot in ordered) continue
            slot.previousMain = null
            if (stage && (preset != null || activeTile != null) && component.substringBefore('/') !in instances &&
                slot.canvas?.parkForSwitch() == true) sessions.park(component, slot)
            else slot.unload()
        }
        val empty = slots.filter { it.canvas == null }
        slots.clear()
        slots.addAll(ordered)
        repeat(WindowSizing.MAX_WINDOWS - ordered.size) { slots.add(empty.getOrNull(it) ?: Slot()) }
        selecting = null
        slots.forEach { it.previousMain = null }
        ordered.forEachIndexed { index, slot ->
            if (slot.canvas == null) slot.load(names[index], batch = true)
            else if (!stopped) slot.canvas?.suspendOutput(false)
        }
        if (preset != null) {
            stage = true
            board.railOnRight = preset.railOnRight
            board.rail.restorePosition(if (names.size == preset.apps.size) preset.railPosition else 0f)
            prefs.edit().putString(LAST_LAYOUT, SplitPattern.STAGE.name).apply()
        }
        pin.bind(tile, currentPreset())
        focus(slots.first())
        reflow(force = true)
        saveSession()
    }

    private fun loadApps(copies: List<String>): List<SplitApp> = runCatching {
        val entries = getSystemService(LauncherApps::class.java)!!.getActivityList(null, Process.myUserHandle())
            .filter { it.componentName.packageName != packageName &&
                it.componentName.className != "android.app.AppDetailsActivity" }
            .map { SplitApp(it, runCatching { it.label.toString() }.getOrDefault(it.componentName.packageName)) }
            .sortedBy { it.title.lowercase() }
        val clones = copies.groupBy { AppInstance.component(it)?.substringBefore('/') }
        val components = entries.mapTo(hashSetOf()) { it.id }
        val seen = hashSetOf<String>()
        entries.flatMap { item ->
            val pkg = item.info.componentName.packageName
            val siblings = clones[pkg].orEmpty().filter { id ->
                val name = AppInstance.component(id)
                (name == item.id || name !in components) && seen.add(id.substringBefore('/'))
            }
            listOf(item) + siblings.map { SplitApp(item.info, item.title, it) }
        }
    }.getOrDefault(emptyList())

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!ready || ending) return
        outState.putStringArray("windows", slots.map { it.canvas?.component.orEmpty() }.toTypedArray())
        outState.putString(StagePins.TILE, activeTile)
        outState.putBoolean("stage", stage)
        outState.putString("pattern", largePattern.name)
        outState.putFloatArray("ratios", board.savedRatios())
        outState.putInt("focused", slots.indexOf(focused))
        outState.putFloat("rail_position", board.rail.position)
        outState.putBoolean(RAIL_RIGHT, board.railOnRight)
    }

    private fun currentPreset(): StagePreset? {
        val components = slots.mapNotNull { it.canvas?.component }.distinctBy { it.substringBefore('/') }
        if (components.isEmpty()) return null
        return StagePreset(components, board.railWidth,
            board.rail.position.coerceIn(0f, WindowSizing.MAX_WINDOWS.toFloat()), board.railOnRight)
    }

    private fun savePin() {
        if (ready && !ending && stage && activeTile != null)
            pin.changed(currentPreset()) { id, preset -> StagePins.update(prefs, id, preset) }
    }

    private fun bindHeader() {
        header.bind(slots.first().canvas?.stageLabel, board.railOnRight, activeTile != null)
    }

    // Some Recents implementations recreate the root activity from the initial
    // Intent without its Bundle. Associate the last live rail with this launch
    // only. Never reuse the previous rail for a fresh split or a pinned preset.
    private fun saveSession() {
        if (ending || !ready) return
        val token = intent.getStringExtra(SESSION) ?: return
        if (!stage) return forgetSession()
        val data = StagePins.encode(currentPreset() ?: return forgetSession())
        prefs.edit().putString(SESSION, token).putString("split.rail", data.toString())
            .putString(StagePins.TILE, activeTile).apply()
    }

    private fun restoreSession(): Bundle? {
        val token = intent.getStringExtra(SESSION) ?: return null
        if (prefs.getString(SESSION, null) != token) return null
        val saved = runCatching { StagePins.decode(JSONArray(prefs.getString("split.rail", "[]"))) }
            .getOrNull() ?: return null
        board.railOnRight = saved.railOnRight
        return Bundle().apply {
            putStringArray("windows", saved.apps.toTypedArray())
            putString(StagePins.TILE, prefs.getString(StagePins.TILE, null))
            putBoolean("stage", true)
            putFloat("rail_position", saved.railPosition)
        }
    }

    private fun forgetSession() {
        val token = intent.getStringExtra(SESSION) ?: return
        if (prefs.getString(SESSION, null) == token)
            prefs.edit().remove(SESSION).remove("split.rail").remove(StagePins.TILE).apply()
    }

    private fun changeMode(layout: SplitPattern) {
        if (modeMotion.running || ending) return
        if (layout == pattern) {
            if (stage) {
                board.railOnRight = !board.railOnRight
                bindHeader()
                savePin()
                prefs.edit().putBoolean(RAIL_RIGHT, board.railOnRight).apply()
                saveSession()
            }
            return
        }
        modeMotion.start(if (layout.ordinal > pattern.ordinal) 1 else -1) {
            savePin()
            stage = layout == SplitPattern.STAGE
            // Only explicit choices change the next launch. A temporary fallback
            // on a cover screen must not overwrite a three/four-pane preference.
            if (!stage) largePattern = layout
            prefs.edit().putString(LAST_LAYOUT, layout.name).apply()
            if (stage && focused?.canvas != null) promote(slots.indexOf(focused))
            reflow(force = true)
        }
    }

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            railTouch = false
            if (modeMotion.exchanging) {
                board.rail.getLocationOnScreen(stripOrigin)
                railTouch = event.rawX - stripOrigin[0] in 0f..board.rail.width.toFloat() &&
                    event.rawY - stripOrigin[1] in 0f..board.rail.height.toFloat()
                if (!railTouch) modeMotion.completeExchange()
            }
        }
        if (modeMotion.running && !(modeMotion.exchanging && railTouch)) return true
        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            dismissingStrip = false
            if (stage && strip.expanded) {
                strip.getLocationOnScreen(stripOrigin)
                if (event.rawY < stripOrigin[1] || event.rawY >= stripOrigin[1] + strip.height) {
                    // The first tap closes search. Never pass that tap through to a live app.
                    dismissingStrip = true
                    strip.collapse()
                }
            }
        }
        if (dismissingStrip) return true
        return super.dispatchTouchEvent(event)
    }

    private fun updateStrip(): Int {
        val w = (root.width - root.paddingLeft - root.paddingRight).coerceAtLeast(1)
        val h = (root.height - root.paddingTop - root.paddingBottom).coerceAtLeast(1)
        val layout = SplitGeometry(SplitPattern.STAGE, w, h, resources.displayMetrics.density)
        strip.viewport(w, h, keyboard)
        fun place(view: View, top: Int, height: Int = view.layoutParams.height) {
            val params = view.layoutParams as FrameLayout.LayoutParams
            if (params.height != height || params.topMargin != top) {
                params.height = height
                params.topMargin = top
                view.layoutParams = params
            }
        }
        // The expanded search can slide above a tall IME. The board and the
        // unexpanded strip never follow the current number of apps.
        val top = if (strip.editing && keyboard > 0) minOf(layout.stripTop,
            (h - keyboard - strip.layoutParams.height).coerceAtLeast(0)) else layout.stripTop
        val fade = minOf(layout.boardTop, dp(196))
        place(shade, layout.boardTop - fade, fade)
        place(strip, top)
        place(header, layout.stripTop - layout.actionsHeight, layout.actionsHeight)
        header.visibility = if (layout.actionsHeight > 0) View.VISIBLE else View.GONE
        return layout.boardTop
    }

    private fun stageBackground(show: Boolean) = backdrop.show(show)

    private val boardTop get() = (board.layoutParams as FrameLayout.LayoutParams).topMargin

    private fun setBoardTop(top: Int) {
        for (layer in listOf(board, tools)) layer.layoutParams =
            FrameLayout.LayoutParams(FILL, FILL).apply { topMargin = top }
    }

    private fun reflow(force: Boolean = false) {
        if (!ready || ending || root.width <= 0 || root.height <= 0) return
        naming?.fitWidth(root.width - root.paddingLeft - root.paddingRight)
        val density = resources.displayMetrics.density
        val compact = root.width > root.height && compactWideScreen(root.width, root.height, density)
        val next = if (stage) SplitPattern.STAGE else
            WindowSizing.pattern(root.width, root.height, density, largePattern, compact)
        val wide = WindowSizing.pattern(root.width, root.height, density,
            SplitPattern.LEFT_RIGHT) == SplitPattern.LEFT_RIGHT
        val bar = if (stage) updateStrip() else 0
        val previous = boardTop
        if (!force && next == pattern && large == wide && compactLandscape == compact && previous == bar) return
        if (previous != bar) setBoardTop(bar)
        if (stage && strip.visibility != View.VISIBLE) {
            stageBackground(true)
            shade.visibility = View.VISIBLE
            strip.visibility = View.VISIBLE
            refreshRecentApps()
            stripMotion.set(0f)
            stripMotion.turn(1f, 190L)
        } else if (!stage && strip.visibility != View.GONE) {
            strip.collapse(animate = false)
            shade.visibility = View.GONE
            strip.visibility = View.GONE
            header.visibility = View.GONE
            stageBackground(false)
        }
        pattern = next
        large = wide
        compactLandscape = compact
        tools.reset()
        render()
    }

    private fun refreshRecentApps() {
        if (!ready || ending || stopped) return
        val request = ++recentRequest
        bridge.enqueue { engine ->
            val recent = runCatching { engine.recentApps().orEmpty().toList() }.getOrDefault(emptyList())
            bridge.publish {
                if (request != recentRequest || ending || stopped) return@publish
                appOrder.recent = recent
                if (stage) strip.refreshOrder() else if (catalogReady) updateEmpty()
            }
        }
    }

    // Only the divider is permanent. Pane actions appear over their own content,
    // and the workspace actions follow the main divider even in a 3/4-pane split.
    private fun showTools() {
        if (ending || modeMotion.running || !ready || board.width == 0 || board.height == 0) return
        tools.reset()
        val viewport = (board.height - keyboard + root.scrollY).coerceIn(1, board.height)
        fun centre(view: LinearLayout, x: Int, y: Int, across: Boolean = true,
                   maxWidth: Int = board.width, maxHeight: Int = viewport) {
            val w = minOf(maxWidth, dp(if (across) 44 * view.childCount + 8 else 48))
            val h = minOf(maxHeight, dp(if (across) 48 else 44 * view.childCount + 8))
            tools.addView(view, FrameLayout.LayoutParams(w, h).apply {
                leftMargin = (x - w / 2).coerceIn(0, board.width - w)
                topMargin = (y + board.translationY.toInt() - h / 2).coerceIn(0, viewport - h)
            })
        }
        val first = slots.first()
        // In a staggered grid, put the menu on the one continuous divider.
        // Use the lower panes' origins since an IME can shorten an upper pane.
        val staggeredRows = pattern == SplitPattern.FOUR && slots[2].top != slots[3].top
        val across = !stage && !staggeredRows && pattern != SplitPattern.LEFT_RIGHT && pattern != SplitPattern.LEFT_TWO
        val actions = windowToolbar()
        if (!across) {
            actions.orientation = LinearLayout.VERTICAL
            actions.pad(2, 4)
        }
        fun addAction(icon: WindowIcon? = null, layout: SplitPattern? = null, action: () -> Unit) {
            val button = WindowButton(this, icon, layout) {
                tools.reset()
                action()
            }.apply {
                isSelected = layout == pattern
                if (layout == SplitPattern.STAGE) {
                    if (board.railOnRight) scaleX = -1f
                    if (isSelected) {
                        contentDescription = tr("切换侧栏位置")
                        tooltipText = contentDescription
                    }
                }
            }
            actions.addView(button, LinearLayout.LayoutParams(if (across) 0 else FILL, if (across) FILL else 0, 1f))
        }
        val layouts = when {
            large -> SplitPattern.entries
            compactLandscape -> listOf(SplitPattern.TOP_BOTTOM, SplitPattern.LEFT_RIGHT, SplitPattern.STAGE)
            else -> listOf(SplitPattern.TOP_BOTTOM, SplitPattern.STAGE)
        }
        for (layout in layouts) {
            addAction(layout = layout) { changeMode(layout) }
        }
        addAction(WindowIcon.SWAP) { rotate() }
        if (stage && activeTile == null && first.canvas != null) addAction(WindowIcon.PIN) { pinStage() }
        addAction(WindowIcon.EXIT) { leave() }
        val gap = if (stage && board.railOnRight) (first.right + board.rail.left) / 2
            else if (stage) (first.left + board.rail.right) / 2
            else if (across) (first.bottom + slots[if (pattern == SplitPattern.FOUR) 2 else 1].top) / 2
            else (first.right + slots[1].left) / 2
        centre(actions, if (across) board.width / 2 else gap, if (across) gap else board.height / 2, across)
        for (slot in visibleSlots()) {
            val top = maxOf(slot.top, -board.translationY.toInt())
            val bottom = minOf(slot.bottom, viewport - board.translationY.toInt())
            if (bottom - top < dp(32)) continue
            val buttons = slot.buttons() ?: continue
            // Reserve the part of a very shallow pane occupied by the divider menu.
            val usableTop = if (across && top >= gap) maxOf(top, gap + dp(26)) else top
            val usableBottom = if (across && bottom <= gap) minOf(bottom, gap - dp(26)) else bottom
            if (usableBottom <= usableTop) continue
            val usableLeft = if (!across && slot.left >= gap) maxOf(slot.left, gap + dp(25)) else slot.left
            val usableRight = if (!across && slot.right <= gap) minOf(slot.right, gap - dp(25)) else slot.right
            if (usableRight <= usableLeft) continue
            centre(buttons, (usableLeft + usableRight) / 2, (usableTop + usableBottom) / 2,
                maxWidth = usableRight - usableLeft, maxHeight = usableBottom - usableTop)
        }
        tools.show()
    }

    private fun pinStage() {
        if (ending || !stage || naming != null || activeTile != null) return
        val preset = currentPreset() ?: return
        val labels = preset.apps.map { id ->
            apps.find { it.id == id }?.title ?: id.substringBefore('/')
        }
        val dialog = workspaceNameDialog(labels) { title ->
            // The user can change the main app after pinning, before the
            // first tap on the new tile. Track that selection from now on.
            pin.bind(StagePins.pin(this, preset, title), preset)
            bindHeader()
            savePin()
        }
        naming = dialog
        dialog.setOnDismissListener { if (naming === it) naming = null }
        dialog.show()
    }

    private fun rotate() {
        if (stage) {
            val next = slots.drop(1).firstOrNull { it.canvas != null } ?: return
            modeMotion.exchange(slots.first(), next.canvas ?: return) {
                if (stage && !ending && !stopped && next.canvas != null) {
                    next.canvas?.component?.let(appOrder::select)
                    slots.add(slots.removeAt(0))
                    render()
                }
            }
            return
        }
        // A fold hides slots 3 and 4, keeping displays detached until brought back into view.
        val n = maxOf(pattern.count, slots.indexOfLast { it.canvas != null } + 1)
        modeMotion.start(1) {
            slots.add(n - 1, slots.removeAt(0))
            render()
        }
    }

    private fun selectPreview(slot: Slot) = modeMotion.select {
        val app = slot.canvas ?: return@select
        if (!stage || ending || stopped || slots.indexOf(slot) <= 0) return@select
        modeMotion.exchange(slots.first(), app) {
            if (stage && !ending && !stopped && slot.canvas === app && slots.indexOf(slot) > 0) {
                appOrder.select(app.component)
                promote(slots.indexOf(slot))
                render()
            }
        }
    }

    private fun cancelSelection() {
        root.removeCallbacks(resumeSelection)
        afterKeyboard = null
        modeMotion.finish()
    }

    private fun promote(index: Int) {
        if (index !in 1 until slots.size || slots[index].canvas == null) return
        if (stage) slots[index].previousMain = slots.first().canvas
        java.util.Collections.swap(slots, 0, index)
    }

    private fun visibleSlots(): List<Slot> {
        if (!stage) return slots.take(pattern.count)
        return slots.take(WindowSizing.stageSlots(slots.count { it.canvas != null }))
    }

    private fun addToRail(item: SplitApp) {
        if (!stage || ending) return
        tools.reset()
        val name = item.id
        val index = slots.indexOfFirst { it.canvas?.component?.substringBefore('/') == item.instance }
        if (index >= 0) {
            if (index > 0) board.rail.smoothScrollBy(0, slots[index].top)
            return
        }
        val slot = slots.firstOrNull { it.canvas == null }
            ?: return toast(tr("工作台已满，请先向屏幕外侧滑出一个窗口"))
        slot.load(name, fromStrip = true)
    }

    private fun render(added: Slot? = null) {
        if (stage) {
            slots.sortBy { it.canvas == null }
            strip.show(apps, usedInstances())
        }
        val visible = visibleSlots()
        slots.forEachIndexed { index, slot -> slot.thumbnail(stage && index > 0) }
        if (stage) {
            bindHeader()
            savePin()
        }
        board.show(pattern, visible, added)
        if (stage || focused !in visible) focus(visible.firstOrNull { it.canvas != null })
        updateEmpty()
    }

    private fun bindWindowSizes(geometry: SplitGeometry) {
        val full = if (stage) geometry.screen.buffer(resources.displayMetrics.densityDpi, stagePixelBudget) else null
        for (slot in slots) slot.bindSize(full, geometry.height, geometry.stackLimit)
        if (stage && keyboard > 0) revealInput(geometry.height)
    }

    private fun focus(slot: Slot?) {
        focused = slot
        revealInput()
    }

    private fun revealInput(boardHeight: Int = board.height) {
        if (keyboard == 0) stripIme = false
        else if (stage && (strip.editing || naming != null)) stripIme = true
        val active = selecting?.takeIf { it.findFocus() is EditText && it.canvas == null } ?: focused
        if (stage) {
            val main = slots.firstOrNull()
            val editingMain = !stripIme && active === main && main?.canvas != null
            val fit = WindowSizing.stageInput(boardTop, boardHeight, if (editingMain) keyboard else 0,
                resources.displayMetrics.density, main?.canvas?.stagePortraitWidth ?: 0)
            root.scrollTo(0, fit.pan)
            main?.canvas?.stageKeyboard(boardHeight - fit.height, imeMoving)
            // Some IMEs send the final inset long before the keys are visible.
            // Clipping the slot here would cut off the full-size transition frame.
            if (editingMain || stripIme) return board.revealEditor(null, 0)
        } else root.scrollTo(0, 0)
        board.revealEditor(active, keyboard)
    }

    private fun usedInstances() = slots.mapNotNull { it.canvas?.component?.substringBefore('/') }.toSet()

    private fun updateEmpty() {
        val empty = visibleSlots().filter { it.canvas == null }
        if (selecting !in empty) selecting = empty.firstOrNull()
        empty.forEach { it.empty(!stage && it === selecting) }
    }

    private inner class Slot : FrameLayout(this@SplitActivity) {
        var canvas: WindowCanvas? = null
            private set
        var previousMain: WindowCanvas? = null
        private var small = false

        init {
            setBackgroundColor(0xff151515.toInt())
        }

        fun thumbnail(rail: Boolean) {
            small = rail
            if (small || !stage) previousMain = null
            importantForAccessibility = if (small) IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                else IMPORTANT_FOR_ACCESSIBILITY_AUTO
            val app = canvas
            if (app != null) app.stageLabel = apps.find { it.id == app.component }?.title
                ?: app.component.substringBefore('/')
            if (app != null) app.onRail = rail
            contentDescription = if (!small) null else if (app == null) tr("选择应用")
                else tr("切换到主窗口") + " · " + app.stageLabel
        }

        private fun stageResult(result: StageResult) {
            val previous = previousMain ?: return
            previousMain = null
            // Roll back only this exchange, never a later selection. The failed
            // card stays in its original position and can be tapped again.
            if (result == StageResult.READY || !stage || ending || stopped || slots.first() !== this || !previous.opened) return
            val index = slots.indexOfFirst { it.canvas === previous }
            if (index <= 0) return
            java.util.Collections.swap(slots, 0, index)
            render()
        }

        fun bindSize(full: WindowSizing.Buffer?, height: Int, stack: WindowSizing.Buffer?) {
            val app = canvas ?: return
            app.railOnRight = board.railOnRight
            app.tabletPane = !stage && (large || pattern == SplitPattern.LEFT_RIGHT)
            val main = if (small) null else full
            val card = if (small) full else null
            val stageHeight = if (main != null) height else 0
            if (app.stageBuffer == main && app.retainedPreview == card && app.stackLimit == stack &&
                app.stageHeight == stageHeight) return
            app.stackLimit = stack
            app.stageHeight = stageHeight
            app.stageBuffer = main
            app.retainedPreview = card
            app.forceLayout()
            forceLayout()
        }

        private fun showChooser() {
            // Only promote a newly requested app, never rearrange a restored rail.
            if (!stage || !small || ending || stopped || canvas == null) return
            strip.collapse()
            tools.reset()
            promote(slots.indexOf(this))
            render()
        }

        fun loadDividerIcon() {
            val target = canvas ?: return
            val item = apps.firstOrNull { it.id == target.component } ?: return
            if (!appsWorker.isShutdown) appsWorker.execute {
                val image = item.loadIcon(resources) ?: return@execute
                runOnUiThread {
                    if (!ending && canvas === target) target.dividerPreview?.bind(image)
                }
            }
        }

        fun load(name: String, fromStrip: Boolean = false, batch: Boolean = false) {
            if (hasFocus()) getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
            removeAllViews()
            // Both pickers can add an app that is parked by another tile.
            // Move its entire Slot so all callbacks keep their original owner.
            val cached = if (ready && !batch) sessions.take(name) else null
            if (cached != null) {
                slots[slots.indexOf(this)] = cached
                if (!stopped) cached.canvas?.suspendOutput(false)
            } else {
                val app = WindowCanvas(context, bridge, name, ::clear, split = true,
                    onSelection = if (fromStrip) ::showChooser else null,
                    onStageResult = ::stageResult) { focus(this) }
                if (stopped) app.suspendOutput(true)
                canvas = app
                addView(app, FILL, FILL)
                loadDividerIcon()
            }
            if (batch) return
            val target = cached ?: this
            if (stage) {
                if (slots.first() !== target) {
                    slots.remove(target)
                    slots.add(1, target)
                }
                render(target)
            } else {
                focus(target)
                if (cached != null) render() else if (ready) updateEmpty()
            }
        }

        fun buttons(): LinearLayout? {
            val app = canvas ?: return null
            val buttons = windowToolbar()
            fun action(icon: WindowIcon, run: () -> Unit) {
                buttons.weight(WindowButton(context, icon) {
                    tools.reset()
                    if (canvas === app) run()
                }, FILL)
            }
            if (!small) {
                action(WindowIcon.BACK) { focus(this); app.back() }
                if (!AppInstance.secondary(app.component) || app.opened) action(WindowIcon.EXPAND) { leave(app.component) }
            }
            action(WindowIcon.CLOSE) { clear() }
            return buttons
        }

        fun unload() {
            previousMain = null
            canvas?.dispose()
            canvas = null
            removeAllViews()
        }

        fun clear() {
            unload()
            tools.reset()
            selecting = this
            if (focused === this) focus(visibleSlots().firstOrNull { it.canvas != null })
            if (stage) render() else updateEmpty()
        }

        fun empty(inline: Boolean) {
            val available = if (inline && !small) appOrder.choices(apps, usedInstances()) else emptyList()
            if (inline && !small) (getChildAt(0) as? SplitPicker)?.let {
                it.show(available)
                return
            }
            removeAllViews()
            if (small) return // StageRail draws and handles its own trailing add card.
            if (!inline) {
                addView(windowLabel("＋").apply {
                    gravity = Gravity.CENTER
                    contentDescription = tr("选择应用")
                    fitLine(24, 44)
                    press {
                        if (stage) strip.expand()
                        else { selecting = this@Slot; updateEmpty() }
                    }
                }, FILL, FILL)
                return
            }

            addView(SplitPicker(context, appsWorker, available) {
                if (!ending && canvas == null && this === selecting) {
                    appOrder.select(it)
                    load(it)
                }
            }, FILL, FILL)
        }
    }

    override fun onConfigurationChanged(config: Configuration) {
        super.onConfigurationChanged(config)
        cancelSelection()
        root.post {
            if (!ending && ready) {
                if (stage) stageBackground(true)
                reflow(force = true)
                slots.forEach { it.canvas?.refresh() }
            }
        }
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        when {
            stage && strip.expanded -> strip.collapse()
            tools.visibility == View.VISIBLE -> tools.dismiss()
            board.forwardSystemBack() -> Unit
            // Back and Home should both leave the live workspace in Recents.
            // Only the explicit exit/fullscreen actions tear down its displays.
            !ending -> if (!moveTaskToBack(true)) {
                startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        board.clearSystemBack()
    }

    private fun leave(fullscreen: String? = null, removeTask: Boolean = true) {
        if (ending) return
        savePin()
        if (removeTask || isFinishing) forgetSession()
        ending = true
        cancelSelection()
        slots.forEach { it.canvas?.dispose() }
        sessions.releaseParked()
        bridge.shutdown {
            if (fullscreen != null && !isDestroyed && !isFinishing) {
                if (screen.refresh() && !launchWindowFullscreen(fullscreen)) toast(tr("应用不可用或已在其他窗口打开"))
                finishAndRemoveTask()
            }
        }
        if (removeTask && fullscreen == null) finishAndRemoveTask()
    }

    override fun onStart() {
        super.onStart()
        if (stage && !ending) stageBackground(true)
        screen.refresh()
        started = true
        // HOME is excluded. Clear an inherited exclude flag on this task only.
        if (!ending && !isFinishing && Build.VERSION.SDK_INT >= 29) runCatching {
            val tasks = getSystemService(ActivityManager::class.java)?.appTasks.orEmpty()
            for (task in tasks) {
                val info = task.taskInfo
                if (info.taskId == taskId && info.baseIntent.component == componentName) {
                    task.setExcludeFromRecents(false)
                    break
                }
            }
        }
        if (!stopped && !ending) resumeWorkspace()
    }

    private fun screenChanged(available: Boolean) {
        if (ending) return
        if (!available) {
            root.removeCallbacks(retryStartup)
            ++recentRequest
            cancelSelection()
            parkWorkspace()
        } else if (started && !isFinishing) {
            resumeWorkspace()
            if (interaction.session != null) startWhenReady()
        }
    }

    private fun resumeWorkspace() {
        slots.forEach { it.canvas?.suspendOutput(false) }
        refreshRecentApps()
    }

    private fun canRetainWorkspace() = stage && !ending && !isFinishing && !isChangingConfigurations &&
        screen.refresh()

    override fun onPause() {
        interaction.pause()
        slots.forEach { it.canvas?.pauseChecks() }
        root.removeCallbacks(retryStartup)
        savePin() // Home may consume the updated tile before onStop is delivered.
        if (canRetainWorkspace()) slots.forEach { it.canvas?.prepareReturn() }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        screen.refresh()
        interaction.resume()
        startWhenReady()
        // A translucent dialog can pause us without stopping the board.
        slots.forEach { it.canvas?.resumeChecks() }
    }

    override fun onStop() {
        super.onStop()
        tools.reset()
        if (stage) strip.collapse(animate = false)
        imeMoving = false
        cancelSelection()
        saveSession()
        started = false
        ++recentRequest
        if (!ending) {
            val retain = canRetainWorkspace()
            slots.forEach { it.canvas?.suspendOutput(true, retain, pausePlayback = stage) }
        }
    }

    private fun parkWorkspace() {
        if (ending) return
        sessions.forEachParked { it.canvas?.discardUnusedFrame(force = true) }
        slots.forEach { slot ->
            if (stopped) slot.canvas?.suspendOutput(true, pausePlayback = stage)
            else slot.canvas?.discardUnusedFrame(force = true)
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
            sessions.releaseParked()
            parkWorkspace()
        }
    }

    override fun onDestroy() {
        root.removeCallbacks(retryStartup)
        screen.close()
        cancelSelection()
        tools.reset()
        stripMotion.cancel()
        strip.dispose()
        naming?.dismiss()
        appsWorker.shutdownNow()
        leave(removeTask = false)
        super.onDestroy()
    }
}
