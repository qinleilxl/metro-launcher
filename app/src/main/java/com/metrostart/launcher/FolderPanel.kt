package com.metrostart.launcher

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Shared editing, motion and touch handling for full-page and inline folders. */
internal class FolderPanel(
    private val home: HomeActivity, initial: Tile, private val horizontal: Boolean,
    val page: FolderPage? = null
) : ViewGroup(home) {
    private val board get() = home.board
    private val density = resources.displayMetrics.density
    private fun dp(n: Int) = home.dp(n)
    var group = initial
        private set
    var expansion = 0f
    var anchor = 0f
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val line = Paint(Paint.ANTI_ALIAS_FLAG)
    private val marker = Path()
    private val clip = Rect()
    private val location = IntArray(2)
    private val boardLocation = IntArray(2)
    private val headerTop = dp(8)
    val headerHeight = if (page == null) headerTop + dp(54) else dp(9)
    val header = home.row()
    private val heading = home.label("", 25).apply { fitLine(14, if (page == null) 25 else 19) }
    private val cells = linkedMapOf<String, Cell>()
    private var selected: String? = null
    val editing get() = selected != null
    private var dragged: Cell? = null
    private var candidate = -1
    private var outside = false
    private var rawX = 0f
    private var rawY = 0f
    private var driftStart = 0L
    private var driftSecond = 0L
    private val undo = ArrayDeque<List<String>>()
    private var gap = 0
    private var side = 1
    private var columns = 1
    private var bodyLeft = 0
    private var pitch = 1f
    private val order get() = group.members
    private fun name(id: String) = home.faceStyle(id).title.ifBlank { home.memberName(id) }

    init {
        clipChildren = false
        setWillNotDraw(false)
        translationZ = dp(9).toFloat()
        if (page == null) addView(header)
        update(initial, true)
    }

    fun update(next: Tile, refresh: Boolean = false) {
        if (group == next && !refresh && cells.isNotEmpty()) return
        if (dragged != null) cancelDrag()
        if (group.members.toSet() != next.members.toSet()) undo.clear()
        group = next
        if (selected !in order) selected = null
        for (id in cells.keys.toList()) {
            if (refresh || id !in order) removeView(cells.remove(id))
        }
        for (id in order) cells.getOrPut(id) { Cell(id).also { addView(it, 0) } }
        controls()
        requestLayout()
    }

    private fun controls() {
        val id = selected
        header.removeAllViews()
        fun action(icon: Int, desc: String, click: () -> Unit): View {
            val view = home.symbol(icon, desc).apply { pad(11, 11); press(click) }
            header.addView(view, dp(44), dp(46))
            return view
        }
        val moving = dragged != null
        page?.dragTarget(group, moving, outside)
        with(home) {
            if (page != null && !editing) action(R.drawable.g_back, tr("返回")) { back() }
            heading.text = when {
                outside && page == null -> tr("松手移到开始屏幕")
                moving -> tr("拖动排序")
                id != null -> name(id)
                page != null -> tr("开始屏幕")
                else -> group.groupLabel
            }
            heading.setTextColor(if (editing || page != null) accentInk else palette.foreground)
            heading.contentDescription = if (editing || page != null) heading.text else tr("{0}，文件夹，{1} 个应用", group.groupLabel, order.size)
            heading.press { back() }
            header.weight(heading, dp(48))
            if (!moving && id != null) {
                if (undo.isNotEmpty()) action(R.drawable.g_reset, tr("撤销")) {
                    if (undo.isNotEmpty()) board.changeFolder(group, group.copy(members = undo.removeLast()))
                }
                action(R.drawable.g_settings, tr("自定义")) {
                    showPage(TileEditor(home, cells.getValue(id).face.tile, stackMember = true, useWallpaper = page == null))
                }
                action(R.drawable.g_pin, tr("移出文件夹")) { board.takeOut(group, id, true) }
                action(R.drawable.g_close, tr("取消固定")) {
                    choose(name(id), listOf(tr("移出文件夹"), tr("从开始屏幕取消固定"))) { which ->
                        board.takeOut(group, id, pin = which == 0)
                    }
                }
                header.addView(label(tr("完成"), 17, accentInk).apply {
                    gravity = Gravity.CENTER
                    fitLine(11, 17)
                    press { select(null) }
                }, dp(64), dp(46))
            } else if (!moving) {
                action(R.drawable.g_plus, tr("选择应用")) {
                    val snapshot = group
                    val draft = order.toMutableList()
                    pickMembers(draft, null) {
                        if (draft.size < 2) toast(tr("请至少选择两个应用"))
                        else board.changeFolder(snapshot, snapshot.copy(members = draft.toList()))
                    }
                }
                action(R.drawable.g_edit, tr("编辑文件夹")) { createGroup(false, group) }
                if (page == null) action(R.drawable.g_chev, tr("收起文件夹")) {
                    board.closeFolder()
                }.rotation = if (horizontal) 180f else -90f
            }
        }
        for ((key, cell) in cells) {
            val active = cell === dragged
            cell.translationZ = if (active) dp(6).toFloat() else 0f
            cell.alpha = if (active) .86f else if (editing && key != id) .65f else 1f
            cell.scaleX = if (active) 1.035f else if (editing && key != id) .966f else 1f
            cell.scaleY = cell.scaleX
        }
        requestLayout()
        invalidate()
    }

    private fun select(id: String?) {
        if (page == null) board.dismissTileMenu(fast = id != null)
        if (id != null && !editing) {
            driftStart = SystemClock.uptimeMillis()
            driftSecond = if (!home.reducedMotion() && home.prefs.getBoolean("editShake", true))
                home.liveMotionDuration(1000) else 0
        }
        selected = id
        controls()
        home.syncPreviewTargets()
    }

    fun back() {
        when {
            dragged != null -> cancelDrag()
            editing -> select(null)
            else -> board.closeFolder()
        }
    }

    fun motionHeader() = listOfNotNull(header, page?.titleBar)
    fun faces() = cells.values.map { it.face }
    fun invalidateCells() = cells.values.forEach { it.invalidate() }
    fun motionTiles() = order.mapIndexedNotNull { i, id ->
        val cell = cells.getValue(id)
        if (!cell.getLocalVisibleRect(clip)) null else
            TileMotion.Target(cell, TileWave.Cell(i % columns, i / columns), id)
    }

    // Inline icons share the exact step of a 1×1 board tile. On a landscape
    // tablet reserve enough columns for the title and all editing actions.
    fun measurePanel(cross: Int, spacing: Int, step: Float) {
        gap = spacing
        pitch = step
        bodyLeft = if (horizontal) dp(12) else 0
        val usable = (cross - if (horizontal) headerHeight + dp(12) else 0).coerceAtLeast(1)
        val available = (usable + gap) / step
        val lanes = if (horizontal) available.toInt() else available.roundToInt()
        val minColumns = kotlin.math.ceil(dp(306) / step).toInt()
        val grid = FolderCells(order.size, lanes, horizontal, minColumns)
        columns = grid.columns
        val w = if (horizontal) (columns * pitch).roundToInt() - gap + bodyLeft * 2 else cross
        // Make room when the folder opens so a hold never moves the source
        // under the finger, even for a single row at the bottom of Start.
        val body = (grid.rows * pitch).roundToInt() - gap + dp(12)
        val h = if (horizontal) cross else headerHeight + maxOf(body, dp(TileWindowRing.FOLDER_BODY_DP))
        measure(spec(w), spec(h))
    }

    private fun spec(n: Int) = MeasureSpec.makeMeasureSpec(max(1, n), MeasureSpec.EXACTLY)
    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        if (page == null) {
            setMeasuredDimension(width, MeasureSpec.getSize(h))
            val headerWidth = if (horizontal) min(width, board.width - dp(36)) else width
            header.measure(spec(headerWidth - bodyLeft * 2), spec(headerHeight - headerTop))
        } else {
            // ScrollView clips the panel at its bounds, including selection strokes.
            bodyLeft = dp(4)
            gap = dp(7)
            val cols = if (home.boardFormat.tablet) max(3, (width.toFloat() / dp(128)).roundToInt()) else 3
            val grid = FolderCells(order.size, cols)
            columns = grid.columns
            pitch = (width - 2 * bodyLeft + gap).toFloat() / columns
            setMeasuredDimension(width, headerHeight + (grid.rows * pitch).roundToInt() - gap + dp(22))
        }
        side = max(1, pitch.roundToInt() - gap)
        cells.values.forEach { it.measure(spec(side), spec(side)) }
    }

    private fun cellX(index: Int) = bodyLeft + (index % columns * pitch).roundToInt()
    private fun cellY(index: Int) = headerHeight + (index / columns * pitch).roundToInt()
    private fun View.place(x: Int, y: Int) = layout(x, y, x + measuredWidth, y + measuredHeight)

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        if (page == null) header.place(bodyLeft, headerTop)
        order.forEachIndexed { i, id -> cells.getValue(id).place(cellX(i), cellY(i)) }
    }

    fun reveal(extent: Int) {
        if (expansion >= 1f) {
            if (clipBounds != null) clipBounds = null
        } else {
            clip.set(0, 0, if (horizontal) extent else width, if (horizontal) height else extent)
            clipBounds = clip
        }
    }

    private fun drawBand(canvas: Canvas) {
        line.color = home.accent
        line.style = Paint.Style.FILL
        val ridge = dp(7).toFloat()
        val stroke = max(1f, density * 1.4f)
        canvas.save()
        if (horizontal) { canvas.rotate(90f); canvas.scale(1f, -1f) }
        val span = if (horizontal) height.toFloat() else width.toFloat()
        val depth = if (horizontal) width.toFloat() else height.toFloat()
        canvas.drawRect(0f, ridge, span, ridge + stroke, line)
        marker.rewind()
        marker.moveTo(anchor - ridge, ridge)
        marker.lineTo(anchor, 0f)
        marker.lineTo(anchor + ridge, ridge)
        marker.close()
        canvas.drawPath(marker, line)
        canvas.drawRect(0f, depth - stroke, span, depth, line)
        canvas.restore()
    }

    override fun onDraw(canvas: Canvas) {
        if (page == null) drawBand(canvas)
        if (!editing) return
        val i = if (candidate >= 0) candidate else order.indexOf(selected)
        if (i < 0 || outside) return
        line.style = Paint.Style.STROKE
        line.strokeWidth = 2f * density
        line.color = if (dragged == null) home.palette.foreground else home.accent
        val x = cellX(i).toFloat()
        val y = cellY(i).toFloat()
        val pad = min(1.6f * density, gap * .25f)
        canvas.drawRect(x - pad, y - pad, x + side + pad, y + side + pad, line)
    }

    private var driftTime = 0.0
    override fun dispatchDraw(canvas: Canvas) {
        val animate = editing && driftSecond > 0 && hasWindowFocus() && isShown
        driftTime = if (animate) (SystemClock.uptimeMillis() - driftStart) / driftSecond.toDouble() else 0.0
        super.dispatchDraw(canvas)
        if (animate) postInvalidateOnAnimation()
    }

    override fun drawChild(canvas: Canvas, child: View, time: Long): Boolean {
        if (driftTime == 0.0 || child !is Cell || child.idKey == selected)
            return super.drawChild(canvas, child, time)
        canvas.save()
        canvas.translate(child.drift.x(driftTime) * density, child.drift.y(driftTime) * density)
        val result = super.drawChild(canvas, child, time)
        canvas.restore()
        return result
    }

    private fun preview(to: Int) {
        if (candidate == to) return
        candidate = to
        val id = dragged?.idKey ?: return
        val arranged = group.reorderMember(id, to)
        arranged.members.forEachIndexed { i, key ->
            val cell = cells.getValue(key)
            if (key != id) cell.moveTo((cellX(i) - cell.left).toFloat(), (cellY(i) - cell.top).toFloat())
        }
        invalidate()
    }

    private var lastTick = 0L
    private val edgeScroll = object : Runnable {
        override fun run() {
            if (dragged == null) return
            val viewport = page?.scroll ?: board
            viewport.getLocationOnScreen(boardLocation)
            val along = if (horizontal) rawX - boardLocation[0] else rawY - boardLocation[1]
            val span = if (horizontal) viewport.width else viewport.height
            val zone = dp(44)
            val now = SystemClock.uptimeMillis()
            val delta = ((now - lastTick).coerceIn(1, 40) * .42f * density).roundToInt()
            lastTick = now
            val before = page?.scroll?.scrollY ?: board.offset
            val scrollBy = when (along) {
                in 0f..zone.toFloat() -> -delta
                in (span - zone).toFloat()..span.toFloat() -> delta
                else -> 0
            }
            if (scrollBy != 0) {
                if (page != null) page.scroll.scrollBy(0, scrollBy) else board.folderScrollBy(scrollBy)
                if (before != (page?.scroll?.scrollY ?: board.offset)) move(rawX, rawY)
            }
            postOnAnimation(this)
        }
    }

    private fun move(x: Float, y: Float) {
        val cell = dragged ?: return
        rawX = x
        rawY = y
        getLocationOnScreen(location)
        val px = x - location[0]
        val py = y - location[1]
        cell.translationX = px - cell.grabX - cell.left
        cell.translationY = py - cell.grabY - cell.top
        val out = when {
            page != null -> py - page.scroll.scrollY < -dp(8)
            horizontal -> px < 0 || px > width || py < headerHeight - dp(8)
            else -> py < headerHeight - dp(8) || py > height + dp(8)
        }
        if (outside != out) {
            outside = out
            controls()
        }
        val col = ((px - bodyLeft + gap * .5f) / pitch).toInt().coerceIn(0, columns - 1)
        val row = ((py - headerHeight + gap * .5f) / pitch).toInt().coerceAtLeast(0)
        preview(if (outside) -1 else (row * columns + col).coerceAtMost(order.lastIndex))
    }

    fun cancelDrag() {
        if (dragged != null) drop(false)
    }

    private fun drop(accept: Boolean) {
        val cell = dragged ?: return
        removeCallbacks(edgeScroll)
        val to = candidate
        val pullOut = outside && accept
        dragged = null
        outside = false
        candidate = -1
        parent?.requestDisallowInterceptTouchEvent(false)
        if (pullOut) {
            board.takeOut(group, cell.idKey, true, rawX, rawY)
            return
        }
        val next = if (accept) group.reorderMember(cell.idKey, to) else group
        if (next != group) {
            undo.addLast(order)
            if (undo.size > 60) undo.removeFirst()
            // Carry the dragged tile's visual origin across the committed relayout.
            val dx = cell.x - cellX(to)
            val dy = cell.y - cellY(to)
            for (other in cells.values) {
                other.animate().cancel()
                other.translationX = 0f
                other.translationY = 0f
            }
            cell.translationX = dx
            cell.translationY = dy
            board.changeFolder(group, next)
        } else controls()
        for (other in cells.values) other.moveTo(0f, 0f)
    }

    override fun onWindowFocusChanged(focus: Boolean) {
        if (!focus) cancelDrag()
        super.onWindowFocusChanged(focus)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(edgeScroll)
        super.onDetachedFromWindow()
    }

    private inner class Cell(val idKey: String) : FrameLayout(home) {
        val face = TileFace(home, Tile(idKey, if (page == null) "s" else "m"), useWallpaper = page == null)
        val drift by lazy(LazyThreadSafetyMode.NONE) { TileDrift(idKey) }
        private val sink = EditPress()
        private val tilt = TileTilt()
        private val transform = Matrix()
        private var tilted = false
        private var startX = 0f
        private var startY = 0f
        private var tracking = false
        private val held get() = hold.held
        private var pressMode = TilePress.NORMAL
        private var initialScroll = 0
        private val scrollOffset get() = page?.scroll?.scrollY ?: board.offset
        var grabX = 0f
        var grabY = 0f
        private val hold = TileHold(this, valid = { afterPreview ->
            tracking && dragged == null && initialScroll == scrollOffset &&
                pressMode == TilePress.begin(editing, selected == idKey) &&
                (!afterPreview || board.hasTileMenu(this))
        }) {
            tilted = false
            page == null && !editing && board.showTileMenu(this, idKey)
        }

        init {
            isFocusable = true
            contentDescription = name(idKey)
            addView(face, LayoutParams(FILL, FILL))
            setOnClickListener {
                when {
                    editing && (page == null || selected == idKey) -> select(null)
                    editing -> select(idKey)
                    else -> home.open(idKey, fromTile = true)
                }
            }
            setOnLongClickListener {
                tilted = false
                select(idKey)
                true
            }
        }

        fun moveTo(x: Float, y: Float) {
            animate().cancel()
            if (home.reducedMotion()) {
                translationX = x
                translationY = y
            } else animate().translationX(x).translationY(y)
                .setDuration(home.liveMotionDuration(155L, valueAnimator = true)).start()
        }

        override fun onInterceptTouchEvent(event: MotionEvent) = editing

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (dragged != null) return false
                    tracking = true
                    hold.cancel()
                    startX = event.rawX
                    startY = event.rawY
                    grabX = event.x
                    grabY = event.y
                    initialScroll = scrollOffset
                    pressMode = TilePress.begin(editing, selected == idKey)
                    if (pressMode.capturesDown) parent.requestDisallowInterceptTouchEvent(true)
                    val delay = pressMode.delay(TilePress.firstDelay(ViewConfiguration.getLongPressTimeout()))
                    handler.postAtTime(hold, event.downTime + delay)
                    if (!editing && !home.reducedMotion()) {
                        sink.begin(event.downTime, delay)
                        tilted = home.prefs.getBoolean("pressTilt", true)
                        if (tilted) tilt.touch(grabX, grabY, width, height)
                        invalidate()
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!tracking) return true
                    val moved = max(abs(event.rawX - startX), abs(event.rawY - startY)) > slop
                    if (moved && dragged == null) {
                        removeCallbacks(hold)
                        if (!pressMode.canDrag(held) || selected != idKey) {
                            if (held && page == null) board.dismissPreview()
                            clearTouch()
                            return true
                        }
                        sink.release(SystemClock.uptimeMillis(), home.liveMotionDuration(140))
                        animate().cancel()
                        dragged = this
                        if (page == null) board.dismissTileMenu(fast = true)
                        controls()
                        lastTick = SystemClock.uptimeMillis()
                        postOnAnimation(edgeScroll)
                    }
                    if (dragged === this) move(event.rawX, event.rawY)
                }
                MotionEvent.ACTION_UP -> {
                    if (!tracking) return true
                    val tap = pressMode.canTap(held, exitOnNeighbour = page == null) && dragged == null &&
                        pressMode == TilePress.begin(editing, selected == idKey) &&
                        max(abs(event.rawX - startX), abs(event.rawY - startY)) <= slop
                    if (dragged === this) {
                        move(event.rawX, event.rawY)
                        drop(true)
                    }
                    clearTouch(lift = true)
                    if (tap) performClick()
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                    if (held && page == null) board.dismissPreview()
                    cancelDrag()
                    clearTouch()
                }
            }
            return true
        }

        private fun clearTouch(lift: Boolean = false) {
            hold.cancel()
            tracking = false
            tilted = false
            if (lift && sink.active) sink.release(SystemClock.uptimeMillis(), home.liveMotionDuration(175))
            else sink.cancel()
            parent?.requestDisallowInterceptTouchEvent(false)
            invalidate()
        }

        override fun onWindowFocusChanged(focus: Boolean) {
            if (!focus) clearTouch()
            super.onWindowFocusChanged(focus)
        }

        override fun onDetachedFromWindow() {
            clearTouch()
            if (board.hasTileMenu(this)) board.dismissTileMenu(fast = true)
            super.onDetachedFromWindow()
        }

        override fun dispatchDraw(canvas: Canvas) {
            val now = SystemClock.uptimeMillis()
            val depth = sink.depth(now)
            val transformed = depth > 0f || tilted
            if (transformed) {
                canvas.save()
                canvas.translate(width * .5f, height * .5f)
                if (tilted) {
                    tilt.project(width, height, 1f - depth)
                    transform.setValues(tilt.matrix)
                    canvas.concat(transform)
                }
                canvas.scale(1f - .1f * depth, 1f - .1f * depth)
                canvas.translate(-width * .5f, -height * .5f)
            }
            if (page == null) board.paintCutout(canvas, this, this@FolderPanel)
            super.dispatchDraw(canvas)
            if (transformed) canvas.restore()
            if (sink.changing(now)) postInvalidateOnAnimation()
        }
    }
}
