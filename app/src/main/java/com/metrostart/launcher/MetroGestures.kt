package com.metrostart.launcher

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import kotlin.math.abs

/** Receives touches only in three small windows. No window events, node tree or gesture injection. */
class MetroGestures : AccessibilityService() {
    companion object {
        private var instance: MetroGestures? = null
        internal val connected get() = instance != null
        internal val running get() = instance?.edges?.size == 3
        internal fun refresh() { instance?.install() }
        internal fun stop(context: Context) {
            context.gesturePrefs.edit().putBoolean("enabled", false).commit()
            instance?.apply {
                removeEdges()
                disableSelf()
            }
        }
    }

    private val wm by lazy { getSystemService(WindowManager::class.java) }
    private val keys by lazy { getSystemService(KeyguardManager::class.java) }
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private val edges = mutableListOf<Strip>()
    private val handler = Handler(Looper.getMainLooper())
    private val reposition = Runnable { if (instance === this) install() }
    private val navMode = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            // Only adjust geometry. Never override an OS or user change back to buttons.
            handler.removeCallbacks(reposition)
            handler.postDelayed(reposition, 260)
        }
    }
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) removeEdges() else install()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (instance !== this) {
            instance = this
            val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(screen, filter, RECEIVER_NOT_EXPORTED)
            else registerReceiver(screen, filter)
            runCatching { contentResolver.registerContentObserver(
                Settings.Secure.getUriFor("navigation_mode"), false, navMode) }
        }
        install()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() { edges.forEach { it.cancel() } }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (instance === this) install()
    }

    private fun disconnect() {
        removeEdges()
        if (instance !== this) return
        instance = null
        runCatching { unregisterReceiver(screen) }
        runCatching { contentResolver.unregisterContentObserver(navMode) }
        handler.removeCallbacks(reposition)
        if (!NavigationBar(this).restore()) toast(tr("请在系统导航设置中恢复三键"))
    }

    override fun onUnbind(intent: Intent?): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    private fun removeEdges() {
        edges.forEach { edge ->
            edge.cancel()
            runCatching { wm.removeViewImmediate(edge) }
        }
        edges.clear()
    }

    @Suppress("DEPRECATION")
    private fun install() {
        removeEdges()
        if (!useGestures || !power.isInteractive || keys.isKeyguardLocked) return
        val width = dp(gesturePrefs.getInt("edge", 10).coerceIn(5, 20))
        val screenWidth = if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds.width()
            else resources.displayMetrics.widthPixels
        val screenHeight = if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds.height()
            else resources.displayMetrics.heightPixels
        try {
            for (edge in SwipeEdge.entries) {
                val bottom = edge == SwipeEdge.BOTTOM
                val params = WindowManager.LayoutParams(
                    if (bottom) screenWidth * 64 / 100 else width,
                    if (bottom) width + dp(4) else screenHeight * 56 / 100,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = when (edge) {
                        SwipeEdge.LEFT -> Gravity.LEFT or Gravity.CENTER_VERTICAL
                        SwipeEdge.RIGHT -> Gravity.RIGHT or Gravity.CENTER_VERTICAL
                        SwipeEdge.BOTTOM -> Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    }
                    // Some systems ignore fitted navigation insets for accessibility overlays.
                    // Account for them explicitly so the actual three buttons stay touchable.
                    if (Build.VERSION.SDK_INT >= 30) {
                        setFitInsetsTypes(WindowInsets.Type.displayCutout())
                        val bars = wm.currentWindowMetrics.windowInsets
                            .getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars())
                        if (NavigationBar(this@MetroGestures).read()?.second != 2) {
                            if (bottom) y = if (bars.bottom == 0 && bars.left == 0 && bars.right == 0)
                                dp(48) else bars.bottom
                            else x = if (edge == SwipeEdge.LEFT) bars.left else bars.right
                        }
                    }
                    title = "MetroEdge-${edge.name}"
                }
                val strip = Strip(edge)
                wm.addView(strip, params)
                edges.add(strip)
            }
        } catch (_: RuntimeException) {
            removeEdges()
            NavigationBar(this).restore()
            toast(tr("系统未允许边缘手势，请保留三键导航"))
        }
    }

    private fun navigate(action: SwipeAction) {
        if (!running || !useGestures || keys.isKeyguardLocked) return
        val id = when (action) {
            SwipeAction.HOME -> GLOBAL_ACTION_HOME
            SwipeAction.BACK -> GLOBAL_ACTION_BACK
            SwipeAction.RECENTS -> GLOBAL_ACTION_RECENTS
        }
        if (!runCatching { performGlobalAction(id) }.getOrDefault(false)) {
            if (NavigationBar(this).pending()) NavigationBar(this).restore()
            toast(tr("系统未响应，请检查导航方式"))
        }
    }

    private inner class Strip(private val edge: SwipeEdge) : View(this@MetroGestures) {
        private val bottom = edge == SwipeEdge.BOTTOM
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var startX = 0f
        private var startY = 0f
        private var pointer = -1
        private var stroke: EdgeSwipe? = null
        private var held = false
        private val ready = Runnable {
            val time = stroke?.readyAt() ?: return@Runnable
            if (!held && time <= SystemClock.uptimeMillis()) {
                held = true
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                invalidate()
            }
        }
        private val rescue = Runnable {
            if (stroke == null || keys.isKeyguardLocked) return@Runnable
            cancel()
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            if (!emergencyRestore()) runCatching { startActivity(navigationSettings()) }
        }

        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        fun cancel() {
            removeCallbacks(ready)
            removeCallbacks(rescue)
            stroke = null
            pointer = -1
            held = false
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (stroke == null) return
            paint.color = if (held) 0xff00bcf2.toInt() else 0xb0ffffff.toInt()
            val thickness = dp(3).toFloat()
            val len = dp(if (held) 40 else 26).toFloat()
            val x = width / 2f
            val y = height / 2f
            val dx = if (bottom) len else thickness / 2
            val dy = if (bottom) thickness / 2 else len
            canvas.drawRoundRect(x - dx, y - dy, x + dx, y + dy, thickness, thickness, paint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val time = event.eventTime
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                cancel()
                if (keys.isKeyguardLocked || !useGestures) return false
                startX = event.rawX
                startY = event.rawY
                pointer = event.getPointerId(0)
                stroke = EdgeSwipe(edge, dp(gesturePrefs.getInt("distance", 48).coerceIn(28, 92)).toFloat(),
                    gesturePrefs.getInt("hold", 350).coerceIn(200, 750).toLong())
                if (bottom) postDelayed(rescue, 3000L)
                invalidate()
                return true
            }
            if (event.pointerCount != 1 || event.getPointerId(0) != pointer ||
                event.actionMasked == MotionEvent.ACTION_CANCEL || event.actionMasked == MotionEvent.ACTION_POINTER_UP) {
                cancel()
                return true
            }
            val swipe = stroke ?: return true
            val dx = event.rawX - startX
            val dy = event.rawY - startY
            if (abs(dx) > slop || abs(dy) > slop) removeCallbacks(rescue)
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val old = swipe.readyAt()
                    swipe.move(dx, dy, time)
                    val next = swipe.readyAt()
                    if (old != next) {
                        held = false
                        removeCallbacks(ready)
                        if (next != null) postDelayed(ready, (next - SystemClock.uptimeMillis()).coerceAtLeast(0))
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val result = swipe.release(dx, dy, time)
                    cancel()
                    result?.let(::navigate)
                }
            }
            return true
        }
    }
}
