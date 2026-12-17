package com.metrostart.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Matrix
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.animation.Animation
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.view.animation.Transformation

/** One clock for all visible tiles, including their live faces and wallpaper cutouts. */
internal class TileMotion(private val host: View, private val onIdle: () -> Unit) {
    // Keep logical grid coordinates separate from pixel coordinates used for
    // perspective. Rounding a cell width must not split a diagonal in two.
    data class Target(val view: View, val corner: TileWave.Corner)

    private class Card(val view: View, val turn: TileWave.Turn, width: Int, centerY: Float) {
        private val layer = view.layerType
        private val projection = TileWave.Projection(width, centerY, view.left, view.top)
        private val transform = Matrix()
        private var last = -1f
        var preview = 0f

        fun prepare() {
            if (view.isHardwareAccelerated && layer == View.LAYER_TYPE_NONE) {
                view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                if (view.isAttachedToWindow) view.buildLayer()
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

        fun face(fraction: Float, returning: Boolean) {
            if (last == fraction) return
            last = fraction
            projection.setFace(fraction)
            transform.setValues(projection.matrix)
            if (Build.VERSION.SDK_INT >= 29) view.animationMatrix = transform
            view.alpha = if (returning) TileWave.returnAlpha(fraction) else fraction
        }

        fun restore() {
            if (Build.VERSION.SDK_INT >= 29) view.animationMatrix = null else view.clearAnimation()
            view.alpha = 1f
            if (view.layerType != layer) view.setLayerType(layer, null)
        }
    }

    private val openCurve = PathInterpolator(.42f, 0f, 1f, 1f) // CSS ease-in
    private val returnCurve = PathInterpolator(.31f, .32f, .28f, 1f)
    private var cards = emptyList<Card>()
    private var chrome = emptyList<View>()
    private var animator: ValueAnimator? = null
    private var previewClock: ValueAnimator? = null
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
        if (windowEntered) {
            host.postOnAnimation(begin)
            return
        }
        // Focus can precede the visible handoff. Some ROMs omit the completion
        // callback, so bound the wait from focus, respecting slow system transitions.
        val scale = runCatching {
            Settings.Global.getFloat(host.context.contentResolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f)
        }.getOrDefault(1f).coerceIn(0f, 10f)
        host.postDelayed(begin, (190f * scale).toLong())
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
        animator?.start()
    }

    // The system may capture Home as soon as startActivity is called. Submit the
    // final empty frame first, including the board behind an open folder.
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

    fun play(tiles: List<Target>, decorations: List<View>, launch: (() -> Boolean)? = null) {
        finish()
        if (tiles.isEmpty()) {
            launch?.invoke()
            return
        }
        leaving = launch != null
        val plan = TileWave.plan(tiles.map { it.corner }, leaving)
        val width = (tiles.first().view.parent as? View)?.width ?: host.width
        // On a scrolled page use the visible grid, so a long offscreen list cannot
        // move the perspective center far away from what the user can see.
        val centerY = (tiles.minOf { it.view.top } + tiles.maxOf { it.view.bottom }) * .5f
        cards = plan.map { Card(tiles[it.index].view, it, width, centerY) }
        chrome = decorations
        val total = plan.maxOf { it.delay + it.duration }
        frame(0f)
        cards.forEach { it.prepare() }

        val clock = ValueAnimator.ofFloat(0f, total.toFloat()).apply {
            duration = total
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
        if (leaving) clock.start() else {
            waiting = true
            // Leave a continuous edge-on pose during a system gesture. The real
            // return clock has not started and always gets its full duration.
            previewClock = ValueAnimator.ofFloat(0f, total.toFloat()).apply {
                duration = TileWave.PREVIEW_MS
                interpolator = LinearInterpolator()
                addUpdateListener { tick ->
                    val ms = tick.animatedValue as Float
                    for (i in cards.indices) {
                        val card = cards[i]
                        card.preview = TileWave.PREVIEW_LIMIT * card.turn.progress(ms)
                        card.face(card.preview, true)
                    }
                }
                start()
            }
            scheduleReturn()
        }
    }

    private fun frame(ms: Float) {
        for (i in cards.indices) {
            val card = cards[i]
            val t = card.turn.progress(ms)
            card.face(if (leaving) 1f - openCurve.getInterpolation(t)
                else TileWave.returnFace(card.preview, returnCurve.getInterpolation(t)), !leaving)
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
