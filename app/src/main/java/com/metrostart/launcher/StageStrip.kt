package com.metrostart.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import java.util.concurrent.ExecutorService
import kotlin.math.abs
import kotlin.math.roundToInt

/** The board always reserves just one resting row. The extra row and search field
 * unfold over live windows, so typing and dragging never resize their displays. */
internal class StageStrip(
    context: Context, worker: ExecutorService, private val order: SplitAppOrder,
    private val pick: (SplitApp) -> Unit
) : FrameLayout(context) {
    private val accent = context.windowAccent
    private val motion = FloatingMotion(context, "pageSpeed", ::frame)
    private var fraction = 0f
    private var open = false
    private var disposed = false
    private var spec = StageStripLayout.fit(1, 1, 0, 1f)
    private var source = emptyList<SplitApp>()
    private var used = emptySet<String>()
    private var keys = emptyMap<SplitApp, StageStripMatch>()
    private var available = source
    private var matches = source
    private var savedAnchor = 0f
    private var filtered = false
    private val iconBand = StageStripIcons(context, worker, ::select)
    private val empty = context.windowLabel(tr("没有匹配的应用")).apply {
        gravity = Gravity.CENTER
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        visibility = GONE
    }
    private val search = SplitSearchField(context).apply {
        background = null
        pad(4, 0)
        setHintTextColor(0xffc0c3c5.toInt())
        isSaveEnabled = false
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO
        setOnEditorActionListener { _, id, _ ->
            if (id != EditorInfo.IME_ACTION_SEARCH) false
            else {
                if (filtered && matches.size == 1) select(matches.first()) else hideInput()
                true
            }
        }
    }
    private val clear = WindowButton(context, WindowIcon.CLOSE) {
        search.text.clear()
        search.openInput()
    }.apply {
        contentDescription = tr("清空")
        tooltipText = contentDescription
        visibility = GONE
    }
    private val field = context.row().apply {
        isBaselineAligned = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setOnClickListener { search.openInput() }
        setBackgroundColor(0xff101416.toInt())
        addView(ImageView(context).apply {
            setImageResource(R.drawable.g_find)
            pad(9, 9)
        }, context.dp(39), FILL)
        weight(search, FILL)
        addView(clear, context.dp(44), FILL)
        visibility = INVISIBLE
    }
    private val grip = Grip()
    val expanded get() = open || fraction > 0f || grip.dragging
    val editing get() = search.isFocused

    init {
        setBackgroundColor(Color.TRANSPARENT)
        isClickable = true
        isFocusableInTouchMode = true
        addView(iconBand)
        addView(empty)
        addView(field)
        addView(grip)
        search.setOnFocusChangeListener { _, focused ->
            field.background.setTint(if (focused) 0xff080a0c.toInt() else 0xff101416.toInt())
            search.setHintTextColor(if (focused) Color.WHITE else 0xffc0c3c5.toInt())
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { filter() }
        })
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val icon = field.getChildAt(0)
        icon.layoutParams = icon.layoutParams.apply { width = context.dp(39) }
        icon.pad(9, 9)
        clear.layoutParams = clear.layoutParams.apply { width = context.dp(44) }
        search.pad(4, 0)
        empty.fitLine(11, 16)
    }

    fun viewport(width: Int, height: Int, ime: Int) {
        if (disposed || width <= 0 || height <= 0) return
        val next = StageStripLayout.fit(width, height, if (editing) ime else 0,
            resources.displayMetrics.density)
        if (spec != next) {
            spec = next
            val side = spec.searchColumn
            val inset = side + (width - side - spec.cell * spec.columns) / 2
            iconBand.layoutParams = LayoutParams(spec.columns * spec.cell, spec.row * 2).apply {
                leftMargin = inset
            }
            empty.layoutParams = LayoutParams(FILL, spec.row * 2).apply { leftMargin = side }
            val gap = minOf(context.dp(10), width / 18)
            field.layoutParams = if (side > 0) {
                LayoutParams(side - gap * 2, spec.search, Gravity.TOP or Gravity.LEFT).apply {
                    leftMargin = gap
                    topMargin = spec.row - spec.search / 2
                }
            } else LayoutParams(FILL, spec.search, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                val margin = maxOf(gap, (width - context.dp(600)) / 2)
                setMargins(margin, spec.row * 2, margin, 0)
            }
            grip.layoutParams = LayoutParams(FILL, spec.grip + context.dp(9), Gravity.BOTTOM)
            iconBand.show(matches, spec, expanded)
        }
        frame(fraction)
    }

    fun show(apps: List<SplitApp>, used: Set<String>) {
        // A rail/main exchange has no effect on the available apps or scroll.
        if (disposed || (source === apps && this.used == used)) return
        this.used = used
        if (source !== apps) {
            source = apps
            keys = apps.associateWith { StageStripMatch(it.title, it.info.componentName.packageName, it.instance) }
        }
        refreshOrder()
    }

    fun refreshOrder() {
        if (disposed) return
        val next = order.choices(source, used)
        if (next != available) filter(next)
    }

    private fun filter(items: List<SplitApp> = available) {
        val query = stripKey(search.text.toString())
        val active = query.isNotEmpty()
        if (!filtered) savedAnchor = iconBand.anchor()
        val changed = items !== available
        if (changed) {
            savedAnchor = stageStripAnchor(savedAnchor, available, items)
            available = items
        }
        val next = if (active) available.filter { keys.getValue(it).matches(query) } else available
        val anchor = when {
            !active -> savedAnchor
            changed && filtered -> stageStripAnchor(iconBand.anchor(), matches, next)
            else -> 0f
        }
        matches = next
        filtered = active
        clear.visibility = if (search.text.isNotEmpty()) VISIBLE else GONE
        empty.visibility = if (active && matches.isEmpty()) VISIBLE else GONE
        iconBand.show(matches, spec, expanded, anchor)
    }

    private fun select(item: SplitApp) {
        if (disposed || grip.dragging || motion.running || item !in matches) return
        if (expanded) collapse()
        pick(item)
        if (!disposed && item.instance in used) order.select(item.id)
    }

    private fun hideInput() {
        if (!editing) return
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
        requestFocus()
    }

    private fun frame(progress: Float) {
        // Only the expanded search sheet needs an opaque surface over the apps.
        setBackgroundColor(Color.argb((255f * (progress * 3f).coerceIn(0f, 1f)).roundToInt(), 32, 37, 39))
        fraction = progress
        val size = (spec.closed + (spec.open - spec.closed) * progress).roundToInt()
        layoutParams?.let {
            if (it.height != size) {
                it.height = size
                requestLayout()
            }
        }
        val reveal = ((progress - .4f) / .6f).coerceIn(0f, 1f)
        field.visibility = if (reveal > 0f) VISIBLE else INVISIBLE
        field.alpha = reveal
        field.pivotY = 0f
        field.rotationX = -30f * (1f - reveal)
        field.translationY = -spec.search * .14f * (1f - reveal)
        elevation = context.dp(7) * progress
        grip.invalidate()
    }

    private fun settle(show: Boolean, animate: Boolean = true) {
        open = show
        if (show) iconBand.show(matches, spec, true) else hideInput()
        grip.contentDescription = if (show) tr("收起") else tr("搜索应用")
        val destination = if (show) 1f else 0f
        fun finish() {
            if (!show) {
                if (search.text.isNotEmpty()) search.text.clear()
                iconBand.show(matches, spec, false)
            }
        }
        if (animate) motion.turn(destination, if (show) 225L else 165L, ::finish)
        else {
            motion.set(destination)
            finish()
        }
    }

    fun expand() {
        if (!disposed && !open && !grip.dragging) settle(true)
    }

    fun collapse(animate: Boolean = true) {
        if (disposed || !expanded) return
        grip.cancelDrag()
        settle(false, animate)
    }

    fun dispose() {
        disposed = true
        motion.cancel()
        grip.cancelDrag()
        iconBand.dispose()
    }

    private inner class Grip : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var tracker: VelocityTracker? = null
        private var start = 0f
        private var originX = 0f
        private var originY = 0f
        private var moved = false
        var dragging = false
            private set
        init {
            isFocusable = true
            contentDescription = tr("搜索应用")
            setOnClickListener { settle(!open) }
        }

        override fun onDraw(canvas: Canvas) {
            val cy = height - spec.grip / 2f
            val half = minOf(width / 4f, context.dp(21) + fraction * context.dp(8))
            val r = context.dp(3) / 2f
            paint.color = if (isPressed && Color.luminance(accent) > .14f) accent else 0xffdce0e2.toInt()
            canvas.drawRoundRect(width / 2f - half, cy - r, width / 2f + half, cy + r, r, r, paint)
        }

        fun cancelDrag() {
            tracker?.recycle()
            tracker = null
            dragging = false
            isPressed = false
            invalidate()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val action = event.actionMasked
            if (action == MotionEvent.ACTION_DOWN) {
                if (abs(event.x - width / 2f) > context.dp(60)) return false
                // The grip's extra hit area must not steal the bottom of the search field.
                if (open && spec.searchColumn == 0 && event.y < height - spec.grip) return false
                tracker = VelocityTracker.obtain()
                originX = event.rawX
                originY = event.rawY
                start = fraction
                moved = false
                isPressed = true
                invalidate()
            }
            val velocity = tracker ?: return false
            // The grip moves with the finger. Velocity must use screen coordinates.
            val raw = MotionEvent.obtain(event)
            raw.offsetLocation(event.rawX - event.x, event.rawY - event.y)
            velocity.addMovement(raw)
            raw.recycle()
            val dy = event.rawY - originY
            val dx = event.rawX - originX
            when (action) {
                MotionEvent.ACTION_MOVE -> {
                    if (!moved && maxOf(abs(dx), abs(dy)) > ViewConfiguration.get(context).scaledTouchSlop) {
                        moved = true
                        dragging = abs(dy) > abs(dx)
                        if (dragging) {
                            motion.cancel()
                            iconBand.show(matches, spec, true)
                        }
                    }
                    if (dragging) motion.set((start + dy / (spec.open - spec.closed).coerceAtLeast(1)).coerceIn(0f, 1f))
                }
                MotionEvent.ACTION_UP -> {
                    velocity.computeCurrentVelocity(1000)
                    val expand = StageStripLayout.settle(fraction, velocity.yVelocity / resources.displayMetrics.density, open)
                    val drag = dragging
                    cancelDrag()
                    if (!moved) performClick() else if (drag) settle(expand)
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                    val resume = dragging
                    cancelDrag()
                    if (resume) settle(open)
                }
            }
            return true
        }
    }
}
