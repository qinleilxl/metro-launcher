package com.metrostart.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlin.math.abs
import kotlin.math.roundToInt

/** A transparent, native scrolling hit layer. The live app views never
 * reparent, even when a thumbnail trades places with the main viewport. */
internal class StageRail(context: Context) : ScrollView(context) {
    private val cards = context.column()
    private val slop get() = ViewConfiguration.get(context).scaledTouchSlop
    var select: (View) -> Unit = {}
    var isAddCard: (View) -> Boolean = { false }
    var remove: (View) -> Unit = {}
    var menu: () -> Unit = {}
    private var pitch = 0
    private var cardHeight = 0
    private var outward = -1f
    private var needsSizing = false
    private var anchor = 0.0
    private var restoreAnchor = false
    // A fraction of a card survives density, height and cover/inner display changes.
    val position get() = pendingPosition ?: (scrollY.toFloat() / pitch.coerceAtLeast(1))
    private var pendingPosition: Float? = null
    fun restorePosition(value: Float) {
        pendingPosition = value
        requestLayout()
    }

    init {
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        addView(cards, LayoutParams(FILL, AUTO))
    }

    fun bind(panes: List<View>) {
        anchor = scrollY.toDouble() / pitch.coerceAtLeast(1)
        // A second finger-down may already be tracking another preview when
        // the previous selection commits. Keep its gesture and scroll anchor.
        while (cards.childCount >= panes.size) cards.removeViewAt(cards.childCount - 1)
        for (index in 1 until panes.size) {
            val pane = panes[index]
            val old = cards.getChildAt(index - 1) as? Card
            if (old != null && old.pane === pane && old.add == isAddCard(pane)) {
                old.contentDescription = pane.contentDescription
            } else {
                if (old != null) cards.removeViewAt(index - 1)
                cards.addView(Card(pane), index - 1, LinearLayout.LayoutParams(FILL, 1))
                needsSizing = true
            }
        }
    }

    fun size(geometry: SplitGeometry) {
        outward = if (geometry.rightRail) 1f else -1f
        if (!needsSizing && pitch == geometry.previewPitch && cardHeight == geometry.previewHeight) return
        needsSizing = false
        restoreAnchor = true
        pitch = geometry.previewPitch
        cardHeight = geometry.previewHeight
        for (i in 0 until cards.childCount) {
            val card = cards.getChildAt(i)
            card.layoutParams = (card.layoutParams as LinearLayout.LayoutParams).apply {
                height = cardHeight
                topMargin = if (i == 0) 0 else geometry.railGap
            }
        }
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        // Preserve the original item + fraction across a sequence of resizes.
        // Reusing rounded pixels each frame drifts, especially after a clamp.
        if (!restoreAnchor && pitch > 0) anchor = t.toDouble() / pitch
        super.onScrollChanged(l, t, oldl, oldt)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        pendingPosition?.let {
            anchor = it.toDouble()
            restoreAnchor = true
            pendingPosition = null
        }
        if (restoreAnchor) {
            scrollTo(0, (anchor * pitch).roundToInt())
            restoreAnchor = false
        }
    }

    // Scroll the add card with the apps so it never covers the third preview.
    private inner class Card(val pane: View) : View(context) {
        val add = isAddCard(pane)
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
        private var originX = 0f
        private var originY = 0f
        private var swiping = false
        private var tilting = false

        private fun pressPane() {
            if (context.getSharedPreferences("metro.v1", Context.MODE_PRIVATE)
                    .getBoolean("reduceMotion", false)) return
            tilting = true
            pane.pivotX = pane.width * .5f
            pane.pivotY = pane.height * .5f
            pane.cameraDistance = maxOf(pane.width, pane.height) * 5f
            val x = originX / width.coerceAtLeast(1) - .5f
            val y = originY / height.coerceAtLeast(1) - .5f
            pane.animate().rotationY(8f * x + 2f * outward).rotationX(-8f * y)
                .scaleX(.975f).scaleY(.975f).setDuration(85L).start()
        }

        private fun releasePane() {
            if (!tilting) return
            tilting = false
            pane.animate().rotationX(0f).rotationY(0f).scaleX(1f).scaleY(1f).setDuration(130L).start()
        }

        init {
            contentDescription = pane.contentDescription
            if (add) press { select(pane) } else {
                isFocusable = true
                setOnClickListener { select(pane) }
            }
            if (!add) setOnLongClickListener { menu(); true }
        }

        override fun onDraw(canvas: Canvas) {
            if (!add) return
            canvas.drawColor(0xff202527.toInt())
            val cx = width / 2f
            val cy = height / 2f
            val r = minOf(cx, cy, context.dp(30).toFloat()) * .5f
            ink.color = Color.WHITE
            ink.strokeWidth = context.dp(2).toFloat()
            canvas.drawLine(cx - r, cy, cx + r, cy, ink)
            canvas.drawLine(cx, cy - r, cx, cy + r, ink)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (add) return super.onTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                originX = event.x
                originY = event.y
                swiping = false
                pane.animate().cancel()
                pane.translationX = 0f
                pressPane()
            }
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL)
                releasePane()
            val distance = (event.x - originX) * outward
            if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                if (!swiping && distance > slop && distance > abs(event.y - originY) * 1.5f) {
                    releasePane()
                    swiping = true
                    parent.requestDisallowInterceptTouchEvent(true)
                    cancelLongPress()
                    isPressed = false
                }
                if (swiping) {
                    pane.translationX = outward * distance.coerceIn(0f, width.toFloat())
                    return true
                }
            }
            if (swiping && (event.actionMasked == MotionEvent.ACTION_UP ||
                    event.actionMasked == MotionEvent.ACTION_CANCEL)) {
                val close = event.actionMasked == MotionEvent.ACTION_UP && distance > width * .44f
                swiping = false
                isPressed = false
                val target = if (close) outward * width else 0f
                val still = context.getSharedPreferences("metro.v1", Context.MODE_PRIVATE)
                    .getBoolean("reduceMotion", false)
                pane.animate().translationX(target).setDuration(if (still) 0L else 115L).withEndAction {
                    pane.translationX = 0f
                    if (close && isAttachedToWindow) remove(pane)
                }.start()
                return true
            }
            return super.onTouchEvent(event)
        }
    }
}
