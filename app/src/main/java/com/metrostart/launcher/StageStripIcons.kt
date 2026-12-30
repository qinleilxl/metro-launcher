package com.metrostart.launcher

import android.content.Context
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import java.util.concurrent.ExecutorService
import kotlin.math.roundToInt

/** One scroller for both rows. Retain the actual visible icon views across folding
 * and searches. Neither the number of views nor requested bitmaps scales with the catalog. */
internal class StageStripIcons(
    context: Context, private val worker: ExecutorService, private val pick: (SplitApp) -> Unit
) : HorizontalScrollView(context) {
    private val grid = FrameLayout(context)
    private val visible = HashMap<SplitApp, Icon>()
    private var matches = emptyList<SplitApp>()
    private var spec = StageStripLayout.fit(1, 1, 0, 1f)
    private var order = StageStripRows(0, 1, 0, false)
    private var pending: Int? = null
    private var last = -1
    private val update = Runnable { populate() }

    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        addView(grid, LayoutParams(AUTO, FILL))
    }

    fun anchor(): Float {
        val x = pending ?: scrollX
        return order.index(x / spec.cell).coerceAtLeast(0) + x % spec.cell / spec.cell.toFloat()
    }

    fun show(items: List<SplitApp>, layout: StageStripLayout, expanded: Boolean, anchor: Float = anchor()) {
        if (matches === items && layout == spec && expanded == order.double) return
        val first = anchor.toInt()
        matches = items
        spec = layout
        order = StageStripRows(items.size, spec.columns, first, expanded)
        grid.minimumWidth = order.width * spec.cell
        val maxScroll = ((order.width - spec.columns) * spec.cell).coerceAtLeast(0)
        pending = ((order.startColumn + (anchor - first)) * spec.cell).roundToInt().coerceIn(0, maxScroll)
        last = -1
        populate()
        requestLayout()
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        pending?.let { scrollTo(it, 0) }
        pending = null
        populate()
    }

    override fun onScrollChanged(x: Int, y: Int, oldX: Int, oldY: Int) {
        super.onScrollChanged(x, y, oldX, oldY)
        if (pending == null && x / spec.cell != last) {
            removeCallbacks(update)
            postOnAnimation(update)
        }
    }

    private fun populate() {
        val first = ((pending ?: scrollX) / spec.cell).coerceAtLeast(0)
        if (last == first) return
        last = first
        val wanted = HashSet<SplitApp>()
        for (col in maxOf(0, first - 3)..minOf(order.width - 1, first + spec.columns + 3)) {
            for (row in 0 until order.rows) {
                val item = matches.getOrNull(order.index(col, row)) ?: continue
                wanted.add(item)
                val icon = visible.getOrPut(item) { Icon(item) }
                val params = icon.layoutParams as? FrameLayout.LayoutParams
                val x = col * spec.cell
                val y = row * spec.row
                if (params == null || params.leftMargin != x || params.topMargin != y ||
                    params.width != spec.cell || params.height != spec.row) {
                    val position = FrameLayout.LayoutParams(spec.cell, spec.row).apply {
                        leftMargin = x
                        topMargin = y
                    }
                    val size = minOf(context.dp(32), (spec.row * .73f).roundToInt(), spec.cell)
                    val dx = (spec.cell - size) / 2
                    val dy = (spec.row - size) / 2
                    icon.setPadding(dx, dy, spec.cell - size - dx, spec.row - size - dy)
                    if (params == null) grid.addView(icon, position) else icon.layoutParams = position
                }
            }
        }
        val iterator = visible.entries.iterator()
        while (iterator.hasNext()) {
            val (item, view) = iterator.next()
            if (item in wanted) continue
            view.wanted = false
            grid.removeView(view)
            iterator.remove()
        }
    }

    fun dispose() {
        removeCallbacks(update)
        visible.values.forEach { it.wanted = false }
        visible.clear()
    }

    private inner class Icon(item: SplitApp) : SplitIcon(context) {
        @Volatile var wanted = true
        init {
            scaleType = ScaleType.FIT_CENTER
            contentDescription = item.title
            tooltipText = item.title
            copy = item.copy
            press { if (wanted) pick(item) }
            if (!worker.isShutdown) worker.execute {
                if (!wanted) return@execute
                val image = item.loadIcon(context.resources)
                grid.post { if (wanted && parent === grid) setImageDrawable(image) }
            }
        }
    }
}
