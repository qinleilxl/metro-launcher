package com.metrostart.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Matrix
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.animation.Animation
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.view.animation.Transformation
import android.widget.HorizontalScrollView

/** One clock for all visible tiles, including their live faces and wallpaper cutouts. */
internal class TileMotion(private val host: View, private val onIdle: () -> Unit) {
    // Each target identifies the actual launchable face, including a stack's front.
    data class Target(val view: View, val cell: TileWave.Cell, val key: String)

    private class Card(val view: View, val turn: TileWave.Turn, width: Int, scrollX: Int, centerY: Float,
                       val style: TileWave.Style, val zoomX: Float, val zoomY: Float) {
        private val layer = view.layerType
        private val projection = TileWave.Projection(width, centerY, view.left - scrollX, view.top, view.width)
        private val transform = Matrix()
        private var last = -1f
        private val originalZ = view.translationZ

        fun prepare() {
            // A neighboring tile can sweep through the selected tile's bounds.
            if (turn.selected) view.translationZ = originalZ + 1f
            if (view.isHardwareAccelerated && layer == View.LAYER_TYPE_NONE) {
                view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            }
            if (Build.VERSION.SDK_INT < 29) {
                // Older Views consume the same projective matrix via the drawing animation.
                view.startAnimation(object : Animation() {
                    override fun getTransformation(now: Long, out: Transformation): Boolean {
                        out.matrix.set(transform)
                        return true
                    }
                })
            }
        }

        fun face(fraction: Float) {
            if (last == fraction) return
            last = fraction
            val rotate = style == TileWave.Style.WAVE || style == TileWave.Style.FLIP && turn.selected
            when {
                rotate -> {
                    if (style == TileWave.Style.FLIP) projection.setFlip(fraction, view.height * .5f)
                    else projection.setFace(fraction)
                    transform.setValues(projection.matrix)
                }
                style == TileWave.Style.ZOOM -> {
                    val factor = 1f + .38f * (1f - fraction)
                    transform.setScale(factor, factor, zoomX - view.left, zoomY - view.top)
                }
            }
            if (Build.VERSION.SDK_INT >= 29 && (rotate || style == TileWave.Style.ZOOM))
                view.animationMatrix = transform
            view.alpha = if (rotate) TileWave.opacity(fraction) else fraction
        }

        fun restore() {
            if (Build.VERSION.SDK_INT >= 29) view.animationMatrix = null else view.clearAnimation()
            view.alpha = 1f
            if (turn.selected) view.translationZ = originalZ
            if (view.layerType != layer) view.setLayerType(layer, null)
        }
    }

    private val openCurve = PathInterpolator(.53f, 0f, .78f, .33f)
    private val returnCurve = PathInterpolator(.20f, .50f, .32f, 1f)
    private val balancedCurve = PathInterpolator(.42f, 0f, .30f, 1f)
    private val home get() = host.context as HomeActivity
    private var style = TileWave.Style.WAVE
    private var cards = emptyList<Card>()
    private var chrome = emptyList<View>()
    private var animator: ValueAnimator? = null
    private var previewClock: ValueAnimator? = null
    private var previewMs = 0f
    private var totalMs = 0L
    private var returnStartedAt = 0L
    private var waiting = false
    private var windowEntered = false
    private var pausedAfterLaunch = false
    private var pendingLaunch: Runnable? = null
    val running get() = cards.isNotEmpty()
    var leaving = false
        private set
    var dispatched = false
        private set
    private val begin = Runnable { startReturn() }
    private val recoverLaunch = Runnable {
        // Some launchers report success but keep Home in the foreground. A paused
        // or unfocused Home must never uncover its original tiles behind a slow app.
        if (dispatched && !pausedAfterLaunch && host.hasWindowFocus()) finish()
    }

    fun paused() {
        if (dispatched) {
            pausedAfterLaunch = true
            host.removeCallbacks(recoverLaunch)
        } else finish()
    }

    fun focusChanged(focused: Boolean) {
        host.removeCallbacks(begin)
        host.removeCallbacks(recoverLaunch)
        if (!focused) return
        // Regaining focus during a vendor's handoff doesn't mean Home resumed.
        if (dispatched && !pausedAfterLaunch) host.postDelayed(recoverLaunch, 2000L)
        if (waiting) scheduleReturn()
    }

    fun entered() {
        if (!waiting) return
        windowEntered = true
        scheduleReturn()
    }

    private fun scheduleReturn() {
        if (!host.hasWindowFocus()) return
        host.removeCallbacks(begin)
        // Some devices focus Home early, others only after covering the old
        // window. Count the handoff once, starting with the first return pose.
        val scale = if (windowEntered) 0f else runCatching {
            Settings.Global.getFloat(host.context.contentResolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f)
        }.getOrDefault(1f).coerceIn(0f, 10f)
        val remaining = (160f * scale).toLong() - (SystemClock.uptimeMillis() - returnStartedAt)
        if (remaining > 0) host.postDelayed(begin, remaining) else startReturn()
    }

    private fun startReturn() {
        if (!waiting || !host.hasWindowFocus() || !host.isAttachedToWindow) return
        if (host.windowVisibility != View.VISIBLE || !host.isShown) {
            host.postOnAnimation(begin)
            return
        }
        waiting = false
        host.removeCallbacks(begin)
        previewClock?.cancel()
        previewClock = null
        animator?.apply {
            setFloatValues(previewMs, totalMs.toFloat())
            duration = home.launchMotionDuration(totalMs - previewMs.toLong())
            start()
        }
    }

    // The system may capture Home as soon as startActivity is called. Hide the
    // foreground, including the board behind an open folder, but keep the backdrop.
    private fun handOff(launch: () -> Boolean) {
        host.alpha = 0f
        val ready = object : Runnable {
            override fun run() {
                if (pendingLaunch !== this) return
                pendingLaunch = null
                host.removeCallbacks(this)
                if (!host.isAttachedToWindow || host.windowVisibility != View.VISIBLE) {
                    finish()
                    return
                }
                dispatched = true
                if (!launch()) finish()
                else if (dispatched && !pausedAfterLaunch && host.hasWindowFocus()) {
                    host.postDelayed(recoverLaunch, 2000L)
                }
            }
        }
        pendingLaunch = ready
        if (Build.VERSION.SDK_INT >= 29 && host.isHardwareAccelerated) {
            host.viewTreeObserver.registerFrameCommitCallback(ready)
            // A vendor renderer can drop the commit callback on a surface change.
            host.postDelayed(ready, 160L)
        } else {
            host.postOnAnimation { if (pendingLaunch === ready) host.postOnAnimation(ready) }
        }
        host.invalidate()
    }

    fun play(tiles: List<Target>, decorations: List<View>, tapped: String?, launch: (() -> Boolean)?) =
        start(tiles, decorations, tapped, launch, preview = false, exit = launch != null)

    /** Real tile renderer, but no activity launch, window callbacks or gesture delay. */
    fun preview(tiles: List<Target>, tapped: String?, exit: Boolean) =
        start(tiles, emptyList(), tapped, null, preview = true, exit = exit)

    private fun start(tiles: List<Target>, decorations: List<View>, tapped: String?,
                      launch: (() -> Boolean)?, preview: Boolean, exit: Boolean) {
        finish()
        if (tiles.isEmpty() || !ValueAnimator.areAnimatorsEnabled()) {
            launch?.invoke()
            return
        }
        leaving = exit
        val selected = tiles.indexOfFirst { it.key == tapped }
        val origin = tiles.getOrNull(selected)?.view
        style = when {
            home.reducedMotion() -> TileWave.Style.FADE
            !leaving -> TileWave.Style.WAVE
            else -> when (home.prefs.getString("launchStyle", "turnstile")) {
                "tileFlip" -> if (origin == null) TileWave.Style.WAVE else TileWave.Style.FLIP
                "zoom" -> TileWave.Style.ZOOM
                else -> TileWave.Style.WAVE
            }
        }
        val plan = TileWave.plan(tiles.map { it.cell }, leaving, selected, style)
        val panel = tiles.first().view.parent as? View
        val viewport = panel?.parent as? HorizontalScrollView
        val width = viewport?.width ?: panel?.width ?: host.width
        val scrollX = viewport?.scrollX ?: 0
        // On a scrolled page use the visible grid, so a long offscreen list cannot
        // move the perspective center far away from what the user can see.
        val centerY = (tiles.minOf { it.view.top } + tiles.maxOf { it.view.bottom }) * .5f
        val zoomX = origin?.let { (it.left + it.right) * .5f } ?: scrollX + width * .5f
        val zoomY = origin?.let { (it.top + it.bottom) * .5f } ?: centerY
        cards = plan.map { Card(tiles[it.index].view, it, width, scrollX, centerY, style, zoomX, zoomY) }
        chrome = decorations
        val total = plan.maxOf { it.delay + it.duration }
        totalMs = total
        frame(0f)
        cards.forEach { it.prepare() }

        val clock = ValueAnimator.ofFloat(0f, total.toFloat()).apply {
            duration = home.launchMotionDuration(total)
            interpolator = LinearInterpolator()
            addUpdateListener { frame(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    animator = null
                    if (launch == null) finish() else {
                        frame(total.toFloat())
                        handOff(launch)
                    }
                }
            })
        }
        animator = clock
        if (leaving || preview) clock.start() else {
            waiting = true
            // A gesture can expose Home before focus. Advance just the first
            // part of the SAME wave and resume it when the window is visible.
            returnStartedAt = SystemClock.uptimeMillis()
            previewMs = 0f
            previewClock = ValueAnimator.ofFloat(0f, minOf(TileWave.PREVIEW_LIMIT_MS, total * .25f)).apply {
                duration = TileWave.PREVIEW_MS
                interpolator = LinearInterpolator()
                addUpdateListener { tick ->
                    previewMs = tick.animatedValue as Float
                    frame(previewMs)
                }
                start()
            }
            scheduleReturn()
        }
    }

    private fun frame(ms: Float) {
        val curve = when {
            style != TileWave.Style.WAVE -> balancedCurve
            leaving -> openCurve
            else -> returnCurve
        }
        for (i in cards.indices) {
            val card = cards[i]
            val t = card.turn.progress(ms)
            val f = curve.getInterpolation(t)
            card.face(if (leaving) 1f - f else f)
        }
        val alpha = cards.first().view.alpha
        for (i in chrome.indices) chrome[i].alpha = alpha
    }

    fun finish(keepHidden: Boolean = false) {
        if (!running) return
        pendingLaunch?.let { callback ->
            host.removeCallbacks(callback)
            if (Build.VERSION.SDK_INT >= 29 && host.viewTreeObserver.isAlive) {
                host.viewTreeObserver.unregisterFrameCommitCallback(callback)
            }
        }
        pendingLaunch = null
        if (leaving && !keepHidden) host.alpha = 1f
        waiting = false
        windowEntered = false
        pausedAfterLaunch = false
        host.removeCallbacks(begin)
        host.removeCallbacks(recoverLaunch)
        previewClock?.cancel()
        previewClock = null
        animator?.apply { removeAllListeners(); removeAllUpdateListeners(); cancel() }
        animator = null
        cards.forEach { it.restore() }
        chrome.forEach { it.alpha = 1f }
        cards = emptyList()
        chrome = emptyList()
        leaving = false
        dispatched = false
        onIdle()
    }
}
