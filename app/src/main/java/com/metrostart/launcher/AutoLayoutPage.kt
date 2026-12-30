package com.metrostart.launcher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import kotlin.math.roundToInt

private fun LayoutTemplate.title() = when (this) {
    LayoutTemplate.CLASSIC -> tr("经典中轴")
    LayoutTemplate.WEAVE -> tr("双列穿插")
    LayoutTemplate.STRIPE -> tr("横排速达")
    LayoutTemplate.ALTERNATING -> tr("左右交错")
    LayoutTemplate.COMPACT -> tr("紧凑方阵")
    LayoutTemplate.FOCUS -> tr("顶部八格")
}

// Use only package identity and badge counts. Never request notification
// access or expose a message in settings to decide which pins can be wide.
private fun HomeActivity.noticeTiles(tiles: List<Tile>): Set<String> {
    if (!previewsEnabled || !LiveFeed.connected) return emptySet()
    val blocked = hiddenPreviews
    val messaging = setOf("wechat", "qq", "mail", "gmail", "outlook", "googlemessages",
        "qqmail", "netmail", "whatsapp", "telegram", "signal", "lark", "dingtalk")
    return tiles.mapNotNullTo(HashSet()) { t ->
        if (!t.appTile) return@mapNotNullTo null
        val app = catalog.find(t.id) ?: return@mapNotNullTo null
        if (app.secondary || app.pkg.isBlank() || app.pkg in blocked) return@mapNotNullTo null
        t.id.takeIf { it == "sms" || it == "mail" ||
            IconLibrary.resolve(app.pkg, null, true)?.key in messaging || LiveFeed.badge(app.pkg).count > 0 }
    }
}

internal fun HomeActivity.autoLayout() {
    val original = board.tiles
    if (original.isEmpty()) return toast(tr("请先固定磁贴"))
    val grid = board.placement
    val notices = noticeTiles(original)
    val panel = MetroPanel(this, tr("自动布局"))
    panel.removeView(panel.scroll)
    val title = label(tr("布局模板"), 20, accentInk).apply { fitLine(12, 20) }
    val picker = row().apply {
        weight(title, FILL)
        addView(symbol(R.drawable.g_chev).apply { rotation = 90f; pad(5, 5) }, dp(26), dp(26))
    }
    val count = tr("预览 · {0} 块磁贴", original.size)
    val caption = label(count, 14, palette.muted).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL; fitLine(10, 14) }
    panel.addView(row().apply {
        weight(picker, FILL)
        addView(Space(context), dp(14), 1)
        weight(caption, FILL)
    }, FILL, dp(50))

    val scroll: ViewGroup = if (grid.horizontal) HorizontalScrollView(this) else ScrollView(this)
    val preview = LayoutPreview(this, grid, scroll)
    scroll.addView(preview, if (grid.horizontal) AUTO else FILL, if (grid.horizontal) FILL else AUTO)
    panel.addView(scroll, LinearLayout.LayoutParams(FILL, 0, 1f))
    fun action(text: String) = label(text, 17).apply {
        gravity = Gravity.CENTER
        pad(6, 0)
        fitLine(11, 17)
        setBackgroundColor(palette.field)
        isEnabled = false
    }
    val another = action(tr("换一换"))
    val apply = action(tr("应用布局"))
    panel.addView(row().apply {
        pad(0, 12)
        weight(another, dp(48))
        addView(Space(context), dp(8), 1)
        weight(apply, dp(48))
    }, FILL, AUTO)

    showPage(panel)
    io.execute {
        val plans = AutoLayout.proposals(original, grid, notices)
        val alternatives = AutoLayout.alternatives(plans, original)
        runOnUiThread {
            if (!panel.isAttachedToWindow || isDestroyed || isFinishing) return@runOnUiThread
            fun display(plan: LayoutPlan) {
                title.text = plan.template.title()
                picker.contentDescription = tr("布局模板") + " · " + title.text
                val changed = plan.tiles != original
                caption.text = if (changed) count else tr("当前布局已是此方案")
                val next = AutoLayout.next(alternatives, plan)
                another.isEnabled = next != null
                another.setTextColor(if (next == null) palette.muted else palette.foreground)
                another.press { if (next != null) display(next) }
                apply.isEnabled = changed
                apply.setBackgroundColor(if (changed) accent else palette.disabled)
                apply.setTextColor(if (changed) accentText else palette.muted)
                apply.press {
                    if (changed && panel.isAttachedToWindow) {
                        if (board.applyLayout(original, plan)) home()
                        else {
                            closePage()
                            toast(tr("桌面已更改，请重新预览"))
                        }
                    }
                }
                preview.show(plan.tiles)
            }
            picker.press {
                choose(tr("布局模板"), LayoutTemplate.entries.map { it.title() }) { index ->
                    display(plans.first { it.template.ordinal == index })
                }
            }
            display(plans.first())
        }
    }
}

/** A separate read-only viewport. Bind only visible rows plus a small buffer
 * so trying six layouts does not allocate six copies of a large app drawer. */
private class LayoutPreview(
    private val home: HomeActivity, private val grid: BoardGrid, private val scroll: ViewGroup
) : ViewGroup(home) {
    private var tiles = emptyList<Tile>()
    private var metrics = GridMetrics(1)
    private val faces = HashMap<Tile, View>()
    private val wall = if (home.wallVisible) home.pictures.get(home.prefs.getString("wall", "").orEmpty()) else null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = if (home.board.cutout == null) 184 else 200 }
    private val frame = RectF()
    private var lastOffset = 0
    private val offset get() = if (grid.horizontal) scroll.scrollX else scroll.scrollY

    init {
        scroll.setOnScrollChangeListener { _, _, _, _, _ ->
            if (kotlin.math.abs(lastOffset - offset) >= metrics.step) requestLayout()
            if (wall != null) invalidate()
        }
    }

    fun show(pins: List<Tile>) {
        scroll.scrollTo(0, 0)
        tiles = pins
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val cross = MeasureSpec.getSize(if (grid.horizontal) heightSpec else widthSpec)
        val viewport = MeasureSpec.getSize(if (grid.horizontal) widthSpec else heightSpec)
        val length = tiles.maxOfOrNull { if (grid.horizontal) it.x + it.cols else it.end } ?: 0
        val gap = (cross / (grid.lanes * 9f - 1)).roundToInt()
        // Fit a nearly complete board above the actions. Longer previews
        // stay readable and scroll in the same direction as the home screen.
        val fit = (viewport + gap) * grid.lanes / maxOf(length, 1) - gap
        val margin = if (fit in (cross * .84f).roundToInt() until cross) (cross - fit + 1) / 2 else 0
        metrics = GridMetrics(cross, grid.lanes, margin, gap)
        val extent = metrics.extent(0, length).coerceAtLeast(0)
        if (grid.horizontal) setMeasuredDimension(extent, cross) else setMeasuredDimension(cross, extent)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        lastOffset = offset
        val start = offset / metrics.step - 2
        val end = (offset + if (grid.horizontal) scroll.measuredWidth else scroll.measuredHeight) / metrics.step + 2
        val visible = tiles.filterTo(linkedSetOf()) {
            if (grid.horizontal) it.x + it.cols > start && it.x < end else it.end > start && it.y < end
        }
        val old = faces.iterator()
        while (old.hasNext()) {
            val (tile, view) = old.next()
            if (tile !in visible) {
                removeViewInLayout(view)
                old.remove()
            }
        }
        for (tile in visible) {
            val view = faces.getOrPut(tile) {
                makeFace(tile).also { addViewInLayout(it, -1, LayoutParams(AUTO, AUTO), true) }
            }
            val x = (tile.x * metrics.step).roundToInt() + if (grid.horizontal) 0 else metrics.margin
            val y = (tile.y * metrics.step).roundToInt() + if (grid.horizontal) metrics.margin else 0
            val w = metrics.extent(tile.x, tile.cols)
            val h = metrics.extent(tile.y, tile.rows)
            view.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
            view.layout(x, y, x + w, y + h)
        }
    }

    private fun makeFace(t: Tile): View = when {
        t.workspace != null -> StageFace(home, t)
        t.folder -> FolderFace(home, t)
        t.stack -> {
            val id = home.stackCubes[t.id]?.takeIf { it.layout == t.members }?.front ?: t.members.first()
            TileFace(home, Tile(id, t.size), previewOnly = true)
        }
        t.simple -> TileFace(home, t, previewOnly = true)
        else -> object : View(home) {
            init { contentDescription = tr("小组件") }
            override fun onDraw(canvas: Canvas) {
                val source = home.board.widgetPreview(t.id) ?: return
                if (source.width <= 0 || source.height <= 0) return
                canvas.save()
                canvas.scale(width.toFloat() / source.width, height.toFloat() / source.height)
                source.draw(canvas)
                canvas.restore()
            }
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (wall != null && !wall.isRecycled && scroll.width > 0 && scroll.height > 0) {
            val box = home.wallPosition.frame(wall.width, wall.height, scroll.width, scroll.height)
            frame.set(box.left, box.top, box.left + box.width, box.top + box.height)
            frame.offset(scroll.scrollX.toFloat(), scroll.scrollY.toFloat())
            if (home.board.cutout == null) canvas.drawBitmap(wall, null, frame, paint)
            else for (v in faces.values) {
                canvas.save()
                canvas.clipRect(v.left, v.top, v.right, v.bottom)
                canvas.drawColor(Color.BLACK)
                canvas.drawBitmap(wall, null, frame, paint)
                canvas.restore()
            }
        }
        super.dispatchDraw(canvas)
    }
}
