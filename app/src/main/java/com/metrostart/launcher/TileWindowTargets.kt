package com.metrostart.launcher

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import kotlin.math.abs

/** Only visible buttons take input. The rest of the layer passes straight
 * through to the board, including touches on the other edit handles. */
internal class TileWindowTargets(
    private val home: HomeActivity,
    private val invoke: (TileMenuAction, TileShortcut?) -> Unit
) : FrameLayout(home) {
    private class Item(val action: TileMenuAction, val title: String, val shortcut: TileShortcut? = null)
    private val initial = listOf(Item(TileMenuAction.SPLIT, tr("分屏")), Item(TileMenuAction.FLOAT, tr("小窗")))
    private var menu = WindowRingMenu(initial.size)
    private val canTurn get() = menu.canTurn(ring?.capacity ?: 0)
    private val d = resources.displayMetrics.density
    private val buttons = mutableListOf<Target>()
    private val slop = ViewConfiguration.get(home).scaledTouchSlop / d
    private var ring: TileWindowRing? = null
    private var motion: ValueAnimator? = null
    private var opening = false
    private var reveal = 1f
    private var additions: ValueAnimator? = null
    private var shortcutReveal = 1f
    private var closing = false
    private var collapse = 0f
    private var turn = 0f
    private var down: RingPoint? = null
    private var turning = false
    private val sourceBounds = RectF()
    private val sourceLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * d
        color = home.palette.foreground
    }

    init {
        visibility = INVISIBLE
        clipChildren = false
        initial.forEach(::addButton)
    }

    private fun addButton(entry: Item) {
        val size = home.dp(TileWindowRing.DIAMETER)
        val button = Target(entry)
        buttons.add(button)
        addView(button, size, size)
    }

    private fun reset() {
        motion?.cancel()
        additions?.cancel()
        motion = null
        additions = null
        ring = null
        turning = false
        down = null
        while (buttons.size > initial.size) removeView(buttons.removeAt(buttons.lastIndex))
        menu = WindowRingMenu(buttons.size)
        turn = 0f
        reveal = 1f
        shortcutReveal = 1f
        collapse = 0f
        opening = false
        closing = false
        pose()
    }

    fun select(l: Float, t: Float, r: Float, b: Float) {
        reset()
        sourceBounds.set(l * d, t * d, r * d, b * d)
        sourceBounds.inset(-d, -d)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
        visibility = VISIBLE
        opening = !home.reducedMotion()
        reveal = if (opening) 0f else 1f
    }

    fun dismiss(fast: Boolean) {
        if (closing || visibility != VISIBLE) return
        // Stop hit testing immediately. Keep the last arc and the current
        // (possibly half-open) pose only for the duration of the exit.
        closing = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        down = null
        turning = false
        additions?.cancel()
        if (ring == null) {
            visibility = INVISIBLE
            reset()
            return
        }
        animate(if (fast) 108L else 162L, linear = true) { t ->
            collapse = t
            if (t == 1f) {
                visibility = INVISIBLE
                motion = null
                reset()
            } else pose()
        }
    }

    fun shortcuts(entries: List<TileShortcut>) {
        if (closing || entries.isEmpty()) return
        // Late results only extend the carousel. Never replace the pressed
        // button or move the default actions out from under the finger.
        entries.forEach { addButton(Item(TileMenuAction.SHORTCUT, it.title, it)) }
        menu = WindowRingMenu(buttons.size)
        if (reveal > .2f && ring != null && !home.reducedMotion()) {
            shortcutReveal = 0f
            additions = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = home.liveMotionDuration(190L, valueAnimator = true)
                interpolator = LinearInterpolator()
                addUpdateListener {
                    shortcutReveal = it.animatedValue as Float
                    pose()
                }
                start()
            }
        }
        pose()
    }

    fun place(layout: TileWindowRing?) {
        ring = layout
        if (layout != null && opening) {
            opening = false
            animate(260L, linear = true) {
                reveal = it
                pose()
            }
        }
        pose()
    }

    private fun lock() {
        if (motion?.isStarted == true) motion?.end()
        if (additions?.isStarted == true) additions?.end()
    }

    private fun animate(ms: Long, linear: Boolean = false, frame: (Float) -> Unit) {
        motion?.cancel()
        if (home.reducedMotion()) {
            frame(1f)
            return
        }
        motion = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = home.liveMotionDuration(ms, valueAnimator = true)
            interpolator = if (linear) LinearInterpolator() else DecelerateInterpolator(1.5f)
            addUpdateListener { frame(it.animatedValue as Float) }
            start()
        }
    }

    private fun pose() {
        invalidate()
        val layout = ring
        if (layout == null) {
            buttons.forEach { it.visibility = INVISIBLE }
            return
        }
        val count = minOf(buttons.size, layout.capacity)
        val half = .5f * home.dp(TileWindowRing.DIAMETER)
        // The next hidden neighbour rotates into the vacated slot. Buttons
        // fade only as they cross either end, leaving the rest on the same arc.
        for (slot in buttons.indices) {
            val button = buttons[menu.slot(slot)]
            val index = if (turn < 0f && slot == buttons.lastIndex) -1 else slot
            val real = index - turn
            val visible = real.coerceIn(0f, count - 1f)
            val edge = 1f - abs(real - visible)
            if (edge <= 0f) {
                button.visibility = INVISIBLE
                continue
            }
            button.visibility = VISIBLE
            val order = index.coerceIn(0, count - 1)
            val clock = if (button.item.shortcut == null) reveal else minOf(reveal, shortcutReveal)
            val openingPose = TileMenuMotion.enter(clock, order, layout.capacity)
            val remaining = TileMenuMotion.exit(collapse, order)
            val travel = openingPose * remaining
            val centre = layout.point(visible, travel)
            button.x = centre.x * d - half
            button.y = centre.y * d - half
            button.alpha = (openingPose * 1.45f).coerceAtMost(1f) * remaining * edge
            button.scaleX = (.78f + .22f * travel) * (.65f + .35f * edge)
            button.scaleY = button.scaleX
        }
    }

    // Keep the pressed tile outlined while its shortcuts are visible.
    // During edit the grid already draws its own selection and drag outline.
    override fun dispatchDraw(canvas: Canvas) {
        if (ring != null && !home.board.editing && home.board.folder?.editing != true) {
            sourceLine.alpha = (255f * reveal * (1f - collapse)).toInt()
            canvas.drawRect(sourceBounds, sourceLine)
        }
        super.dispatchDraw(canvas)
    }

    private fun buttonAt(px: Float, py: Float): Target? {
        if (closing || visibility != VISIBLE || ring == null) return null
        for (button in buttons) {
            if (button.visibility != VISIBLE || button.alpha < .35f) continue
            val radius = button.width * .5f
            val dx = px - button.x - radius
            val dy = py - button.y - radius
            if (dx * dx + dy * dy <= radius * radius) return button
        }
        return null
    }

    private fun settle(step: Int) {
        val from = turn
        var settled = false
        animate(if (step == 0) 130L else 195L) { t ->
            if (t == 1f) {
                if (!settled) menu.turn(step)
                settled = true
                turn = 0f
            } else turn = from + (step - from) * t
            pose()
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            val button = buttonAt(event.x, event.y) ?: return false
            lock()
            // A settling shortcut must never turn into a tap on its neighbour.
            if (buttonAt(event.x, event.y) !== button) return true
            turning = false
            down = RingPoint(event.x / d, event.y / d)
            parent.requestDisallowInterceptTouchEvent(true)
        }
        val start = down
        val layout = ring
        if ((action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_DOWN) &&
            start != null && layout != null) {
            val here = RingPoint(event.x / d, event.y / d)
            if (!turning && (event.pointerCount > 1 || !start.near(here.x, here.y, slop))) {
                turning = true
                val cancel = MotionEvent.obtain(event)
                cancel.action = MotionEvent.ACTION_CANCEL
                super.dispatchTouchEvent(cancel)
                cancel.recycle()
            }
            if (turning && canTurn) {
                turn = layout.slide(start, here).coerceIn(-1f, 1f)
                if (abs(turn) >= 1f) {
                    menu.turn(turn.toInt())
                    turn = 0f
                    down = here
                }
                pose()
            }
        }
        if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP ||
            action == MotionEvent.ACTION_POINTER_DOWN) {
            down = null
            if (turning) {
                turning = false
                settle(if (action == MotionEvent.ACTION_UP) menu.snap(turn) else 0)
                return true
            }
        }
        return turning || super.dispatchTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        motion?.cancel()
        additions?.cancel()
        if (closing) {
            visibility = INVISIBLE
            reset()
        }
        super.onDetachedFromWindow()
    }

    private inner class Target(val item: Item) : View(home) {
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            isFocusable = true
            setOnClickListener { if (!closing) invoke(item.action, item.shortcut) }
            contentDescription = item.title
        }

        override fun getAccessibilityClassName(): CharSequence = android.widget.Button::class.java.name

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            // Adjacent circular targets can have overlapping rectangular bounds.
            if (event.actionMasked == MotionEvent.ACTION_DOWN &&
                !RingPoint(width * .5f, height * .5f).near(event.x, event.y, width * .5f)) return false
            return super.dispatchTouchEvent(event)
        }

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            if (canTurn) {
                info.isScrollable = true
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
            }
        }

        override fun performAccessibilityAction(action: Int, args: Bundle?): Boolean {
            if (canTurn && (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD ||
                    action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) {
                lock()
                settle(if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) 1 else -1)
                return true
            }
            return super.performAccessibilityAction(action, args)
        }

        override fun onDraw(canvas: Canvas) {
            val entry = item
            canvas.save()
            canvas.translate(width * .5f, height * .5f)
            canvas.scale(d, d)
            ink.style = Paint.Style.FILL
            ink.color = if (isPressed) home.accent else Color.BLACK
            canvas.drawCircle(0f, 0f, 22.5f, ink)
            ink.style = Paint.Style.STROKE
            ink.color = Color.WHITE
            ink.strokeWidth = 2f
            canvas.drawCircle(0f, 0f, 21.5f, ink)
            ink.color = if (isPressed) home.accentText else Color.WHITE
            ink.strokeWidth = 1.85f
            when (entry.action) {
                TileMenuAction.SPLIT -> {
                    if (home.boardFormat.tablet) canvas.rotate(90f)
                    canvas.drawRect(-11f, -10f, 11f, -2f, ink)
                    canvas.drawRect(-11f, 2f, 11f, 10f, ink)
                }
                TileMenuAction.FLOAT -> {
                    canvas.drawRect(-12f, -9f, 12f, 9f, ink)
                    ink.style = Paint.Style.FILL
                    canvas.drawRect(-1.5f, -5.5f, 8.5f, 2f, ink)
                }
                TileMenuAction.SHORTCUT -> {
                    val icon = entry.shortcut?.icon
                    if (icon != null) {
                        canvas.scale(1f / d, 1f / d)
                        val radius = home.dp(14)
                        icon.setBounds(-radius, -radius, radius, radius)
                        icon.draw(canvas)
                    } else {
                        canvas.drawLine(-8f, 8f, 8f, -8f, ink)
                        canvas.drawLine(-6f, -8f, 9f, -8f, ink)
                        canvas.drawLine(8f, -8f, 8f, 6f, ink)
                    }
                }
            }
            canvas.restore()
        }
    }
}
