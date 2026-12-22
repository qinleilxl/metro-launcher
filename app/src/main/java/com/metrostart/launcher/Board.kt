package com.metrostart.launcher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.Animation
import android.view.animation.DecelerateInterpolator
import android.view.animation.ScaleAnimation
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val STACK_READY_MS = 150L
private const val STACK_EDIT_MS = 500L

/** The short axis has fixed lanes. The long axis grows with the pinned tiles. */
class Board(context: HomeActivity) : FrameLayout(context) {
    private val home = context
    private val palette = context.palette
    private val format = home.boardFormat
    private val horizontal = format.horizontal
    internal val placement = BoardGrid(format.lanes, horizontal)
    internal fun metrics() = format.metrics(width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels,
        height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels, density)
    var face: (Tile) -> View = { View(context) }
    var onOpen: (Tile, View) -> Unit = { _, _ -> }
    var onConfigure: (Tile) -> Unit = {}
    var onRemoveFace: (Tile, String) -> Unit = { _, _ -> }
    internal var rules = TileRules { it }
    internal var canGroup: (String) -> Boolean = { Tile(it).appTile }
    internal fun owner(id: String) = rules.owner(tiles, id)
    // Sample the same part of the wallpaper as the pinned face. New tiles and alternative
    // preview sizes don't have a position on the board yet, so show a centered crop.
    internal fun drawWallpaperPreview(canvas: Canvas, tile: Tile, w: Int, h: Int) {
        val image = cutout ?: home.pictures.get("localWall") ?: return
        val anchor = owner(tile.id)?.takeIf { !it.folder && it.size == tile.size }?.let { holders[it.id] }
            ?.takeIf { it.width > 0 && it.height > 0 && it.left >= scroll.scrollX && it.right <= scroll.scrollX + width &&
                it.top >= scroll.scrollY && it.bottom <= scroll.scrollY + height }
        canvas.save()
        if (anchor != null) {
            canvas.scale(w.toFloat()/anchor.width, h.toFloat()/anchor.height)
            if (cutout != null) {
                anchor.drawCutout(canvas)
                canvas.restore()
                return
            }
            canvas.translate((scroll.scrollX-anchor.left).toFloat(), (scroll.scrollY-anchor.top).toFloat())
        }
        val box = ImageCrop().frame(image.width, image.height,
            if (anchor == null) w else width, if (anchor == null) h else height)
        canvas.drawColor(if (cutout == null) palette.background else Color.BLACK)
        canvas.drawBitmap(image, null, RectF(box.left, box.top, box.left + box.width, box.top + box.height),
            Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = if (cutout == null) 184 else 200 })
        canvas.restore()
    }
    private fun configurable(tile: Tile) = tile.id.isNotBlank()
    var onApps: () -> Unit = {}
    var onSettings: () -> Unit = {}
    var onEdit: (Boolean) -> Unit = {}
    var onSave: (List<Tile>) -> Unit = {}
    var accent = Color.rgb(0, 152, 223)
        set(value) { field = value; updateControls(); grid.invalidate() }
    var cutout: android.graphics.Bitmap? = null
        set(value) {
            field = value
            holders.values.forEach { it.invalidate() }
        }
    var tiles: List<Tile> = emptyList()
        private set
    var editing = false
        private set

    private val density = resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).roundToInt()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val easing = DecelerateInterpolator(1.9f)
    private val previous = ArrayDeque<List<Tile>>()
    private val future = ArrayDeque<List<Tile>>()
    private val holders = HashMap<String, Holder>()
    private var selected: String? = null
    private var drag: Drag? = null
    private var sizing: Drag? = null
    private val visibleLayout get() = sizing?.layout ?: tiles
    private var waitingRefresh = false
    private val scroll: FrameLayout = (if (horizontal) HorizontalScrollView(context) else ScrollView(context)).apply {
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        clipToPadding = false
    }
    internal val offset get() = if (horizontal) scroll.scrollX else scroll.scrollY
    internal fun atDrawerEdge() = !horizontal || !scroll.canScrollHorizontally(1)
    private val viewport get() = if (horizontal) scroll.width else scroll.height
    private fun inView(v: View) = if (horizontal) v.right > offset && v.left < offset + viewport
        else v.bottom > offset && v.top < offset + viewport
    private fun scrollToOffset(value: Int, smooth: Boolean = false) {
        if (!smooth) scroll.scrollTo(if (horizontal) value else 0, if (horizontal) 0 else value)
        else if (scroll is HorizontalScrollView) scroll.smoothScrollTo(value, 0)
        else (scroll as ScrollView).smoothScrollTo(0, value)
    }
    private var initialOffset = 0
    internal fun restoreOffset(value: Int) {
        if (isLaidOut) scrollToOffset(value) else initialOffset = value
    }

    // Restore before the first draw and before the return wave picks visible tiles.
    // ScrollView clamps the offset if a changed layout is shorter.
    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (initialOffset > 0 && viewport > 0) {
            scrollToOffset(initialOffset)
            initialOffset = 0
        }
    }

    internal class Session(val horizontal: Boolean, val lanes: Int, val offset: Int,
                           val undo: List<List<Tile>>, val redo: List<List<Tile>>)
    internal fun session() = Session(horizontal, format.lanes, offset, previous.toList(), future.toList())
    internal fun restore(session: Session) {
        previous.addAll(session.undo)
        future.addAll(session.redo)
        restoreOffset(session.offset)
    }
    private val tools = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        setBackgroundColor(palette.panel)
        visibility = GONE
    }
    private fun tool(name: String, symbol: String, action: () -> Unit): LinearLayout {
        val box = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            contentDescription = name
            isFocusable = true
            setOnClickListener { action() }
            addView(Symbol(symbol), LinearLayout.LayoutParams(dp(20), dp(20)))
            addView(TextView(context).apply {
                text = name
                textSize = 15f
                setTextColor(if (symbol == "done") home.accentText else palette.foreground)
                setPadding(dp(5), 0, 0, 0)
                isSingleLine = true
            })
        }
        tools.addView(box, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        return box
    }
    private val undo = tool("撤销", "undo") { history(previous, future) }
    private val redo = tool("重做", "redo") { history(future, previous) }
    private val tidy = tool("整理", "tidy") {
        commit(placement.normalize(tiles, compact = true))
        scrollToOffset(0, smooth = true)
    }
    private val configure = tool("设置", "settings") {
        val tile = tiles.find { it.id == selected } ?: return@tool
        if (!configurable(tile)) return@tool
        finishEdit()
        onConfigure(tile)
    }
    private val done = tool("完成", "done") { finishEdit() }
    private val grid = Grid()

    init {
        layoutDirection = LAYOUT_DIRECTION_LTR
        scroll.setOnScrollChangeListener { _, _, _, _, _ ->
            if (editing) grid.invalidate()
            if (home.wallVisible) holders.values.forEach {
                if (inView(it)) {
                    if (cutout != null) it.invalidate()
                    val child = it.getChildAt(0)
                    val face = if (child is StackFace) child.current else child as? TileFace
                    if (face?.key == "people") face.invalidate()
                }
            }
        }
        scroll.addView(grid, if (horizontal) LayoutParams(AUTO, FILL) else LayoutParams(FILL, AUTO))
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        if (horizontal) grid.attachFooter()
        addView(tools, LayoutParams(LayoutParams.MATCH_PARENT, dp(54), Gravity.BOTTOM))
        updateControls()
    }

    fun load(items: List<Tile>) {
        stopDrag(false)
        if (editing) finishEdit()
        previous.clear()
        future.clear()
        val original = placement.normalize(items)
        tiles = rules.unique(original, grid = placement)
        syncTiles(refresh = true)
        if (tiles != original) onSave(tiles)
    }

    fun refreshFaces() {
        if (editing) { waitingRefresh = true; return }
        // At cold start the catalog arrives asynchronously. Resolve aliases again
        // when applications are scanned or a shortcut is rebound.
        val clean = rules.unique(tiles, grid = placement)
        if (tiles != clean) {
            tiles = clean
            onSave(tiles)
        }
        syncTiles(refresh = true)
    }

    fun tileViews(): List<View> = tiles.mapNotNull { holders[it.id] }

    internal fun motionTiles(): List<TileMotion.Target> {
        return tiles.mapNotNull { tile ->
            val view = holders[tile.id] ?: return@mapNotNull null
            if (!inView(view) || view.width <= 0) return@mapNotNull null
            val key = (view.getChildAt(0) as? StackFace)?.key ?: tile.id
            TileMotion.Target(view, TileWave.Cell(tile.x, tile.y, tile.cols, tile.rows), key)
        }
    }

    internal fun motionFooter(): List<View> = grid.footer()

    fun pin(id: String, size: String = "m") {
        if (id.isBlank()) return
        val existing = owner(id)
        if (existing == null) commit(placement.normalize(tiles + Tile(id, size)))
        // A provider may require a tap to complete setup. Never consume that
        // first tap just to leave the editor after adding an Android widget.
        if (id.startsWith("widget:")) {
            finishEdit()
            revealSelection(id)
            return
        }
        edit(existing?.id ?: id)
        revealSelection()
    }

    internal fun fitWidget(tile: Tile, size: String) {
        if (!tile.id.startsWith("widget:") || tile !in tiles) return
        commit(placement.place(tiles, tile.copy(size = size)))
        revealSelection(tile.id)
    }

    /** All additions form a single undo step. Already occupied coordinates are preserved. */
    fun pinAll(ids: List<String>): Int {
        val newTiles = rules.additions(tiles, ids).map { Tile(it) }
        if (newTiles.isEmpty()) return 0
        commit(placement.normalize(tiles + newTiles))
        edit(newTiles.first().id)
        revealSelection()
        return newTiles.size
    }

    fun putGroup(original: Tile?, group: Tile) {
        if (original != null && original !in tiles) return
        if (group.members.any { it.isNotBlank() && !canGroup(it) && it !in original?.members.orEmpty() }) return
        val next = rules.unique(tiles.filterNot { it == original } + group, group.id, placement)
        commit(placement.normalize(next))
        edit(group.id)
        revealSelection()
    }

    fun splitGroup(group: Tile) {
        commit(placement.split(tiles, group))
        edit(group.members.firstOrNull())
        revealSelection()
    }

    fun unpin(id: String) {
        if (drag != null) stopDrag(false)
        if (selected == id) selected = null
        commit(tiles.filterNot { it.id == id })
    }

    fun top() { scroll.scrollTo(0, 0) }

    private var shake = false
    fun edit(id: String? = null) {
        shake = home.prefs.getBoolean("editShake",true) && !home.reducedMotion()
        val entering = !editing
        editing = true
        selected = id?.takeIf { holders.containsKey(it) }
        updateControls()
        grid.requestLayout()
        if (entering) onEdit(true)
    }

    fun finishEdit() {
        if (!editing) return
        stopDrag(false)
        editing = false
        selected = null
        if (waitingRefresh) {
            waitingRefresh = false
            refreshFaces()
        } else updateControls()
        grid.requestLayout()
        onEdit(false)
    }

    private fun history(from: ArrayDeque<List<Tile>>, to: ArrayDeque<List<Tile>>) {
        if (from.isEmpty() || drag != null || sizing != null) return
        val before = tiles
        to.addLast(before)
        val next = from.removeLast()
        selected = (next.firstOrNull { !holders.containsKey(it.id) }
            ?: next.firstOrNull { it.id == selected }
            ?: next.firstOrNull { !before.contains(it) })?.id
        commit(next, remember = false)
        revealSelection()
    }

    private fun commit(snapshot: List<Tile>, remember: Boolean = true) {
        val next = rules.unique(snapshot, grid = placement)
        if (tiles == next) return
        if (remember) {
            previous.addLast(tiles)
            if (previous.size > 60) previous.removeFirst()
            future.clear()
        }
        tiles = next
        syncTiles(animate = true)
        onSave(tiles)
    }

    private fun sizePicker() {
        val tile = tiles.find { it.id == selected } ?: return
        val options = listOf(1 to 1, 2 to 2, 4 to 2, 4 to 4)
        val labels = arrayOf("小   1 × 1", "中   2 × 2", "宽   4 × 2", "大   4 × 4")
        android.app.AlertDialog.Builder(context)
            .setTitle("磁贴大小 · 拖动手柄可自定")
            .setItems(labels) { _, i ->
                if (!editing || selected != tile.id || tile !in tiles) return@setItems
                val (w,h) = options[i]
                commit(placement.place(tiles, placement.resize(tile, w, h, anchor = false)))
                revealSelection()
            }.setNegativeButton("取消", null).show()
    }

    private fun sizeTouch(view: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val tile = tiles.find { it.id == selected } ?: return false
                if (!editing || drag != null || sizing != null) return false
                view.parent.requestDisallowInterceptTouchEvent(true)
                view.isPressed = true
                sizing = Drag(tile, event.rawX, event.rawY, offset)
            }
            MotionEvent.ACTION_MOVE -> updateSize(event.rawX, event.rawY)
            MotionEvent.ACTION_UP -> {
                updateSize(event.rawX, event.rawY)
                val tap = sizing?.moved == false
                stopSize(true)
                if (tap) view.performClick()
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> stopSize(false)
        }
        return true
    }

    private fun updateSize(x: Float, y: Float) {
        val d = sizing ?: return
        d.x = x
        d.y = y
        val dx = x - d.startX + if (horizontal) offset - d.initialScroll else 0
        val dy = y - d.startY + if (horizontal) 0 else offset - d.initialScroll
        if (!d.moved) {
            if (max(abs(dx), abs(dy)) <= slop) return
            d.moved = true
            updateControls()
            postOnAnimation(autoScroll)
        }
        val newTile = placement.resize(d.source,
            d.source.cols + (dx / grid.step).roundToInt(),
            d.source.rows + (dy / grid.step).roundToInt())
        if (newTile == d.target) return
        // Always reflow from the snapshot at touch-down, never from the last preview.
        d.target = newTile
        d.layout = if (newTile == d.source) tiles else placement.place(tiles, newTile)
        syncTiles(animate = true)
    }

    private fun stopSize(accept: Boolean) {
        val d = sizing ?: return
        sizing = null
        removeCallbacks(autoScroll)
        grid.releaseSizeHandle()
        if (!d.moved) return
        val next = if (accept) d.layout else null
        if (next != null && tiles != next) commit(next)
        else syncTiles(animate = true)
        if (!accept) scrollToOffset(d.initialScroll)
        else revealSelection()
    }

    private fun revealSelection(widgetId: String? = null) {
        grid.post {
            val t = tiles.find { it.id == (widgetId ?: selected) } ?: return@post
            val start = (if (horizontal) grid.col(t.x) else grid.row(t.y)) - dp(12)
            val end = (if (horizontal) grid.col(t.x + t.cols) else grid.row(t.end)) + dp(10)
            val limit = viewport - if (editing && !horizontal) tools.height else 0
            when {
                start < offset -> scrollToOffset(max(0, start), smooth = true)
                end > offset + limit -> scrollToOffset(end - limit, smooth = true)
            }
        }
    }

    private fun updateControls() {
        tools.visibility = if (editing && drag == null && sizing?.moved != true) VISIBLE else GONE
        for ((button, enabled) in listOf(undo to previous.isNotEmpty(), redo to future.isNotEmpty(), tidy to tiles.isNotEmpty())) {
            button.isEnabled = enabled
            button.alpha = if (enabled) 1f else .36f
        }
        configure.visibility = if (selected?.let { holders[it]?.tile }?.let(::configurable) == true) VISIBLE else GONE
        done.setBackgroundColor(accent)
        (done.getChildAt(1) as TextView).setTextColor(home.accentText)
        done.getChildAt(0).invalidate()
        grid.updateControls()
        for (holder in holders.values) {
            val chosen = holder.tile.id == selected
            val moving = drag?.source?.id == holder.tile.id
            holder.alpha = when {
                moving -> .84f
                !editing || chosen -> 1f
                else -> .58f
            }
            val size = when {
                moving -> 1.03f
                !editing -> 1f
                chosen -> .98f
                else -> .965f
            }
            holder.scaleX = size
            holder.scaleY = size
            holder.invalidate()
            holder.translationZ = if (chosen) dp(4).toFloat() else 0f
        }
        grid.invalidate()
    }

    private fun syncTiles(refresh: Boolean = false, animate: Boolean = false) {
        val shown = visibleLayout
        val wanted = shown.mapTo(HashSet()) { it.id }
        for (id in holders.keys.toList()) {
            if (id !in wanted) grid.removeView(holders.remove(id))
        }
        for (item in shown) {
            val holder = holders.getOrPut(item.id) {
                Holder(item).also { grid.addView(it) }
            }
            val replace = refresh || holder.tile.size != item.size || holder.childCount == 0 ||
                holder.tile.members != item.members || holder.tile.title != item.title
            holder.tile = item
            if (replace) {
                val content = face(item)
                val widget = item.id.startsWith("widget:")
                holder.contentDescription = content.contentDescription ?: item.id
                if (holder.getChildAt(0) !== content) {
                    holder.removeAllViews()
                    (content.parent as? ViewGroup)?.removeView(content)
                    holder.addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                    if (content is StackFace) content.drawCutout = holder::drawCutout
                }
                holder.descendantFocusability = if (widget) FOCUS_AFTER_DESCENDANTS else FOCUS_BLOCK_DESCENDANTS
                content.importantForAccessibility = if (widget) IMPORTANT_FOR_ACCESSIBILITY_AUTO
                    else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
        }
        grid.animateChanges = animate
        updateControls()
        grid.requestLayout()
    }

    private inner class Holder(var tile: Tile) : FrameLayout(context) {
        private val widget = tile.id.startsWith("widget:")
        private var downX = 0f
        private var downY = 0f
        private val wallPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 200 }
        private val bounds = RectF()
        fun drawCutout(canvas: Canvas) {
            // Each tile clips the same center-cropped image in viewport coordinates.
            val image = cutout
            if (image != null && !image.isRecycled) {
                val vw = this@Board.width.toFloat()
                val vh = this@Board.height.toFloat()
                val scale = max(vw / image.width, vh / image.height)
                val w = image.width * scale
                val h = image.height * scale
                val dx = (vw - w) * .5f - left + scroll.scrollX
                val dy = (vh - h) * .5f - top + scroll.scrollY
                bounds.set(dx, dy, dx + w, dy + h)
                canvas.save()
                canvas.clipRect(0, 0, width, height)
                // Preserve the dark backing below translucent art in both themes.
                canvas.drawColor(Color.BLACK)
                canvas.drawBitmap(image, null, bounds, wallPaint)
                canvas.restore()
            }
        }

        override fun dispatchDraw(canvas: Canvas) {
            if ((getChildAt(0) as? StackFace)?.turning != true) drawCutout(canvas)
            // Widget content is provided by another app. Paint the same tile underneath it.
            if (widget) canvas.drawColor(home.tileColor(accent))
            // Only the face moves. Wallpaper, edit handles and hit areas stay anchored.
            val wiggle = editing && shake && !widget && drag == null && sizing == null &&
                tile.id != selected && windowVisibility == VISIBLE && hasWindowFocus()
            if (wiggle) {
                val angle = (android.os.SystemClock.uptimeMillis() % 480L) * Math.PI / 240 + (tile.id.hashCode() and 7)
                canvas.save()
                canvas.rotate((kotlin.math.sin(angle) * .88).toFloat(), width / 2f, height / 2f)
            }
            super.dispatchDraw(canvas)
            if (wiggle) {
                canvas.restore()
                postInvalidateOnAnimation()
            }
            // The touch tint ends before the shared 3D transition takes over.
            if (tracking && !editing && !held && !swiping && musicPress == null) canvas.drawColor(0x19000000)
        }
        private var initialScroll = 0
        private var held = false
        private var tracking = false
        private var editingAtDown = false
        private var stackReady = false
        private var readyAt = 0L
        private var swiping = false
        private var musicPress: MusicControls.Press? = null
        private fun musicButtons(): MusicControls? = when (val v = getChildAt(0)) {
            is StackFace -> v.current.buttons
            is TileFace -> v.buttons
            else -> null
        }

        private fun cancelMusic() {
            musicPress?.cancel()
            musicPress = null
        }

        override fun onInitializeAccessibilityNodeInfo(info: android.view.accessibility.AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            musicButtons()?.describe(info)
        }

        override fun performAccessibilityAction(action: Int, args: android.os.Bundle?): Boolean =
            musicButtons()?.perform(action) == true || super.performAccessibilityAction(action, args)
        // Leave interception enabled until a stationary press has been confirmed.
        // A normal scroll or page swipe cancels the child before this callback.
        private val armStack = Runnable {
            if (!tracking || held || editing || editingAtDown || !tile.stack || !isShown ||
                offset != initialScroll || !hasWindowFocus()) return@Runnable
            stackReady = true
            parent.requestDisallowInterceptTouchEvent(true)
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                startAnimation(ScaleAnimation(1f, .965f, 1f, .965f,
                    Animation.RELATIVE_TO_SELF, .5f, Animation.RELATIVE_TO_SELF, .5f).apply {
                    duration = 75
                    interpolator = easing
                    fillAfter = true
                })
            }
        }
        private fun disarmStack() {
            removeCallbacks(armStack)
            if (!stackReady) return
            stackReady = false
            clearAnimation()
        }
        private val hold = Runnable {
            if (tracking && drag == null && !editingAtDown) {
                disarmStack()
                held = true
                cancelMusic()
                parent.requestDisallowInterceptTouchEvent(true)
                performLongClick()
            }
        }

        init {
            isFocusable = true
            descendantFocusability = FOCUS_BLOCK_DESCENDANTS
            setOnClickListener {
                if (!editing) onOpen(tile, this)
                else if (selected == tile.id) finishEdit()
                else { edit(tile.id); revealSelection() }
            }
            setOnLongClickListener {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                edit(tile.id)
                true
            }
        }

        override fun onInterceptTouchEvent(event: MotionEvent) = editing || !widget

        // RemoteViews buttons and lists may own DOWN and disallow interception.
        // Watch the stream before it is dispatched, leaving normal gestures alone.
        private var widgetDown: MotionEvent? = null
        private val widgetHold = Runnable {
            val down = widgetDown ?: return@Runnable
            widgetDown = null
            try {
                if (editing || drag != null || sizing != null || !isShown || !hasWindowFocus() ||
                    offset != initialScroll) return@Runnable
                // End the child's press now, even if the finger lifts without moving.
                // The next MOVE/UP then belongs to the same holder as a normal tile drag.
                down.action = MotionEvent.ACTION_CANCEL
                super.dispatchTouchEvent(down)
                beginPress(down)
                hold.run()
            } finally {
                down.recycle()
            }
        }

        private fun cancelWidgetHold() {
            val down = widgetDown ?: return
            removeCallbacks(widgetHold)
            widgetDown = null
            down.recycle()
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (widget) {
                val down = widgetDown
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        cancelWidgetHold()
                        if (!editing && drag == null && event.pointerCount == 1) {
                            initialScroll = offset
                            widgetDown = MotionEvent.obtainNoHistory(event)
                            val delay = ViewConfiguration.getLongPressTimeout().toLong().coerceIn(350L, 500L)
                            handler.postAtTime(widgetHold, event.downTime + delay)
                        }
                    }
                    MotionEvent.ACTION_MOVE -> if (down != null && (event.pointerCount != 1 ||
                        max(abs(event.rawX - down.rawX), abs(event.rawY - down.rawY)) > slop)) cancelWidgetHold()
                    else -> cancelWidgetHold()
                }
            }
            return super.dispatchTouchEvent(event)
        }

        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            if (!hasWindowFocus) cancelWidgetHold()
            super.onWindowFocusChanged(hasWindowFocus)
        }

        private fun beginPress(event: MotionEvent) {
            downX = event.rawX
            downY = event.rawY
            initialScroll = offset
            tracking = true
            held = false
            swiping = false
            editingAtDown = editing
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            // Keep empty widget padding eligible for a hold without opening "widget:<id>".
            if (widget && !editing) return true
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (drag != null) return false
                    beginPress(event)
                    if (tile.stack) (getChildAt(0) as? StackFace)?.finishTurn()
                    if (editing) parent.requestDisallowInterceptTouchEvent(true)
                    else {
                        if (tile.stack) {
                            readyAt = event.eventTime + STACK_READY_MS
                            handler.postAtTime(armStack, readyAt)
                            handler.postAtTime(hold, event.eventTime + STACK_EDIT_MS)
                        } else postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong().coerceIn(350L, 500L))
                        musicPress = musicButtons()?.press(event.x,event.y)
                        if (musicPress == null) invalidate()
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!tracking) return true
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    val moved = max(abs(dx), abs(dy)) > slop
                    if (drag == null && (moved || swiping)) {
                        cancelMusic()
                        removeCallbacks(hold)
                        if (held || editingAtDown) {
                            if (selected != tile.id) edit(tile.id)
                            animate().cancel()
                            drag = Drag(tile, downX, downY, initialScroll)
                            updateControls()
                            postOnAnimation(autoScroll)
                        } else if (swiping || (stackReady && event.eventTime >= readyAt)) {
                            if (!swiping) disarmStack()
                            val stack = getChildAt(0) as? StackFace
                            if (stack?.drag(event, dx, dy) == true) {
                                if (!swiping) invalidate()
                                swiping = true
                            } else releasePress() // unused axis belongs to the board/pager
                        } else releasePress()
                    }
                    if (drag != null) updateDrag(event.rawX, event.rawY)
                }
                MotionEvent.ACTION_UP -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    val distance = max(abs(dx), abs(dy))
                    val slide = tracking && (swiping || (stackReady && distance > slop && event.eventTime >= readyAt))
                    val click = tracking && !held && drag == null && !slide && distance <= slop
                    val button = musicPress
                    musicPress = null
                    if (drag != null) updateDrag(event.rawX, event.rawY)
                    releasePress()
                    if (button != null) {
                        if (click && distance <= slop) button.release(event.x,event.y) else button.cancel()
                    }
                    if (drag != null) stopDrag(true)
                    else if (slide) {
                        val stack = getChildAt(0) as? StackFace
                        if (stack?.drag(event, dx, dy) == true) stack.release()
                    } else if (click && button == null) {
                        val details = !editing && tile.id == "weather" &&
                            (getChildAt(0) as? TileFace)?.showWeatherDetails(event.x, event.y) == true
                        if (!details) performClick()
                    }
                    else if (held) revealSelection()
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                    if (swiping) (getChildAt(0) as? StackFace)?.cancelSwipe()
                    releasePress()
                    stopDrag(false)
                }
            }
            return true
        }

        private fun releasePress() {
            cancelMusic()
            disarmStack()
            tracking = false
            removeCallbacks(hold)
            invalidate()
            parent?.requestDisallowInterceptTouchEvent(false)
        }

        override fun onDetachedFromWindow() {
            cancelWidgetHold()
            cancelMusic()
            disarmStack()
            tracking = false
            removeCallbacks(hold)
            super.onDetachedFromWindow()
        }
    }


    private class Drag(val source: Tile, val startX: Float, val startY: Float, val initialScroll: Int) {
        var x = startX
        var y = startY
        var target: Tile? = null
        var layout: List<Tile>? = null
        var moved = false
        var hover: Tile? = null
        var merge: Tile? = null
        var previousTick = SystemClock.uptimeMillis()
    }

    private val location = IntArray(2)
    private val autoScroll = object : Runnable {
        override fun run() {
            val d = drag ?: sizing ?: return
            val now = SystemClock.uptimeMillis()
            val elapsed = (now - d.previousTick).coerceIn(1, 40)
            d.previousTick = now
            getLocationOnScreen(location)
            val along = if (horizontal) d.x - location[0] else d.y - location[1]
            val across = if (horizontal) d.y - location[1] else d.x - location[0]
            val margin = dp(46)
            val velocity = when {
                across < 0 || across > (if (horizontal) height else width) -> 0f
                along < -dp(8) || along > viewport + dp(8) -> 0f
                along < margin -> (along - margin) / margin
                along > viewport - margin -> (along - viewport + margin) / margin
                else -> 0f
            }
            val span = if (horizontal) d.target?.cols else d.target?.rows
            val maxSpan = if (horizontal) TileGrid.COLUMNS else TileGrid.MAX_ROWS
            val resizeLimit = sizing != null && ((velocity > 0 && span == maxSpan) ||
                (velocity < 0 && span == 1))
            if (velocity != 0f && !resizeLimit) {
                val before = offset
                scrollToOffset(before + (velocity.coerceIn(-1f, 1f) * elapsed * density * .51f).roundToInt())
                if (before != offset) {
                    if (sizing != null) updateSize(d.x, d.y) else updateDrag(d.x, d.y)
                }
            }
            postOnAnimation(this)
        }
    }

    private val armFolder = Runnable {
        val d = drag ?: return@Runnable
        d.merge = d.hover ?: return@Runnable
        holders[d.source.id]?.alpha = .46f
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        grid.invalidate()
    }

    private fun updateDrag(x: Float, y: Float) {
        val d = drag ?: return
        val holder = holders[d.source.id] ?: return
        d.x = x
        d.y = y
        val offsetX = x - d.startX + if (horizontal) offset - d.initialScroll else 0
        val offsetY = y - d.startY + if (horizontal) 0 else offset - d.initialScroll
        holder.translationX = offsetX
        holder.translationY = offsetY
        getLocationOnScreen(location)
        val outside = x < location[0] - dp(8) || y < location[1] - dp(8) ||
            x > location[0] + width + dp(8) || y > location[1] + height + dp(8)
        val target = if (outside) null else d.source.copy(
            x = (d.source.x + offsetX / grid.step).roundToInt().coerceIn(0, max(0, grid.colCount - d.source.cols)),
            y = (d.source.y + offsetY / grid.step).roundToInt().coerceIn(0, max(0, grid.rowCount - d.source.rows))
        )
        // Test the original tile under the finger, independent of reflow translations.
        val hover = if (outside || !d.source.appTile || !canGroup(d.source.id)) null else tiles.firstOrNull { t ->
            if (!t.accepts(d.source) || (!t.folder && !canGroup(t.id))) return@firstOrNull false
            val v = holders[t.id] ?: return@firstOrNull false
            val dx = x - location[0] + scroll.scrollX - v.left - v.width / 2f
            val dy = y - location[1] + scroll.scrollY - v.top - v.height / 2f
            abs(dx) <= v.width * .31f && abs(dy) <= v.height * .31f
        }
        if (target == d.target && hover == d.hover) return
        if (hover != d.hover) {
            removeCallbacks(armFolder)
            d.hover = hover
            d.merge = null
            if (hover != null) postDelayed(armFolder, 430)
        }
        d.target = target
        holder.alpha = if (outside) .4f else if (d.merge != null) .46f else .82f
        d.layout = target?.let { placement.place(tiles, it) }
        val preview = if (hover != null) tiles else d.layout ?: tiles
        for (t in preview) {
            if (t.id == d.source.id) continue
            val v = holders[t.id] ?: continue
            v.animate().translationX((grid.col(t.x) - grid.col(v.tile.x)).toFloat())
                .translationY((grid.row(t.y) - grid.row(v.tile.y)).toFloat())
                .setDuration(145).setInterpolator(easing).start()
        }
        grid.invalidate()
    }

    private fun stopDrag(accept: Boolean) {
        if (sizing != null) stopSize(false)
        val d = drag ?: return
        drag = null
        removeCallbacks(autoScroll)
        removeCallbacks(armFolder)
        val dest = d.merge
        val next = when {
            !accept -> null
            dest != null -> {
                val id = if (dest.folder) dest.id else "folder:" + java.util.UUID.randomUUID()
                selected = id
                TileGrid.merge(tiles, d.source, dest, id)
            }
            else -> d.layout
        }
        if (next != null && tiles != next) commit(next)
        else {
            if (next == null) scrollToOffset(d.initialScroll)
            grid.animateChanges = true
            grid.requestLayout()
            updateControls()
        }
        if (next != null) revealSelection()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if ((w != oldw && oldw != 0) || (horizontal && h != oldh && oldh != 0)) stopDrag(false)
    }

    override fun onDetachedFromWindow() {
        stopDrag(false)
        super.onDetachedFromWindow()
    }

    // A scrolling parent measures its child with an unspecified length.
    private var availableWidth = 0
    private var availableHeight = 0
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        availableWidth = MeasureSpec.getSize(widthMeasureSpec)
        availableHeight = MeasureSpec.getSize(heightMeasureSpec)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private inner class Grid : ViewGroup(context) {
        private val gear = Symbol("settings").apply {
            contentDescription = "桌面设置"
            isFocusable = true
            setOnClickListener { onSettings() }
        }
        private val apps = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            isFocusable = true
            contentDescription = "所有应用"
            setOnClickListener { onApps() }
            addView(TextView(context).apply {
                text = "所有应用"
                textSize = 17f
                setTextColor(palette.foreground)
                setPadding(0, 0, dp(10), 0)
            })
            addView(Symbol("apps"), LinearLayout.LayoutParams(dp(26), dp(26)))
        }
        fun footer(): List<View> = listOf(gear, apps)

        // Landscape keeps both actions reachable even on a very wide board.
        fun attachFooter() {
            this@Board.addView(gear, FrameLayout.LayoutParams(dp(46), dp(format.footerDp),
                Gravity.BOTTOM or Gravity.START).apply { marginStart = dp(7) })
            this@Board.addView(apps, FrameLayout.LayoutParams(dp(198), dp(format.footerDp),
                Gravity.BOTTOM or Gravity.END).apply { marginEnd = dp(16) })
        }

        private val empty = TextView(context).apply {
            text = "向左滑动，长按应用即可固定到开始屏幕"
            textSize = 16f
            setTextColor(palette.muted)
            gravity = Gravity.CENTER
        }
        private val remove = TileHandle(home, TileHandle.Action.REMOVE).apply {
            contentDescription = "取消固定"
            isFocusable = true
            translationZ = dp(6).toFloat()
            setOnClickListener {
                val holder = selected?.let { holders[it] } ?: return@setOnClickListener
                if (holder.tile.stack) {
                    val face = holder.getChildAt(0) as? StackFace ?: return@setOnClickListener
                    onRemoveFace(holder.tile, face.key)
                } else unpin(holder.tile.id)
            }
        }
        private val resize = TileHandle(home, TileHandle.Action.RESIZE).apply {
            contentDescription = "拖动调整大小，轻点选择预设尺寸"
            isFocusable = true
            translationZ = dp(6).toFloat()
            setOnClickListener { sizePicker() }
            setOnTouchListener { v, e -> sizeTouch(v, e) }
        }
        fun releaseSizeHandle() {
            resize.isPressed = false
            resize.parent?.requestDisallowInterceptTouchEvent(false)
        }
        private val sizeInk = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 12f * density
            textAlign = Paint.Align.CENTER
        }
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val dash = DashPathEffect(floatArrayOf(3 * density, 3 * density), 0f)
        private val box = RectF()
        private var margin = 0
        private var topInset = 0
        private var gap = 0
        private var footerY = 0
        private var downX = 0f
        private var downY = 0f
        var rowCount = 0
        var colCount = 0
        var step = 1f
        var animateChanges = false

        init {
            if (!horizontal) {
                addView(gear)
                addView(apps)
            }
            addView(empty)
            addView(remove)
            addView(resize)
            isMotionEventSplittingEnabled = false
            setWillNotDraw(false)
        }

        fun updateControls() {
            val handles = if (editing && selected != null && drag == null) VISIBLE else GONE
            remove.contentDescription = if (selected?.let { holders[it]?.tile?.stack } == true)
                "移除当前应用或取消固定聚合磁贴" else "取消固定"
            remove.visibility = if (sizing?.moved == true) GONE else handles
            resize.visibility = handles
            gear.visibility = if (editing) GONE else VISIBLE
            apps.visibility = gear.visibility
            empty.visibility = if (!editing && tiles.isEmpty()) VISIBLE else GONE
        }

        fun col(x: Int) = margin + (x * step).roundToInt()
        fun row(y: Int) = topInset + (y * step).roundToInt()
        private fun View.exact(w: Int, h: Int) {
            measure(MeasureSpec.makeMeasureSpec(max(1, w), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(max(1, h), MeasureSpec.EXACTLY))
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = availableWidth
            val h = availableHeight
            val metrics = format.metrics(w, h, density)
            margin = metrics.margin
            gap = metrics.gap
            topInset = if (horizontal) margin else dp(12)
            step = metrics.step
            val shown = visibleLayout
            val occupied = shown.maxOfOrNull { if (horizontal) it.x + it.cols else it.end } ?: 0
            val length = if (editing) max(occupied + 5, ceil((if (horizontal) w else h) / step).toInt() + 3) else occupied
            colCount = if (horizontal) length else format.lanes
            rowCount = if (horizontal) format.lanes else length
            for (t in shown) {
                holders[t.id]?.exact(col(t.x + t.cols) - col(t.x) - gap, row(t.end) - row(t.y) - gap)
            }
            remove.exact(dp(42), dp(42))
            resize.exact(dp(42), dp(42))
            empty.exact(w - margin * 2, dp(122))
            if (horizontal) {
                setMeasuredDimension(max(w, col(colCount) - gap + margin), h)
            } else {
                gear.exact(dp(46), dp(61))
                apps.exact(min(w - dp(65), dp(198)), dp(61))
                footerY = if (tiles.isEmpty() && !editing) empty.measuredHeight else row(rowCount) - gap
                setMeasuredDimension(w, footerY + if (editing) dp(12) else dp(73))
            }
        }

        private fun View.at(x: Int, y: Int) {
            layout(x, y, x + measuredWidth, y + measuredHeight)
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            for ((_, v) in holders) {
                val t = v.tile
                val x = col(t.x)
                val y = row(t.y)
                val oldX = v.x
                val oldY = v.y
                val earlier = v.width > 0 && v.height > 0
                v.at(x, y)
                if (animateChanges && earlier) {
                    v.animate().cancel()
                    v.translationX = oldX - x
                    v.translationY = oldY - y
                    v.animate().translationX(0f).translationY(0f).setInterpolator(easing).setDuration(190).start()
                }
            }
            animateChanges = false
            empty.at(margin, 0)
            if (!horizontal) {
                gear.at(max(0, margin - dp(9)), footerY)
                apps.at(width - margin - apps.measuredWidth, footerY)
            }
            val active = selected?.let { holders[it] }
            if (active != null && editing) {
                val x = min(width - remove.measuredWidth, active.right - dp(27))
                remove.at(x, max(0, active.top - dp(12)))
                resize.at(x, active.bottom - dp(30))
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!editing) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                }
                MotionEvent.ACTION_UP -> {
                    if (max(abs(downX - event.x), abs(downY - event.y)) <= slop) {
                        finishEdit()
                    }
                }
            }
            return true
        }

        override fun onDraw(canvas: Canvas) {
            if (!editing) return
            val shown = if (drag?.hover != null) tiles else drag?.layout ?: visibleLayout
            val first = max(0, (offset / step).toInt() - 1)
            val last = ((offset + viewport) / step).toInt() + 2
            val rows = if (horizontal) 0 until rowCount else first until min(rowCount, last)
            val cols = if (horizontal) first until min(colCount, last) else 0 until colCount
            pen.strokeWidth = density
            pen.pathEffect = dash
            pen.color = if (palette.light) 0x52000000 else 0x52FFFFFF
            for (y in rows) {
                for (x in cols) {
                    if (shown.any { x >= it.x && x < it.x + it.cols && y >= it.y && y < it.end }) continue
                    box.set(col(x) + 1f, row(y) + 1f, col(x + 1) - gap - 1f, row(y + 1) - gap - 1f)
                    canvas.drawRect(box, pen)
                }
            }
        }

        override fun dispatchDraw(canvas: Canvas) {
            // The landing outline must be legible over an opaque face even when exactly aligned.
            if (drag != null) super.dispatchDraw(canvas)
            if (editing) {
                val target = drag?.merge ?: drag?.target ?: if (drag == null) selected?.let { holders[it]?.tile } else null
                if (target != null) {
                    box.set(col(target.x).toFloat(), row(target.y).toFloat(), (col(target.x + target.cols) - gap).toFloat(),
                        (row(target.end) - gap).toFloat())
                    pen.pathEffect = null
                    if (drag != null) {
                        pen.color = accent
                        pen.strokeWidth = 5f * density
                        canvas.drawRect(box, pen)
                        pen.pathEffect = dash
                    }
                    pen.color = palette.foreground
                    pen.strokeWidth = 2f * density
                    canvas.drawRect(box, pen)
                }
            }
            drag?.merge?.let { dest ->
                val label = if (dest.folder) "松手加入文件夹" else "松手创建文件夹"
                val w = sizeInk.measureText(label) + dp(22)
                val x = (box.centerX() - w/2).coerceIn(scroll.scrollX.toFloat(), scroll.scrollX + (scroll.width - w).coerceAtLeast(0f))
                val y = if (box.top - dp(37) > scroll.scrollY) box.top - dp(37) else box.top + dp(4)
                sizeInk.color = 0xf2111111.toInt()
                canvas.drawRect(x, y, x + w, y + dp(32), sizeInk)
                sizeInk.color = Color.WHITE
                canvas.drawText(label, x + w/2, y + dp(21), sizeInk)
            }
            if (drag == null) super.dispatchDraw(canvas)
            sizing?.target?.let { t ->
                val left = col(t.x).toFloat()
                val top = row(t.y).toFloat()
                val right = col(t.x + t.cols) - gap.toFloat()
                val bottom = row(t.end) - gap.toFloat()
                pen.color = palette.foreground
                pen.pathEffect = null
                pen.strokeWidth = 2f * density
                canvas.drawRect(left, top, right, bottom, pen)
                val label = "${t.cols} × ${t.rows}"
                val w = sizeInk.measureText(label) + dp(12)
                val bx = (max(left, scroll.scrollX.toFloat()) + dp(4)).coerceAtMost(scroll.scrollX + scroll.width - w)
                val by = max(top + dp(4), scroll.scrollY + dp(4).toFloat())
                sizeInk.color = 0xdd111111.toInt()
                canvas.drawRect(bx, by, bx + w, by + dp(23), sizeInk)
                sizeInk.color = Color.WHITE
                canvas.drawText(label, bx + w / 2f, by + dp(16), sizeInk)
            }
        }
    }


    /** Keep icons consistent on devices without matching glyphs in the system font. */
    private inner class Symbol(private val symbol: String) : View(context) {
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeWidth = 1.8f
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            style = Paint.Style.STROKE
        }
        private val path = Path()

        override fun onDraw(c: Canvas) {
            val diameter = when (symbol) {
                "settings" -> dp(24)
                else -> min(width, height)
            }
            val factor = diameter / 24f
            c.save()
            c.translate(width / 2f, height / 2f)
            c.scale(factor, factor)
            c.translate(-12f, -12f)
            ink.color = when {
                symbol == "done" -> home.accentText
                isPressed -> accent
                else -> palette.foreground
            }
            when (symbol) {
                "settings" -> {
                    ink.strokeWidth = 3.7f
                    c.drawCircle(12f, 12f, 6.8f, ink)
                    ink.strokeCap = Paint.Cap.BUTT
                    repeat(8) {
                        c.drawLine(12f, 1f, 12f, 5f, ink)
                        c.rotate(45f, 12f, 12f)
                    }
                    ink.strokeCap = Paint.Cap.ROUND
                }
                "apps" -> {
                    c.drawCircle(12f, 12f, 10.5f, ink)
                    c.drawLine(6f, 12f, 17f, 12f, ink)
                    c.drawLine(13f, 8f, 17f, 12f, ink)
                    c.drawLine(13f, 16f, 17f, 12f, ink)
                }
                "undo", "redo" -> {
                    if (symbol == "redo") c.scale(-1f, 1f, 12f, 12f)
                    path.reset()
                    path.moveTo(8f, 3f)
                    path.lineTo(2f, 9f)
                    path.lineTo(8f, 15f)
                    path.moveTo(2f, 9f)
                    path.lineTo(15f, 9f)
                    path.cubicTo(23f, 9f, 23f, 21f, 15f, 21f)
                    path.lineTo(11f, 21f)
                    c.drawPath(path, ink)
                }
                "tidy" -> repeat(4) {
                    c.drawRect(3f, 3f, 10f, 10f, ink)
                    c.rotate(90f, 12f, 12f)
                }
                "done" -> {
                    c.drawLine(3f, 12f, 9f, 18f, ink)
                    c.drawLine(9f, 18f, 21f, 5f, ink)
                }
            }
            c.restore()
        }
    }
}
