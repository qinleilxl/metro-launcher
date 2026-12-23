package com.metrostart.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ScrollView
import kotlin.math.roundToInt

/** The selected row stays at full size while the rest of the app list recedes. */
internal class AppMenu(private val home: HomeActivity, anchor: View, private val item: View, title: String) : FrameLayout(home) {
    private val apps = home.pages.apps
    private val position = Rect(0, 0, anchor.width, anchor.height).also {
        home.pages.offsetDescendantRectToMyCoords(anchor, it)
    }
    private val shade = ColorDrawable(home.palette.background)
    private val rows = home.column()
    private val menu = ScrollView(home).apply {
        setBackgroundColor(home.palette.foreground)
        isVerticalScrollBarEnabled = true
        isScrollbarFadingEnabled = false
        if (android.os.Build.VERSION.SDK_INT >= 29) verticalScrollbarThumbDrawable =
            ColorDrawable(home.palette.background).apply { alpha = 165 }
        overScrollMode = OVER_SCROLL_NEVER
        addView(rows, LayoutParams(FILL, AUTO))
    }
    private val rowHeight = maxOf(home.dp(50), android.util.TypedValue.applyDimension(
        android.util.TypedValue.COMPLEX_UNIT_SP, 32f, resources.displayMetrics).roundToInt())
    private val clip = Rect()
    private val still = home.reducedMotion()
    private var progress = 0f
    private var clock: ValueAnimator? = null
    private var above = false
    private var closing = false

    init {
        background = shade
        setOnClickListener { close() }
        item.setBackgroundColor(home.palette.background)
        addView(item, position.width(), position.height())
        addView(menu)
        if (android.os.Build.VERSION.SDK_INT >= 28) accessibilityPaneTitle = title
    }

    fun command(title: String, action: () -> Unit) {
        if (closing) return
        val pressed = intArrayOf(android.R.attr.state_pressed)
        val focused = intArrayOf(android.R.attr.state_focused)
        rows.addView(home.label(title, 21).apply {
            isFocusable = true
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            background = StateListDrawable().apply {
                addState(pressed, ColorDrawable(home.accent))
                addState(focused, ColorDrawable(home.accent))
                addState(intArrayOf(), ColorDrawable(0))
            }
            setTextColor(ColorStateList(arrayOf(pressed, focused, intArrayOf()),
                intArrayOf(home.accentText, home.accentText, home.palette.background)))
            pad(20, 0)
            fitLine(14, 21)
            setOnClickListener {
                if (!closing) {
                    close(false)
                    action()
                }
            }
        }, FILL, rowHeight)
    }

    fun show() {
        home.pages.appMenu = this
        apps.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        home.pages.addView(this, FILL, FILL)
        home.hideKeyboard()
        animateTo(1f)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        val safeTop = apps.paddingTop.coerceAtMost(h)
        val itemHeight = position.height().coerceAtMost(h - safeTop)
        position.offsetTo(position.left, position.top.coerceIn(safeTop, h - itemHeight))
        item.measure(MeasureSpec.makeMeasureSpec(position.width(), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(itemHeight, MeasureSpec.EXACTLY))
        val room = maxOf(position.top - safeTop, h - position.bottom)
        val count = minOf(5, rows.childCount, (room / rowHeight).coerceAtLeast(1))
        val target = minOf(room, rowHeight * count)
        above = h - position.bottom < target
        menu.measure(MeasureSpec.makeMeasureSpec(minOf(w, home.dp(560)), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(target, MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        item.layout(position.left, position.top, position.right, position.top + item.measuredHeight)
        val left = (position.left - home.dp(66)).coerceIn(0, width - menu.measuredWidth)
        val top = if (above) item.top - menu.measuredHeight else item.bottom
        menu.layout(left, top, left + menu.measuredWidth, top + menu.measuredHeight)
        frame(progress)
    }

    private fun frame(value: Float) {
        progress = value
        shade.alpha = (155 * value).roundToInt()
        if (!still) {
            apps.pivotY = position.exactCenterY()
            apps.scaleX = 1f - .045f * value
            apps.scaleY = apps.scaleX
        }
        val h = menu.height
        val shown = (h * value).roundToInt()
        clip.set(0, if (above) h - shown else 0, menu.width, if (above) h else shown)
        menu.clipBounds = clip
    }

    private fun animateTo(target: Float) {
        clock?.apply { removeAllListeners(); cancel() }
        if (still) {
            frame(target)
            if (closing) finish()
            return
        }
        clock = ValueAnimator.ofFloat(progress, target).apply {
            duration = home.pageMotionDuration(if (closing) 120L else 215L)
            interpolator = PathInterpolator(.16f, .72f, .26f, 1f)
            addUpdateListener { frame(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) { if (closing) finish() }
            })
            start()
        }
    }

    fun close(animated: Boolean = true) {
        if (closing && animated) return
        closing = true
        if (animated) animateTo(0f) else finish()
    }

    private fun finish() {
        clock?.apply { removeAllListeners(); cancel() }
        clock = null
        if (home.pages.appMenu !== this) return
        home.pages.appMenu = null
        apps.scaleX = 1f
        apps.scaleY = 1f
        apps.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
        home.pages.removeView(this)
    }
}
