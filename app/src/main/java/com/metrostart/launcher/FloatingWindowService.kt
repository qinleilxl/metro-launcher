package com.metrostart.launcher

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.*
import android.view.WindowManager.LayoutParams
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.roundToInt

/** One opt-in, user-visible app window. No gesture accessibility service or screen capture. */
class FloatingWindowService : Service() {
    companion object {
        // Aliases in one profile share the same window. Different profiles never
        // consume each other's tile launches, even when the window is minimized.
        private var current: FloatingWindowService? = null
        internal val activeApp get() = current?.requested

        internal fun dismiss(next: Intent? = null): Boolean {
            val service = current ?: return false
            if (next == null) service.leave() else service.follow(next)
            return true
        }

        internal fun expandForTile(component: String?): Boolean {
            val service = current ?: return false
            val app = service.requested ?: return false
            if (component == null || AppInstance.packageKey(component, null) != AppInstance.packageKey(app, null))
                return false
            service.fullscreen(app)
            return true
        }
    }
    private val overlayChanged = AppOpsManager.OnOpChangedListener { _, pkg ->
        if (pkg == packageName && !Settings.canDrawOverlays(this)) stopSelf()
    }
    private val screen = WindowScreen(this, ::screenChanged)
    private val displays by lazy { getSystemService(DisplayManager::class.java)!! }
    private val displayChanges = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) {
            if (id == Display.DEFAULT_DISPLAY && added && !ending && screen.refresh()) scheduleBounds()
        }
    }
    private val host by lazy {
        if (Build.VERSION.SDK_INT >= 30) {
            val display = displays.getDisplay(Display.DEFAULT_DISPLAY)
            createDisplayContext(display).createWindowContext(LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        } else this
    }
    private val manager by lazy { host.getSystemService(WindowManager::class.java)!! }
    private val params = LayoutParams(LayoutParams.TYPE_APPLICATION_OVERLAY).apply {
        flags = LayoutParams.FLAG_NOT_TOUCH_MODAL or LayoutParams.FLAG_NOT_FOCUSABLE or
            LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_HARDWARE_ACCELERATED
        format = PixelFormat.TRANSLUCENT
        gravity = Gravity.TOP or Gravity.LEFT
        if (Build.VERSION.SDK_INT >= 30) {
            fitInsetsTypes = 0
            // bounds() already excludes the cutout, even on a rotated cover.
            layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        // WindowManager otherwise animates the move from the union bounds to
        // the thumbnail a second time, and pushes the return off screen.
        if (Build.VERSION.SDK_INT >= 34) setCanPlayMoveAnimation(false)
        title = "Metro Launcher"
    }
    private val bridge by lazy { WindowBridge(this) { if (it != null) toast(it); stopSelf() } }
    // The outer surface is only larger than the window during a minimize/restore turn.
    private val stage: FrameLayout by lazy { object : FrameLayout(host) {
        init {
            // WindowManager reserves surface insets from the top-level Z.
            // Only the moving card casts a shadow. The touchable window stays
            // at the original size, even next to another app's controls.
            elevation = host.dp(15).toFloat()
            outlineProvider = null
            clipChildren = false
        }
        private var reversing = false
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (!screen.available || ending) return true
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                reversing = fold.running && event.x >= root.x && event.y >= root.y &&
                    event.x < root.x + root.width * root.scaleX && event.y < root.y + root.height * root.scaleY
                if (reversing) {
                    // Interrupting the shrink before docking returns directly
                    // to the grip's last frame, without a second size jump.
                    beforeShrink = null
                    minimized = !minimized
                    animateFold()
                }
            }
            return reversing || super.dispatchTouchEvent(event)
        }

        override fun onInterceptTouchEvent(event: MotionEvent) =
            ending || fold.running || entrance.running || super.onInterceptTouchEvent(event)
        override fun onConfigurationChanged(newConfig: Configuration) {
            super.onConfigurationChanged(newConfig)
            if (added && !ending) scheduleBounds()
        }
        override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
            // A taskbar/navigation mode change need not change Configuration.
            if (added && !ending && Build.VERSION.SDK_INT >= 30) scheduleBounds()
            return super.onApplyWindowInsets(insets)
        }
    } }
    private val root by lazy { FloatingFrame(host) }
    private val body get() = root.content
    private val handle by lazy { FrameLayout(host) }
    private val splitTarget by lazy { FloatingCornerTarget(host, manager) }
    private val closeTarget by lazy { FloatingCornerTarget(host, manager) }
    private var displayWidth = 0

    private fun clearTargets() {
        splitTarget.clear()
        closeTarget.clear()
    }
    private val drag by lazy { Drag() }
    private val tools by lazy { FloatingMenu(host) }
    private val entrance by lazy { FloatingMotion(host, "launchSpeed", ::turnWindow) }
    private var closing: FloatingMotion? = null
    private val fold by lazy { FloatingMotion(host, "pageSpeed", ::foldWindow) }
    private val grip by lazy { WindowButton(host, WindowIcon.RESIZE) }
    private var compression = 0f
    private val hint by lazy { MinimizeHint(host).apply {
        setOnPull { progress ->
            if (!minimized && !fold.running && !ending) {
                compression = progress
                root.scaleX = 1f - .09f * progress
                root.scaleY = root.scaleX
            }
        }
    } }
    private val thumbnail by lazy { View(host) }
    private lateinit var area: WindowSizing.Area
    private lateinit var placement: WindowSizing.FloatingPlacement
    private var box: WindowSizing.Rect
        get() = placement.frame
        set(value) { placement = WindowSizing.FloatingPlacement(area, value) }
    private var canvas: WindowCanvas? = null
    private var requested: String? = null
    private var connected = false
    private var minimized = false
    private var dock: WindowSizing.FloatingPlacement? = null
    private var mini: WindowSizing.Rect?
        get() = dock?.frame
        set(value) { dock = value?.let { WindowSizing.FloatingPlacement(area, it, minimized = true) } }
    private var beforeShrink: WindowSizing.FloatingPlacement? = null
    private var splitExit = false
    // The overlay grip, border and outer safety margin are not app content.
    private val contentRatio get() = area.screen.aspect
    private var added = false
    private var ending = false
    private val refreshBounds = Runnable {
        if (added && !ending) {
            val next = bounds()
            // Ignore a transient zero-size display or stale insets during
            // a panel swap. Keep the last usable surface for the next check.
            if (next == area || minOf(next.screen.width, next.screen.height) < 64) return@Runnable
            settle()
            placement.reflow(next)
            beforeShrink?.reflow(next)
            dock?.reflow(next)
            area = next
            canvas?.floatingScreen = next.screen
            styleControls()
            position()
            canvas?.refresh()
        }
    }

    // On a fold the service, display metrics and overlay insets may arrive
    // in different frames. Recheck after the window context has caught up.
    private fun scheduleBounds() {
        stage.removeCallbacks(refreshBounds)
        stage.postOnAnimation(refreshBounds)
        stage.postDelayed(refreshBounds, 180L)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        screen.watch()
    }

    private fun visible(show: Boolean) {
        stage.visibility = if (show) View.VISIBLE else View.GONE
        params.flags = if (show) params.flags and LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            else params.flags or LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { manager.updateViewLayout(stage, params) }.onFailure { stopSelf() }
    }

    private fun screenChanged(available: Boolean) {
        if (!added) return
        if (!available) {
            // Never wait for a closing animation, display IPC or a new frame
            // before making the overlay invisible and non-interactive.
            visible(false)
            canvas?.suspendOutput(true)
            clearTargets()
            if (ending) return stopSelf()
            settle()
        } else if (!ending) {
            visible(true)
            scheduleBounds()
            canvas?.suspendOutput(false)
            // The engine may have connected while the screen was off.
            if (connected && canvas == null) requested?.let(::show)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val name = intent?.getStringExtra(WINDOW_APP)?.takeIf { AppInstance.component(it) != null }
        if (ending) return START_NOT_STICKY
        if (name == null) {
            if (screen.refresh()) leave() else stopSelf()
            return START_NOT_STICKY
        }
        runCatching {
            notifyWindow()
            if (!screen.refresh()) {
                if (!added) stopSelf()
                return START_NOT_STICKY
            }
            check(Settings.canDrawOverlays(this) && enhancedState() == ShizukuState.ALLOWED)
            if (added) settle()
            requested = name
            current = this
            if (connected) show(name) else if (!added) {
                area = bounds()
                box = area.initial()
                stage.addView(root, FILL, FILL)
                root.addView(handle, FILL, AUTO)
                root.addView(tools, FILL, FILL)
                root.addView(hint)
                root.addView(grip, FrameLayout.LayoutParams(AUTO, AUTO, Gravity.BOTTOM or Gravity.RIGHT))
                root.addView(thumbnail, FILL, FILL)
                thumbnail.visibility = View.GONE
                thumbnail.contentDescription = tr("展开")
                thumbnail.press { minimize(false) }
                handle.contentDescription = tr("小窗")
                handle.setOnTouchListener(drag)
                thumbnail.setOnTouchListener(drag)
                grip.setOnTouchListener(drag)
                // An inward pull at the right edge can otherwise be consumed
                // by system Back and finish the app in the virtual display.
                // Exclude only the visible grips, never the application body.
                if (Build.VERSION.SDK_INT >= 29) {
                    for (target in listOf(grip, handle, thumbnail)) {
                        target.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
                            val rect = android.graphics.Rect(0, 0, view.width, view.height)
                            if (view.systemGestureExclusionRects.singleOrNull() != rect)
                                view.systemGestureExclusionRects = listOf(rect)
                        }
                    }
                }
                tools.action(WindowIcon.BACK) { canvas?.back() }
                tools.action(WindowIcon.MINIMIZE) { minimize(true) }
                val expand = tools.action(WindowIcon.EXPAND) { requested?.let(::fullscreen) }
                handle.press {
                    expand.visibility = if (requested?.let(::canExpand) == true) View.VISIBLE else View.GONE
                    tools.toggle()
                }
                tools.action(WindowIcon.CLOSE) { leave() }
                styleControls()
                position()
                entrance.set(0f)
                manager.addView(stage, params)
                added = true
                displays.registerDisplayListener(displayChanges, stage.handler)
                entrance.turn(1f, 255L)
                getSystemService(AppOpsManager::class.java)?.startWatchingMode(
                    AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, packageName, overlayChanged)
                bridge.start {
                    connected = true
                    if (!ending && screen.refresh() && canvas == null) requested?.let(::show)
                }
            }
        }.onFailure {
            toast(tr("无法打开小窗，请检查悬浮窗权限。"))
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun notifyWindow() {
        val channel = "metro.windows"
        val notifications = getSystemService(NotificationManager::class.java)!!
        notifications.createNotificationChannel(NotificationChannel(channel, tr("小窗"), NotificationManager.IMPORTANCE_LOW))
        val close = PendingIntent.getService(this, 0, Intent(this, FloatingWindowService::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(this, channel).setSmallIcon(R.drawable.g_apps)
            .setContentTitle("Metro Launcher · " + tr("小窗")).setOnlyAlertOnce(true).setOngoing(true)
            .addAction(Notification.Action.Builder(null, tr("关闭"), close).build()).build()
        startForeground(161, notification)
    }

    // The entire narrow rail is draggable. Its hit region ends where the app begins.
    private fun styleControls() {
        root.style(area)
        handle.layoutParams = handle.layoutParams.apply { height = area.rail }
        handle.removeAllViews()
        handle.addView(View(host).apply {
            background = GradientDrawable().apply {
                setColor(0xfff4f5f7.toInt())
                cornerRadius = host.dp(2).toFloat()
            }
        }, FrameLayout.LayoutParams(host.dp(36), host.dp(3), Gravity.CENTER))
        grip.layoutParams = FrameLayout.LayoutParams(host.dp(28), host.dp(28), Gravity.BOTTOM or Gravity.RIGHT)
        hint.layoutParams = FrameLayout.LayoutParams(FILL, FILL)
        tools.layoutParams = FrameLayout.LayoutParams(FILL, FILL).apply {
            topMargin = area.rail
        }
    }

    private fun show(name: String) {
        tools.reset()
        if (minimized) {
            minimized = false
            finishFold()
        }
        if (canvas?.component == name) return
        canvas?.dispose()
        body.removeAllViews()
        canvas = WindowCanvas(host, bridge, name, { leave() }) {
            tools.hide()
        }.also {
            it.floatingScreen = area.screen
            body.addView(it, FILL, FILL)
        }
        position()
    }

    private fun turnWindow(value: Float) {
        val fraction = 1f - value
        stage.pivotX = if (splitExit) params.width.toFloat() else 0f
        stage.pivotY = if (splitExit) 0f else params.height * .5f
        stage.cameraDistance = maxOf(params.width, params.height) * 6f
        stage.rotationY = if (splitExit) 0f else -24f * fraction
        stage.scaleX = 1f - (if (splitExit) .76f else .12f) * fraction
        stage.scaleY = stage.scaleX
        stage.alpha = TileWave.opacity(value)
    }

    private fun minimize(small: Boolean) {
        if (ending || small == minimized || fold.running) return
        if (small) {
            val app = canvas ?: return
            if (app.width <= 0 || app.height <= 0) return
            mini = area.thumbnail(box, contentRatio)
        } else {
            restoreSize()
        }
        val target = mini ?: return
        canvas?.preview = true
        minimized = small
        thumbnail.visibility = View.GONE
        grip.visibility = View.VISIBLE
        handle.visibility = View.VISIBLE
        tools.hide()
        // One resize of the overlay at each endpoint. During the turn only
        // transform the live texture, never resize the virtual display per frame.
        val left = minOf(box.x, target.x)
        val top = minOf(box.y, target.y)
        sizeRoot()
        layoutWindow(WindowSizing.Rect(left, top,
            maxOf(box.x + box.w, target.x + target.w) - left,
            maxOf(box.y + box.h, target.y + target.h) - top))
        fold.set(if (small) 0f else 1f)
        animateFold()
    }

    private fun animateFold() = fold.move(if (minimized) 1f else 0f, if (minimized) 225L else 255L, ::finishFold)

    private fun restoreSize() {
        beforeShrink?.let { placement = it }
        beforeShrink = null
    }

    private fun foldWindow(value: Float) {
        val target = mini ?: box
        root.pivotX = 0f
        root.pivotY = 0f
        root.translationX = box.x - params.x + (target.x - box.x) * value
        root.translationY = box.y - params.y + (target.y - box.y) * value
        root.scaleX = 1f + (target.w.toFloat() / box.w - 1f) * value
        root.scaleY = 1f + (target.h.toFloat() / box.h - 1f) * value
        // Counter the frame's two scales so the app follows one uniform zoom.
        // Its top inset shrinks from the handle height to the thumbnail border.
        val scale = if (value == 0f) 1f else 1f + (area.thumbnailScale(box, target) - 1f) * value
        body.pivotX = 0f
        body.pivotY = 0f
        body.scaleX = scale / root.scaleX
        body.scaleY = scale / root.scaleY
        body.translationX = area.edge * (1f - scale) / root.scaleX
        body.translationY = (area.rail * (1f - scale) + (area.edge - area.rail) * value) / root.scaleY
        root.round(value, scale)
        // The first docking frame picks up the exact scale under the finger.
        // No resize of the app surface is needed for the inward resistance.
        if (compression > 0f) {
            val pressure = 1f - .09f * compression * (1f - value)
            root.scaleX *= pressure
            root.scaleY *= pressure
        }
        handle.alpha = 1f - value
        grip.alpha = 1f - value
    }

    private fun finishFold() {
        fold.cancel()
        compression = 0f
        if (!minimized) {
            restoreSize()
            mini = null
        }
        // The thumbnail consumes touches. Unlock the live surface once the
        // turn has settled, so a fold can reconfigure its virtual display.
        // Unchanged host bounds still use the same floatingScreen buffer.
        canvas?.preview = false
        thumbnail.visibility = if (minimized) View.VISIBLE else View.GONE
        grip.visibility = if (minimized) View.GONE else View.VISIBLE
        handle.visibility = grip.visibility
        tools.reset()
        position()
    }

    // On older releases only the engine can confirm the profile type.
    private fun canExpand(id: String) = !AppInstance.secondary(id) ||
        canvas?.let { it.component == id && it.opened } == true

    private fun fullscreen(id: String) {
        if (!canExpand(id)) return toast(tr("分身不可用，请检查系统的应用分身设置"))
        leave { launchWindowFullscreen(id) }
    }

    private fun follow(next: Intent, toCorner: Boolean = false) =
        leave(toCorner) { runCatching { startActivity(next) }.isSuccess }

    private fun closeWindow() {
        entrance.cancel()
        fold.cancel()
        // Leave the last texture in place for the turn. Let the task go to
        // sleep before Android returns it from the removed display, otherwise
        // it can briefly cover the underlying app at full screen.
        canvas?.suspendOutput(true)
        val sx = root.scaleX
        val sy = root.scaleY
        val w = root.width * sx
        val h = root.height * sy
        val exit = area.close(params.x + root.x, params.y + root.y, w, h)
        // Transfer the pivot from the fold's top-left to the current centre
        // without moving even a partially minimized window on the first frame.
        val x = root.translationX + (w - root.width) * .5f
        val y = root.translationY + (h - root.height) * .5f
        root.pivotX = root.width * .5f
        root.pivotY = root.height * .5f
        root.cameraDistance = maxOf(root.width, root.height) * 6f
        closing = FloatingMotion(host, "launchSpeed") { t ->
            root.translationX = x + exit.dx(t)
            root.translationY = y + exit.dy(t)
            root.rotationX = exit.rotationX(t)
            root.rotationY = exit.rotationY(t)
            root.scaleX = sx * exit.scale(t)
            root.scaleY = sy * exit.scale(t)
            root.alpha = exit.alpha(t)
        }.also { it.move(1f, 280L) { stopSelf() } }
    }

    private fun leave(toCorner: Boolean = false, launch: (() -> Boolean)? = null) {
        if (ending) return
        ending = true
        if (!added || !screen.refresh()) return stopSelf()
        drag.cancel()
        tools.hide()
        if (launch == null) return closeWindow()
        if (fold.running) finishFold()
        splitExit = toCorner
        entrance.turn(0f, if (toCorner) 195L else 165L) {
            // Release the old display before the new host launches the same task.
            visible(false)
            canvas?.dispose()
            bridge.shutdown {
                if (current === this) {
                    if (screen.refresh() && !launch()) toast(tr("应用不可用或已在其他窗口打开"))
                    stopSelf()
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun bounds(): WindowSizing.Area {
        val margin = host.dp(6)
        val density = host.resources.displayMetrics.density
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = manager.maximumWindowMetrics
            val physical = android.graphics.Point()
            displays.getDisplay(Display.DEFAULT_DISPLAY)?.getRealSize(physical)
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or
                    WindowInsets.Type.mandatorySystemGestures())
            val width = physical.x.takeIf { it > 0 } ?: metrics.bounds.width()
            displayWidth = width
            val height = physical.y.takeIf { it > 0 } ?: metrics.bounds.height()
            val screen = WindowSizing.Screen(width - insets.left - insets.right, height - insets.top - insets.bottom)
            return WindowSizing.Area(insets.left + margin, insets.top + margin,
                (screen.width - margin * 2).coerceAtLeast(1),
                (screen.height - margin * 2).coerceAtLeast(1), density, screen)
        }
        val size = android.graphics.Point()
        manager.defaultDisplay.getRealSize(size)
        displayWidth = size.x
        manager.defaultDisplay.getSize(size)
        return WindowSizing.Area(margin, margin + host.dp(30),
            (size.x - 2 * margin).coerceAtLeast(1), (size.y - 2 * margin - host.dp(30)).coerceAtLeast(1), density, WindowSizing.Screen(size.x, size.y))
    }

    // Keep the content at its expanded layout even at rest in a thumbnail.
    // The last animated frame and the next stationary frame are identical.
    private fun sizeRoot() {
        if (root.layoutParams.width != box.w || root.layoutParams.height != box.h)
            root.layoutParams = FrameLayout.LayoutParams(box.w, box.h, Gravity.TOP or Gravity.LEFT)
    }

    private fun position() {
        sizeRoot()
        layoutWindow(mini ?: box)
        foldWindow(if (minimized) 1f else 0f)
    }

    private fun layoutWindow(rect: WindowSizing.Rect) {
        params.x = rect.x
        params.y = rect.y
        params.width = rect.w
        params.height = rect.h
        if (added) runCatching { manager.updateViewLayout(stage, params) }.onFailure { stopSelf() }
    }

    private inner class Drag : View.OnTouchListener {
        private var initial: WindowSizing.FloatingPlacement? = null
        private var x = 0f
        private var y = 0f
        private var moving = false
        private var resize = false

        fun cancel() {
            grip.isPressed = false
            if (resize) hint.reset(immediate = true)
            if (resize && moving) canvas?.resizing = false
            if (initial != null) clearTargets()
            moving = false
            initial = null
        }

        override fun onTouch(view: View, event: MotionEvent): Boolean {
            if (ending || fold.running) return true
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x = event.rawX
                    y = event.rawY
                    initial = dock ?: placement
                    moving = false
                    resize = view === grip
                    grip.isPressed = resize
                }
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    val start = initial ?: return true
                    val origin = start.frame
                    val dx = (event.rawX - x).roundToInt()
                    val dy = (event.rawY - y).roundToInt()
                    if (!moving && maxOf(abs(dx), abs(dy)) > ViewConfiguration.get(host).scaledTouchSlop) {
                        tools.hide()
                        moving = true
                        if (resize) canvas?.resizing = true
                        else if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                            splitTarget.show(WindowHandleGesture(area, x, y, displayWidth))
                            closeTarget.show(WindowHandleGesture(area, x, y, displayWidth, close = true))
                        }
                    }
                    if (moving) {
                        val previous = if (minimized) mini else box
                        when {
                            resize -> {
                                val result = area.grip(origin, dx, dy, contentRatio)
                                if (result.box != box) box = result.box
                                if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                                    hint.dockLeft = box.x - area.left < (area.width - box.w) / 2
                                    hint.update(result.pull)
                                } else if (result.pull < WindowSizing.MinimizePull.RELEASE_THRESHOLD) hint.reset()
                            }
                            minimized -> mini = area.move(origin, origin.x + dx, origin.y + dy)
                            else -> box = area.move(origin, origin.x + dx, origin.y + dy)
                        }
                        if (previous != (if (minimized) mini else box)) position()
                        if (!resize && event.actionMasked == MotionEvent.ACTION_MOVE) {
                            splitTarget.drag(event.rawX, event.rawY)
                            closeTarget.drag(event.rawX, event.rawY)
                        }
                    }
                    if (event.actionMasked != MotionEvent.ACTION_UP) return true
                    grip.isPressed = false
                    initial = null
                    if (!moving) {
                        if (!resize) view.performClick()
                        return true
                    }
                    moving = false
                    if (resize) {
                        canvas?.resizing = false
                        val commit = hint.armed && canvas?.opened == true
                        hint.reset()
                        if (commit) {
                            beforeShrink = start
                            minimize(true)
                        }
                    } else {
                        // Release both surfaces, even when one consumes the drop.
                        val split = splitTarget.release(event.rawX, event.rawY)
                        val close = closeTarget.release(event.rawX, event.rawY)
                        when {
                            close -> leave()
                            split -> requested?.let { follow(splitIntent(it), toCorner = true) }
                            minimized -> {
                                // Restore near the new location while preserving the user's chosen size.
                                restoreSize()
                                mini?.let { box = area.move(box, it.x + (it.w - box.w) / 2, it.y + (it.h - box.h) / 2) }
                                position()
                            }
                        }
                    }
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                    initial?.let {
                        if (minimized) dock = it else placement = it
                        position()
                    }
                    cancel()
                }
            }
            return true
        }
    }

    private fun settle() {
        drag.cancel()
        clearTargets()
        tools.reset()
        entrance.set(1f)
        if (fold.running) finishFold()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (added && !ending) scheduleBounds()
    }

    override fun onDestroy() {
        if (current === this) current = null
        screen.close()
        getSystemService(AppOpsManager::class.java)?.stopWatchingMode(overlayChanged)
        ending = true
        if (added) {
            displays.unregisterDisplayListener(displayChanges)
            drag.cancel()
            clearTargets()
            tools.reset()
            entrance.cancel()
            closing?.cancel()
            fold.cancel()
            stage.removeCallbacks(refreshBounds)
        }
        canvas?.dispose()
        if (added) runCatching { manager.removeViewImmediate(stage) }
        added = false
        bridge.shutdown()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
