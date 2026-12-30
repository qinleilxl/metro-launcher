package com.metrostart.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.abs

/** The host owns application surfaces and coalesces live display resizes. */
internal class SplitPaneLayout(context: Context) : ViewGroup(context) {
    var onResizing: (WindowResize.DividerMotion?) -> Unit = {}
    var onStackGrip: () -> Unit = {}
    var onMenu: () -> Unit = {}
    var hasApp: (View) -> Boolean = { false }
    var onAppBack: (View) -> Unit = {}
    var accent: Int = Color.WHITE
        set(value) {
            field = value
            handles.forEach { it.invalidate() }
        }
    private var pattern = SplitPattern.TOP_BOTTOM
    private var panes = emptyList<View>()
    private val handles = List(4) { Handle(it) }
    val rail = StageRail(context)
    private val exchange = FloatingMotion(context, "pageSpeed", ::transition)
    private var origins = emptyMap<View, SplitGeometry.Box>()
    private var animateLayout = false
    private var adding: View? = null
    private var ratios = SplitRatios.restore(null)
    private var geometry = SplitGeometry(pattern, 0, 0, resources.displayMetrics.density)
    fun savedRatios() = SplitRatios.save(ratios)
    val railWidth get() = SplitGeometry.RAIL_FRACTION
    var railOnRight = false
        set(value) {
            if (field == value) return
            active?.finish(cancel = true)
            finishMotion()
            field = value
            requestLayout()
        }
    fun restoreRatios(values: FloatArray?) {
        ratios = SplitRatios.restore(values)
    }
    var onGeometry: (SplitGeometry) -> Unit = {}
    private var active: Handle? = null
    private var editor: View? = null
    private var keyboard = 0
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        setBackgroundColor(Color.BLACK)
        addView(rail)
        rail.visibility = GONE
        rail.setOnScrollChangeListener { _, _, _, _, _ ->
            if (pattern == SplitPattern.STAGE) {
                panes.forEachIndexed { i, pane ->
                    if (i > 0) pane.offsetTopAndBottom(geometry.preview(i - 1).top - rail.scrollY - pane.top)
                }
            }
        }
        handles.forEach { addView(it) }
    }

    fun show(pattern: SplitPattern, panes: List<View>, added: View? = null) {
        val stage = pattern == SplitPattern.STAGE
        require((if (stage) panes.size in 2..WindowSizing.MAX_WINDOWS else panes.size == pattern.count)
            && panes.toSet().size == panes.size)
        if (this.pattern == pattern && this.panes == panes && !stage) return
        active?.finish(cancel = true)
        finishMotion()
        // A promotion is composited over the previous board by SplitTransition.
        // Both slots must already cover their final bounds, even if copying the
        // old frame failed. Crossing two shrinking rectangles exposes the host.
        val promotion = this.panes.firstOrNull() !== panes.first() && panes.first() in this.panes
        animateLayout = stage && this.pattern == pattern && width > 0 && !promotion &&
            (added != null || this.panes != panes)
        adding = added
        if (animateLayout && this.pattern == SplitPattern.STAGE) {
            origins = this.panes.filter { it.height > 0 && it !== added }.associateWith {
                SplitGeometry.Box(it.left, it.top, it.right, it.bottom)
            }
        }
        if (added != null || !stage) rail.scrollTo(0, 0)
        // A detach would destroy the TextureView, even if the very next
        // operation added that same application back in another slot.
        this.panes.filterNot { it in panes }.forEach { removeView(it) }
        for (pane in panes) if (pane.parent !== this) addView(pane, indexOfChild(rail))
        this.pattern = pattern
        this.panes = panes.toList()
        rail.visibility = if (stage) VISIBLE else GONE
        if (stage) rail.bind(panes)
        requestLayout()
    }

    private fun transition(t: Float) {
        for ((i, pane) in panes.withIndex()) {
            val from = origins[pane]
            val remaining = 1f - t
            val enter = from == null
            val scale = if (enter) 1f - .1f * remaining else
                1f + ((from.width.toFloat() / pane.width.coerceAtLeast(1)) - 1f) * remaining
            pane.pivotX = 0f
            pane.pivotY = 0f
            pane.scaleX = scale
            pane.scaleY = scale
            pane.alpha = if (enter) t else 1f
            pane.translationZ = if (i == 0 && t < 1f) context.dp(2).toFloat() else 0f
            pane.translationX = ((from?.left ?: (pane.left + pane.width / 20)) - pane.left) * remaining
            pane.translationY = ((from?.top ?: (pane.top - context.dp(if (pane === adding) 48 else 16))) -
                pane.top) * remaining
        }
    }

    private fun finishMotion() {
        exchange.cancel()
        if (pattern == SplitPattern.STAGE) {
            panes.forEach {
                it.animate().cancel()
                it.rotationX = 0f
                it.rotationY = 0f
            }
            transition(1f)
        }
        origins = emptyMap()
        adding = null
        animateLayout = false
    }

    private class AppEdge(val pane: View, val x: Float, val y: Float, val swipe: EdgeSwipe) {
        var captured = false
    }
    private var edge: AppEdge? = null
    private var systemEdge: AppEdge? = null
    private var systemEdgeTime = 0L
    private var systemGesture = false

    fun systemBackStarted(right: Boolean, screenY: Float) {
        val origin = IntArray(2)
        getLocationOnScreen(origin)
        systemGesture = true
        systemEdge = appEdge(if (right) width.toFloat() else 0f, screenY - origin[1])
    }

    fun clearSystemBack() {
        systemEdge = null
        systemGesture = false
    }

    private fun appEdge(x: Float, y: Float): AppEdge? {
        val band = context.dp(18)
        for ((index, pane) in panes.withIndex()) {
            if (pattern == SplitPattern.STAGE && index > 0) break
            if (!hasApp(pane) || y < pane.top || y >= pane.bottom) continue
            // Include the bare seam beside the main pane. Its centre grip has
            // already had first refusal and the scrolling rail keeps its own area.
            val seam = if (pattern == SplitPattern.STAGE) geometry.bars.single().box else null
            val start = if (seam != null && !geometry.rightRail) seam.left else pane.left
            val end = if (seam != null && geometry.rightRail) seam.right else pane.right
            val side = when {
                x >= start && x < pane.left + band -> SwipeEdge.LEFT
                x <= end && x > pane.right - band -> SwipeEdge.RIGHT
                else -> continue
            }
            return AppEdge(pane, x, y, EdgeSwipe(side, context.dp(40).toFloat(), 0L))
        }
        return null
    }

    // Android can take over an outer-edge swipe with CANCEL followed by Back.
    // Route that one callback to the originating pane, never a later button press.
    fun forwardSystemBack(): Boolean {
        val pending = systemEdge ?: return false
        systemEdge = null
        if ((!systemGesture && SystemClock.uptimeMillis() - systemEdgeTime !in 0L..800L) ||
            pending.pane !in panes || !hasApp(pending.pane)) return false
        onAppBack(pending.pane)
        return true
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            if (exchange.running) finishMotion()
            clearSystemBack()
            val handled = super.dispatchTouchEvent(event)
            val grip = pattern == SplitPattern.STAGE && handles.any {
                it.visibility == VISIBLE && event.x in it.left.toFloat()..it.right.toFloat() &&
                    event.y in it.top.toFloat()..it.bottom.toFloat()
            }
            edge = if (active == null && !grip) appEdge(event.x, event.y) else null
            return handled || edge != null
        }
        val stroke = edge ?: return super.dispatchTouchEvent(event)
        if (action == MotionEvent.ACTION_CANCEL || event.pointerCount != 1) {
            if (action == MotionEvent.ACTION_CANCEL && event.pointerCount == 1 &&
                (stroke.pane.left == 0 && stroke.swipe.edge == SwipeEdge.LEFT ||
                    stroke.pane.right == width && stroke.swipe.edge == SwipeEdge.RIGHT)) {
                systemEdge = stroke
                systemEdgeTime = event.eventTime
            }
            edge = null
            return stroke.captured || super.dispatchTouchEvent(event)
        }
        val dx = event.x - stroke.x
        val dy = event.y - stroke.y
        if (!stroke.captured) {
            val inward = if (stroke.swipe.edge == SwipeEdge.LEFT) dx else -dx
            val slop = ViewConfiguration.get(context).scaledTouchSlop
            if (inward < -slop || abs(dy) > maxOf(slop.toFloat(), inward * .67f)) {
                edge = null
            } else if (inward > slop) {
                stroke.captured = true
                // End the app's original press before sending a single Back.
                val cancel = MotionEvent.obtain(event)
                cancel.action = MotionEvent.ACTION_CANCEL
                super.dispatchTouchEvent(cancel)
                cancel.recycle()
            }
        }
        if (action == MotionEvent.ACTION_UP) {
            edge = null
            if (stroke.captured && stroke.swipe.release(dx, dy, event.eventTime) == SwipeAction.BACK &&
                stroke.pane in panes && hasApp(stroke.pane)) onAppBack(stroke.pane)
        } else stroke.swipe.move(dx, dy, event.eventTime)
        return stroke.captured || super.dispatchTouchEvent(event)
    }

    fun revealEditor(view: View?, inset: Int) {
        val next = view.takeIf { inset > 0 }
        if (editor === next && keyboard == inset) return
        editor = next
        keyboard = inset
        requestLayout()
    }

    private fun box(i: Int): SplitGeometry.Box {
        if (pattern == SplitPattern.STAGE && i > 0) return geometry.preview(i - 1)
        val box = geometry.panes[i]
        if (panes[i] !== editor) return box
        val fit = WindowSizing.inputBounds(geometry.height, keyboard, box.top, box.height)
        return box.copy(bottom = box.top + fit.height)
    }

    private fun exact(px: Int) = MeasureSpec.makeMeasureSpec(px, MeasureSpec.EXACTLY)

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        val h = MeasureSpec.getSize(heightSpec)
        val density = resources.displayMetrics.density
        if (w != geometry.width || h != geometry.height || density != geometry.density) {
            active?.finish(cancel = true)
            if (exchange.running) finishMotion()
        }
        val fullHeight = h + if (pattern == SplitPattern.STAGE) (layoutParams as MarginLayoutParams).topMargin else 0
        geometry = SplitGeometry(pattern, w, fullHeight, density, ratios[pattern.ordinal], railOnRight)
        // A preview can keep identical measure specs when the main pane's
        // height or display budget changes. Bind before View.measure can skip it.
        onGeometry(geometry)
        panes.forEachIndexed { i, pane ->
            val box = box(i)
            pane.measure(exact(box.width), exact(box.height))
        }
        if (rail.visibility == VISIBLE) {
            rail.size(geometry)
            rail.measure(exact(geometry.columns.first), exact(h))
        }
        handles.forEachIndexed { i, handle ->
            val bar = geometry.bars.getOrNull(i)
            if (bar == null || panes.isEmpty() || bar.box.width == 0 || bar.box.height == 0) {
                handle.visibility = GONE
            } else {
                handle.bar = bar
                handle.visibility = VISIBLE
                // Limit the actual hit box to the centre grip, including for
                // accessibility. The rest of the divider belongs to app gestures.
                val touch = context.dp(24)
                val length = context.dp(54)
                handle.measure(exact(if (bar.vertical) touch else minOf(bar.box.width, length)),
                    exact(if (bar.vertical) minOf(bar.box.height, length) else touch))
            }
        }
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        if (rail.visibility == VISIBLE) {
            val x = geometry.railLeft
            rail.layout(x, 0, x + rail.measuredWidth, rail.measuredHeight)
        }
        var pan = 0
        panes.forEachIndexed { i, pane ->
            val box = box(i)
            val scroll = if (i > 0 && pattern == SplitPattern.STAGE) rail.scrollY else 0
            pane.layout(box.left, box.top - scroll, box.right, box.bottom - scroll)
            if (pane === editor) pan = WindowSizing.inputBounds(height, keyboard, box.top, box.height).pan
        }
        translationY = -pan.toFloat()
        if (animateLayout) {
            animateLayout = false
            exchange.set(0f)
            exchange.turn(1f, 245L) { origins = emptyMap(); adding = null }
        }
        for (handle in handles) if (handle.visibility == VISIBLE) {
            val box = handle.bar.box
            val left = box.left + (box.width - handle.measuredWidth) / 2
            val top = box.top + (box.height - handle.measuredHeight) / 2
            handle.layout(left, top, left + handle.measuredWidth, top + handle.measuredHeight)
        }
    }

    override fun onDetachedFromWindow() {
        finishMotion()
        active?.finish(cancel = true)
        super.onDetachedFromWindow()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) active?.finish(cancel = true)
    }

    private inner class Handle(private val index: Int) : View(context) {
        lateinit var bar: SplitGeometry.Bar
        private val axis get() = bar.axis
        private val thickness get() = if (bar.vertical) bar.box.width else bar.box.height
        private var origin = 0f
        private lateinit var motion: WindowResize.DividerMotion
        private lateinit var initial: SplitGeometry
        private var moving = false

        init {
            visibility = GONE
            isFocusable = true
            setOnClickListener { onMenu() }
        }

        override fun onDraw(canvas: Canvas) {
            val vertical = bar.vertical
            val half = (if (vertical) height else width) / 2f
            val edge = thickness / 2f
            if (half <= 0f || edge <= 0f) return
            canvas.save()
            canvas.translate(width / 2f, height / 2f)
            if (vertical) canvas.rotate(90f)
            val lit = active === this || (bar.peer == null && active?.bar?.vertical == vertical) || isFocused
            if (lit) {
                ink.color = accent
                canvas.drawRect(-half, -edge, half, edge, ink)
            }
            ink.color = if (lit && Color.luminance(accent) > .34f) Color.BLACK else Color.WHITE
            val radius = minOf(edge, geometry.density * 1.5f)
            val length = minOf(half * .6f, geometry.density * 19)
            canvas.drawRoundRect(-length, -radius, length, radius, radius, radius, ink)
            canvas.restore()
        }

        private fun adjust(value: SplitRatios) {
            if (ratios[pattern.ordinal] != value) {
                ratios[pattern.ordinal] = value
                this@SplitPaneLayout.requestLayout()
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val raw = if (bar.vertical) event.rawX else event.rawY
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                if (active != null) return false
                active = this
                if (pattern == SplitPattern.TOP_BOTTOM) onStackGrip()
                initial = geometry
                origin = raw
                motion = WindowResize.DividerMotion(geometry.density, raw, event.eventTime)
                handles.forEach { it.invalidate() }
                parent.requestDisallowInterceptTouchEvent(true)
                return true
            }
            if (active !== this) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    motion.move(raw, event.eventTime)
                    val delta = raw - origin
                    if (!moving && abs(delta) > ViewConfiguration.get(context).scaledTouchSlop) {
                        moving = true
                        if (pattern != SplitPattern.STAGE) onResizing(motion)
                    }
                    if (moving && pattern != SplitPattern.STAGE) adjust(initial.moved(index, delta))
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        val tap = !moving
                        finish(cancel = false)
                        if (tap) performClick()
                    }
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> finish(cancel = true)
            }
            return true
        }

        fun finish(cancel: Boolean) {
            if (cancel) adjust(initial.ratios)
            active = null
            handles.forEach { it.invalidate() }
            parent?.requestDisallowInterceptTouchEvent(false)
            if (moving) {
                moving = false
                if (pattern != SplitPattern.STAGE) onResizing(null)
            }
        }

        private fun step(direction: Int): Boolean {
            if (active != null) return false
            if (direction < 0 && axis.first == axis.min || direction > 0 && axis.first == axis.max)
                return false
            adjust(geometry.moved(index, direction * maxOf(1f, .05f * axis.space), step = true))
            return true
        }

        override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = when (keyCode) {
            if (bar.vertical) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_UP -> step(-1)
            if (bar.vertical) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_DOWN -> step(1)
            else -> super.onKeyDown(keyCode, event)
        }

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            if (!::bar.isInitialized) return
            if (pattern == SplitPattern.STAGE) {
                info.contentDescription = tr("分屏工作台")
                return
            }
            info.contentDescription = if (bar.vertical) tr("调整分屏宽度") else tr("调整分屏高度")
            if (axis.space > 0) info.text = "${100 * axis.first / axis.space}%"
            info.isScrollable = axis.min != axis.max
            if (axis.first > axis.min) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
            if (axis.first < axis.max) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        }

        override fun performAccessibilityAction(action: Int, args: Bundle?): Boolean = when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> step(-1)
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> step(1)
            else -> super.performAccessibilityAction(action, args)
        }
    }
}
