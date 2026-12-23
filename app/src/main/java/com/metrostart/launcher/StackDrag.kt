package com.metrostart.launcher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Point
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.DragEvent
import android.view.View
import android.widget.TextView

/** One window-local drag session. Only a drop on another face changes the draft. */
internal class StackDrag(
    private val page: MetroPanel,
    private val hint: TextView,
    private val slots: List<String>,
    private val drop: (Int, Int) -> Unit
) : View.OnDragListener, Runnable {
    private val scroll = page.scroll
    private val cells = arrayOfNulls<View>(TileGrid.FACE_COUNT)
    private val rect = Rect()
    private val outline = GradientDrawable().apply { setColor(0x33ffffff) }
    private var source = -1
    private var target = -1
    private var normalHint: CharSequence = ""
    private var x = 0
    private var y = 0
    private var lastScroll = 0L

    init {
        scroll.setOnDragListener(this)
        scroll.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) = finish()
        })
    }

    fun bind(index: Int, cell: View, icon: View) {
        cells[index] = cell
        cell.setOnLongClickListener {
            if (slots[index].isBlank() || source >= 0) return@setOnLongClickListener false
            val side = page.a.dp(66)
            val color = (cell.background as ColorDrawable).color
            val shadow = object : View.DragShadowBuilder(icon) {
                override fun onProvideShadowMetrics(size: Point, touch: Point) {
                    size.set(side, side)
                    touch.set(side / 2, side - 1)
                }
                override fun onDrawShadow(canvas: Canvas) {
                    canvas.drawColor(color)
                    canvas.translate((side - icon.width) / 2f, (side - icon.height) / 2f)
                    icon.draw(canvas)
                }
            }
            // No ClipData or global flag: the app id never leaves this editor.
            if (!cell.startDragAndDrop(null, shadow, this, 0)) return@setOnLongClickListener false
            source = index
            normalHint = hint.text
            hint.text = tr("拖到另一面，松手换位")
            cell.alpha = .45f
            true
        }
    }

    private fun destination(): Int = cells.indexOfFirst { cell ->
        if (cell == null || cell === cells[source]) return@indexOfFirst false
        // Include both corner controls in the drop area, but not the gaps.
        val card = cell.parent as View
        card.getDrawingRect(rect)
        page.body.offsetDescendantRectToMyCoords(card, rect)
        rect.contains(x, y + scroll.scrollY)
    }

    private fun highlight(next: Int) {
        if (target == next) return
        cells.getOrNull(target)?.overlay?.remove(outline)
        target = next
        hint.text = when {
            next < 0 -> tr("拖到另一面，松手换位")
            slots[next].isNotBlank() -> tr("松手与{0}互换", slotNames[next])
            source == 0 && slots.count(String::isNotBlank) > 1 -> tr("移到{0}，另一面补到正面", slotNames[next])
            else -> tr("松手移到{0}", slotNames[next])
        }
        val cell = cells.getOrNull(next) ?: return
        val color = (cell.background as ColorDrawable).color
        outline.setStroke(page.a.dp(3), if (Color.luminance(color) > .34f) Color.BLACK else Color.WHITE)
        outline.setBounds(0, 0, cell.width, cell.height)
        cell.overlay.add(outline)
    }

    private fun edgeDistance(): Int {
        val edge = page.a.dp(44)
        return (y - scroll.height + edge).coerceAtLeast(0) - (edge - y).coerceAtLeast(0)
    }

    // Keep hit testing under a stationary finger. Scroll by elapsed time, not
    // by the number of drag events delivered on a high refresh rate display.
    override fun run() {
        val distance = edgeDistance()
        if (source < 0 || distance == 0 || !scroll.canScrollVertically(distance)) {
            lastScroll = 0L
            return
        }
        val now = SystemClock.uptimeMillis()
        val elapsed = (now - lastScroll).coerceIn(1, 40)
        lastScroll = now
        val step = (distance * elapsed / 100).toInt()
        scroll.scrollBy(0, if (step == 0) distance.compareTo(0) else step)
        highlight(destination())
        scroll.postOnAnimation(this)
    }

    private fun leaveTarget() {
        scroll.removeCallbacks(this)
        lastScroll = 0L
        highlight(-1)
    }

    private fun finish() {
        if (source < 0) return
        leaveTarget()
        cells[source]?.alpha = 1f
        source = -1
        hint.text = normalHint
    }

    override fun onDrag(v: View, event: DragEvent): Boolean {
        if (event.localState !== this) return false
        when (event.action) {
            DragEvent.ACTION_DRAG_LOCATION, DragEvent.ACTION_DROP -> {
                if (source < 0) return false
                x = event.x.toInt()
                y = event.y.toInt()
                if (event.action == DragEvent.ACTION_DROP) {
                    val from = source
                    val to = destination()
                    finish()
                    if (to < 0) return false
                    drop(from, to)
                } else {
                    highlight(destination())
                    if (lastScroll == 0L && edgeDistance() != 0) {
                        lastScroll = SystemClock.uptimeMillis()
                        scroll.postOnAnimation(this)
                    }
                }
            }
            DragEvent.ACTION_DRAG_EXITED -> leaveTarget()
            DragEvent.ACTION_DRAG_ENDED -> finish()
        }
        return true
    }
}
