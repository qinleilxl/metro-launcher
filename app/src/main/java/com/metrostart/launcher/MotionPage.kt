package com.metrostart.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Camera
import android.graphics.Rect
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.Animation
import android.view.animation.PathInterpolator
import android.view.animation.Transformation
import android.widget.FrameLayout
import android.widget.LinearLayout

internal fun HomeActivity.reducedMotion(): Boolean =
    !ValueAnimator.areAnimatorsEnabled() || prefs.getBoolean("reduceMotion", false)

private fun Context.systemMotionScale(): Float {
    if (!ValueAnimator.areAnimatorsEnabled()) return 0f
    return if (Build.VERSION.SDK_INT >= 33) ValueAnimator.getDurationScale() else runCatching {
        Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }.getOrDefault(1f)
}

/** Read once at transition start, not on each animation frame. */
internal class MotionTempo(context: Context, key: String? = null) {
    private val prefs = if (context is HomeActivity) context.prefs else context.getSharedPreferences("metro.v1", Context.MODE_PRIVATE)
    private val scale = context.systemMotionScale()
    private val sync = prefs.getBoolean("syncMotion", true)
    private val global = prefs.getInt("motionSpeed", 100)
    private val local = if (key == null) 100 else prefs.getInt(key, 100)

    fun duration(ms: Long, valueAnimator: Boolean) =
        TileWave.duration(ms, scale, sync, global, local, valueAnimator)
}

internal fun HomeActivity.liveMotionDuration(normalMs: Long, valueAnimator: Boolean = false): Long =
    if (normalMs <= 0L) 0L else MotionTempo(this).duration(normalMs, valueAnimator)

internal fun HomeActivity.pageMotionDuration(normalMs: Long): Long =
    MotionTempo(this, "pageSpeed").duration(normalMs, true)

internal fun HomeActivity.launchMotionDuration(normalMs: Long): Long =
    MotionTempo(this, "launchSpeed").duration(normalMs, true)

/**
 * Transform drawn content without moving hit targets or leaving View properties
 * on a settings page retained in the back stack. Back uses the opposite hinge.
 */
private class PageTurn(
    val back: Boolean, val classic: Boolean, val fade: Boolean,
    val sharedFrame: Rect? = null
) : Animation() {
    private val camera = Camera()
    private var x = 0f
    private var y = 0f

    override fun initialize(width: Int, height: Int, parentWidth: Int, parentHeight: Int) {
        super.initialize(width, height, parentWidth, parentHeight)
        val w = sharedFrame?.width() ?: width
        val h = sharedFrame?.height() ?: height
        x = (sharedFrame?.left ?: 0) + when {
            classic -> .5f * w
            back -> 1.04f * w
            else -> -.04f * w
        }
        y = (sharedFrame?.top ?: 0) + .5f * h
        camera.setLocation(0f, 0f, -maxOf(w, h).coerceAtLeast(180) * 3.8f / 72f)
    }

    override fun applyTransformation(fraction: Float, t: Transformation) {
        t.alpha = if (fade) fraction else (fraction * 1.6f).coerceIn(0f, 1f)
        if (fade) return
        val angle = if (classic) 89f else 78f
        val m = t.matrix
        camera.save()
        camera.rotateY((if (back) -angle else angle) * (1f - fraction))
        camera.getMatrix(m)
        camera.restore()
        m.preTranslate(-x, -y)
        m.postTranslate(x, y)
    }
}

/** Preserve each row as a unit, including its icon and secondary label. */
private fun pageRows(root: View): List<View> {
    val rows = ArrayList<View>()
    val bounds = Rect()
    fun visit(v: View, depth: Int) {
        if (v.visibility != View.VISIBLE || !v.getGlobalVisibleRect(bounds)) return
        val split = (depth == 0 || !v.isClickable) && depth < 5 &&
            ((v is LinearLayout && v.orientation == LinearLayout.VERTICAL) ||
                (v is FrameLayout && v.childCount == 1))
        if (split && v.childCount > 0) {
            for (i in 0 until v.childCount) visit(v.getChildAt(i), depth + 1)
        } else rows.add(v)
    }
    visit(root, 0)
    return rows.ifEmpty { listOf(root) }
}

internal fun HomeActivity.animatePage(v: View, back: Boolean = false) {
    if (!ValueAnimator.areAnimatorsEnabled()) return
    // Rows are only known after measuring, including restored scroll position.
    val observer = v.viewTreeObserver
    observer.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
        override fun onPreDraw(): Boolean {
            if (observer.isAlive) observer.removeOnPreDrawListener(this)
            else v.viewTreeObserver.removeOnPreDrawListener(this)
            if (!v.isAttachedToWindow || !v.isShown) return true
            val style = prefs.getString("pageStyle", "turnstile")
            val fade = reducedMotion()
            val tempo = MotionTempo(this@animatePage, "pageSpeed")
            val items = pageRows(v)
            val animateRows = !fade && style == "turnstile"
            if (v.animation is PageTurn) v.clearAnimation()
            items.forEach { if (it.animation is PageTurn) it.clearAnimation() }
            // Keep the page's opaque background in place. Using animation on the
            // outer container would expose the desktop between two settings pages.
            val targets = if (animateRows) items else if (v is ViewGroup) {
                (0 until v.childCount).map { v.getChildAt(it) }.filter { it.visibility == View.VISIBLE }
            } else listOf(v)
            val last = targets.lastIndex
            val stagger = if (animateRows) minOf(150L, last * 28L) else 0L
            val length = if (fade) 166L else if (style == "classic") 290L else 270L
            val curve = PathInterpolator(.22f, .72f, .22f, 1f)
            for ((i, target) in targets.withIndex()) {
                val offset = if (last > 0) stagger * (if (back) last - i else i) / last else 0L
                // Shared camera and hinge, expressed in this child's coordinates.
                val frame = if (animateRows || target === v) null else
                    Rect(-target.left, -target.top, v.width - target.left, v.height - target.top)
                target.startAnimation(PageTurn(back, style == "classic", fade, frame).apply {
                    duration = tempo.duration(length, false)
                    startOffset = if (offset == 0L) 0L else tempo.duration(offset, false)
                    interpolator = curve
                })
            }
            return true
        }
    })
    v.invalidate()
}
