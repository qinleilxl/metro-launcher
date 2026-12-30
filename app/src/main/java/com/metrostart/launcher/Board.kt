package com.metrostart.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.view.animation.DecelerateInterpolator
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
    private val widgetFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val format = home.boardFormat
    private val horizontal = format.horizontal
    private val reserveFooter get() = footer?.pinned != false || editing
    internal fun configureFooter() {
        footer?.configure()
        grid.requestLayout()
    }
    internal fun dismissFooter() = footer?.dismiss() == true
    internal fun resetFooter() = footer?.reset()
    internal val placement = BoardGrid(format.lanes, horizontal)
    internal fun metrics() = format.metrics(width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels,
        height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels, density, reserveFooter)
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
                it.top >= scroll.scrollY + scrollY && it.bottom <= scroll.scrollY + height }
        canvas.save()
        if (anchor != null) {
            canvas.scale(w.toFloat()/anchor.width, h.toFloat()/anchor.height)
            if (cutout != null) {
                anchor.drawCutout(canvas)
                canvas.restore()
                return
            }
            canvas.translate((scroll.scrollX-anchor.left).toFloat(), (scroll.scrollY+scrollY-anchor.top).toFloat())
        }
        val box = home.wallPosition.frame(image.width, image.height,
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
    internal fun invalidateWallpaper() {
        for (holder in holders.values) if (inView(holder)) {
            if (cutout != null) holder.invalidate()
            val child = holder.getChildAt(0)
            val face = if (child is StackFace) child.current else child as? TileFace
            if (face?.key == "people") face.invalidate()
        }
        if (cutout != null) inlineFolder?.invalidateCells()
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
    private var inlineFolder: FolderPanel? = null
    internal val folder get() = inlineFolder ?: home.folderPage?.panel
    private var folderMotion: ValueAnimator? = null
    private var folderOrigin = 0
    private var closingFolder = false
    internal val restingOffset get() = if (inlineFolder == null) offset else folderOrigin
    private val rebound = BoardScroll(home, horizontal, ::canRebound, ::shiftGrid)
    private val scroll = rebound.view
    private fun canRebound() = !editing && exit == null && drag == null && sizing == null &&
        inlineFolder == null && tileMenu == null

    private fun shiftGrid(shift: Float) {
        if (horizontal) grid.translationX = shift else grid.translationY = shift
        if (home.wallVisible) invalidateWallpaper()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) footer?.touch(action)
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) rebound.touch(action)
        val handled = super.dispatchTouchEvent(event)
        // Let the native scroller report its release velocity first.
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            rebound.touch(action)
            footer?.touch(action)
        }
        return handled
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
        rebound.reset()
        if (isLaidOut) scrollToOffset(value) else initialOffset = value
    }

    // Restore before the first draw and before the return wave picks visible tiles.
    // ScrollView clamps the offset if a changed layout is shorter.
    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        // Insets can settle in multiple passes on rotation. Preserve an already reached
        // edge so the next landscape swipe still belongs to the app list.
        val keepEnd = changed && offset > 0 && canRebound() &&
            offset + viewport == (if (horizontal) grid.width else grid.height)
        super.onLayout(changed, left, top, right, bottom)
        if (initialOffset > 0 && viewport > 0) {
            scrollToOffset(initialOffset)
            initialOffset = 0
        } else if (keepEnd) scrollToOffset(grid.normalMaxScroll)
    }

    internal class Session(val horizontal: Boolean, val lanes: Int, val offset: Int,
                           val undo: List<List<Tile>>, val redo: List<List<Tile>>)
    internal fun session() = Session(horizontal, format.lanes, restingOffset, previous.toList(), future.toList())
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
    private val toolsHeight = dp(54)
    private var toolsAtTop = false

    private fun positionTools() {
        exit?.let {
            tools.translationY = it.barPosition
            return
        }
        val slide = dp(12) * (1f - editProgress)
        tools.translationY = if (toolsAtTop) {
            home.boardControlsInset + toolsHeight - height - slide
        } else slide
    }
    private fun tool(name: String, symbol: String, action: () -> Unit): LinearLayout {
        val box = LinearLayout(context).apply {
            // Six actions share a phone-width bar when a tile is selected.
            val stacked = I18n.locale.language != "zh" || resources.configuration.screenWidthDp < 600
            if (stacked) orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            contentDescription = name
            isFocusable = true
            setOnClickListener { action() }
            val icon = if (symbol == "rename") home.symbol(R.drawable.g_edit) else Symbol(symbol)
            addView(icon, LinearLayout.LayoutParams(dp(20), dp(20)))
            addView(TextView(context).apply {
                text = name
                textSize = 15f
                setTextColor(if (symbol == "done") home.accentText else palette.foreground)
                if (stacked) {
                    pad(2,0)
                    gravity = Gravity.CENTER
                    fitLine(9, 13)
                } else {
                    setPadding(dp(5), 0, 0, 0)
                    isSingleLine = true
                }
            }, if (stacked) FILL else AUTO, if (stacked) dp(22) else AUTO)
        }
        tools.addView(box, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        return box
    }
    private val undo = tool(tr("撤销"), "undo") { history(previous, future) }
    private val redo = tool(tr("重做"), "redo") { history(future, previous) }
    private val tidy = tool(tr("整理"), "tidy") {
        commit(placement.normalize(tiles, compact = true))
        scrollToOffset(0, smooth = true)
    }
    private val autoLayout = tool(tr("自动布局"), "layout") { home.autoLayout() }
    private fun configureSelection() {
        val tile = tiles.find { it.id == selected } ?: return
        if (!configurable(tile)) return
        finishEdit(animate = false)
        onConfigure(tile)
    }
    private val configure = tool(tr("设置"), "settings", ::configureSelection)
    private val rename = tool(tr("磁贴名称"), "rename", ::configureSelection).apply { visibility = GONE }
    private val done = tool(tr("完成"), "done") { finishEdit() }
    private val grid = Grid()
    private val footer = if (horizontal) LandscapeFooter(home, dp(format.footerDp)) { lift ->
        // Move the scroller, ring targets and footer as a single surface. This
        // keeps hit testing aligned without resizing tiles or changing scrollX.
        if (scrollY != lift) {
            scrollTo(0, lift)
            if (home.wallVisible) invalidateWallpaper()
        }
    } else null
    // Only a deliberate hold opens a menu. Relayouts, drop and scroll-back cannot reopen it.
    private class TileMenu(val source: View, val key: String, val origin: Int)
    private var tileMenu: TileMenu? = null
    private val menuOnly get() = tileMenu != null && !editing && inlineFolder?.editing != true
    private val windowTargets = TileWindowTargets(home) { action, shortcut ->
        if (drag == null && sizing == null) launchWindow(action, shortcut)
    }

    private fun raiseTools(tileTop: Int) = !horizontal &&
        tileTop - scroll.scrollY > scroll.height - toolsHeight - dp(42)

    internal fun hasTileMenu(source: View) = tileMenu?.source === source

    internal fun showTileMenu(source: View, key: String?): Boolean {
        if (editing || inlineFolder?.editing == true || key == null || home.windowApp(key) == null ||
            closingFolder || exit != null) return false
        if (hasTileMenu(source)) {
            windowTargets.invalidate()
            return true
        }
        val panel = inlineFolder
        val x = (panel?.left ?: 0) - scroll.scrollX
        val y = (panel?.top ?: 0) - scroll.scrollY
        val l = (x + source.left) / density
        val t = (y + source.top) / density
        val r = (x + source.right) / density
        val b = (y + source.bottom) / density
        val inset = home.boardControlsInset + scrollY
        if (panel != null) {
            if (source.parent !== panel || folderMotion != null) return false
        } else if (source !is Holder || source.parent !== grid) return false
        // Use the same visible corners and rotation as a desktop tile here,
        // even though folder members do not draw their own edit handles.
        val barAbove = raiseTools((panel?.top ?: 0) + source.top)
        grid.placeHandles(source, barAbove)
        val top = inset + if (barAbove) toolsHeight else 0
        val bottom = height - if (barAbove) 0 else toolsHeight
        val small = source !is Holder || source.tile.cols == 1 && source.tile.rows == 1
        val outside = TileWindowRing.place(width / density, top / density, bottom / density, l, t, r, b,
            grid.removeCenter(), grid.resizeCenter(), small)
        val layout = if (panel == null) outside else {
            // Restrict both the settled targets and their animation to the
            // visible member area, including horizontally scrolled folders.
            val pad = panel.header.left
            val body = RingBounds(maxOf(0, x + pad) / density, maxOf(inset, y + panel.header.bottom) / density,
                minOf(width, x + panel.width - pad) / density, minOf(height, y + panel.height) / density)
            TileWindowRing.forFolder(body, l, t, r, b, outside)
        } ?: return false

        val menu = TileMenu(source, key, offset)
        tileMenu = menu
        windowTargets.translationX = 0f
        windowTargets.translationY = 0f
        windowTargets.select(l, t, r, b)
        windowTargets.place(layout)
        home.tileShortcuts(key) { shortcuts ->
            if (menu === tileMenu && source.isAttachedToWindow) windowTargets.shortcuts(shortcuts)
        }
        return true
    }

    internal fun dismissTileMenu(fast: Boolean = false) {
        if (tileMenu == null) return
        tileMenu = null
        windowTargets.dismiss(fast)
    }

    internal fun dismissPreview(): Boolean {
        if (!menuOnly) return false
        dismissTileMenu()
        return true
    }

    private fun scrollTileMenu() {
        val delta = (tileMenu ?: return).origin - offset
        if (abs(delta) > dp(TileWindowRing.DISMISS_SCROLL_DP)) dismissTileMenu(fast = true)
        else if (horizontal) windowTargets.translationX = delta.toFloat()
        else windowTargets.translationY = delta.toFloat()
    }

    // A cover screen can put the centre of an edge tile inside Android's back
    // region. Exclude just that tile while editing, leaving the rest of the edge free.
    private fun protectEdgeDrag() {
        if (android.os.Build.VERSION.SDK_INT < 29) return
        val tile = if (editing) holders[selected] else null
        val area = if (tile == null || tile.width == 0 || tile.height == 0) emptyList() else {
            val x = tile.left - scroll.scrollX
            val y = tile.top - scroll.scrollY
            val bounds = android.graphics.Rect(x, y, x + tile.width, y + tile.height)
            if (bounds.intersect(0, 0, width, height)) listOf(bounds) else emptyList()
        }
        if (systemGestureExclusionRects != area) systemGestureExclusionRects = area
    }

    private fun launchWindow(action: TileMenuAction, shortcut: TileShortcut?) {
        val menu = tileMenu ?: return
        val id = menu.key
        val source = menu.source
        if (!source.isShown || home.windowApp(id) == null || (source is Holder && source.menuKey() != id) ||
            exit != null || !windowTargets.isShown || !hasWindowFocus() ||
            home.isChangingConfigurations || home.isFinishing || home.isDestroyed) return
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        dismissTileMenu()
        inlineFolder?.takeIf { it.editing }?.back()
        finishEdit(animate = false)
        if (action == TileMenuAction.SHORTCUT) shortcut?.open?.invoke()
        else home.openWindow(id, action == TileMenuAction.SPLIT)
    }

    init {
        layoutDirection = LAYOUT_DIRECTION_LTR
        isMotionEventSplittingEnabled = false
        scroll.setOnScrollChangeListener { _, _, _, _, _ ->
            scrollTileMenu()
            if (editing) {
                grid.placeHandles()
                protectEdgeDrag()
                grid.invalidate()
            }
            if (home.wallVisible) invalidateWallpaper()
        }
        scroll.addView(grid, if (horizontal) LayoutParams(AUTO, FILL) else LayoutParams(FILL, AUTO))
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        footer?.let { bar ->
            grid.attachFooter(bar)
            addView(bar, LayoutParams(FILL, dp(format.footerDp), Gravity.BOTTOM))
        }
        addView(tools, LayoutParams(LayoutParams.MATCH_PARENT, toolsHeight, Gravity.BOTTOM))
        addView(windowTargets, LayoutParams(FILL, FILL))
        updateControls()
    }

    fun load(items: List<Tile>) {
        rebound.reset()
        dismissTileMenu()
        dismissLayoutUndo()
        closeFolder(false)
        stopDrag(false)
        if (editing) finishEdit(animate = false)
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
            dismissLayoutUndo()
            tiles = clean
            onSave(tiles)
        }
        syncTiles(refresh = true)
    }

    fun tileViews(): List<View> = tiles.mapNotNull { holders[it.id] }

    // Never detach or resize the real AppWidgetHostView to show a draft.
    internal fun widgetPreview(id: String): View? = holders[id]?.getChildAt(0)

    internal fun openFolder(group: Tile) {
        dismissLayoutUndo()
        if (editing || !group.folder || group !in tiles) return
        resetFooter()
        rebound.reset()
        dismissTileMenu()
        closeFolder(false)
        if (!home.inlineFolders) {
            home.showPage(FolderPage(home, group))
            return
        }
        folderOrigin = offset
        val panel = FolderPanel(home, group, horizontal)
        inlineFolder = panel
        // A dragged member must stay visible as it crosses the folder edge.
        grid.clipChildren = false
        grid.addView(panel)
        grid.footer().forEach { it.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        holders.values.forEach { it.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        home.syncPreviewTargets()
        animateFolder(panel, false)
    }

    internal fun closeFolder(animate: Boolean = true) {
        val panel = inlineFolder
        if (panel == null) {
            if (home.folderPage != null) home.dismissPages()
            return
        }
        if (closingFolder && animate) return
        dismissTileMenu()
        panel.cancelDrag()
        if (animate) animateFolder(panel, true) else {
            folderMotion?.removeAllListeners()
            folderMotion?.cancel()
            removeFolder(panel)
        }
    }

    private fun animateFolder(panel: FolderPanel, close: Boolean) {
        folderMotion?.removeAllListeners()
        folderMotion?.cancel()
        closingFolder = close
        val startOffset = if (close) offset else folderOrigin
        fun frame(fraction: Float) {
            panel.expansion = fraction
            panel.alpha = fraction
            for ((id, holder) in holders) {
                holder.alpha = if (id == panel.group.id) 1f else 1f - .52f * fraction
            }
            grid.footer().forEach { it.alpha = 1f - .52f * fraction }
            grid.requestLayout()
        }
        if (home.reducedMotion() || !isShown) {
            folderMotion = null
            if (close) removeFolder(panel) else {
                frame(1f)
                panel.addOnLayoutChangeListener(object : OnLayoutChangeListener {
                    override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int,
                                                oldL: Int, oldT: Int, oldR: Int, oldB: Int) {
                        v.removeOnLayoutChangeListener(this)
                        grid.post { if (inlineFolder === panel && !closingFolder) scrollToOffset(grid.folderScroll(panel, folderOrigin)) }
                    }
                })
            }
            return
        }
        val from = panel.expansion
        val to = if (close) 0f else 1f
        frame(from)
        folderMotion = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = home.liveMotionDuration(if (close) 235L else 285L, valueAnimator = true)
            interpolator = easing
            addUpdateListener {
                val t = it.animatedValue as Float
                frame(from + (to - from) * t)
                val end = if (close) folderOrigin else grid.folderScroll(panel, folderOrigin)
                scrollToOffset(startOffset + ((end - startOffset) * t).roundToInt())
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    folderMotion = null
                    if (close) removeFolder(panel)
                }
            })
            start()
        }
    }

    private fun removeFolder(panel: FolderPanel) {
        folderMotion = null
        inlineFolder = null
        closingFolder = false
        grid.removeView(panel)
        grid.clipChildren = true
        grid.footer().forEach {
            it.alpha = 1f
            it.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }
        holders.values.forEach {
            it.alpha = 1f
            it.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }
        scrollToOffset(folderOrigin)
        home.syncPreviewTargets()
    }

    internal fun folderScrollBy(distance: Int) {
        if (inlineFolder != null && folderMotion == null) scrollToOffset(offset + distance)
    }

    internal fun changeFolder(group: Tile, updated: Tile) {
        if (folder?.group != group || group !in tiles || updated.id != group.id) return
        commit(rules.unique(tiles.map { if (it == group) updated else it }, group.id, placement))
    }

    internal fun takeOut(group: Tile, id: String, pin: Boolean, x: Float? = null, y: Float? = null) {
        val panel = folder ?: return
        if (group != panel.group || id !in group.members) return
        val target = when {
            !pin -> null
            x == null || y == null || panel.page != null -> Tile(id)
            else -> grid.desktopTarget(panel, id, x, y)
        }
        val next = placement.takeMember(tiles, group, id, target)
        if (next == tiles) return
        closeFolder(false)
        commit(next)
        edit(if (pin) id else next.firstOrNull { it.id == group.id || it.id in group.members }?.id)
        revealSelection()
    }

    // Folder members share the viewport's wallpaper coordinates with the outer grid.
    internal fun paintCutout(canvas: Canvas, member: View, panel: FolderPanel? = null) {
        val image = cutout ?: return
        if (image.isRecycled || width <= 0 || height <= 0) return
        val box = home.wallPosition.frame(image.width, image.height, width, height)
        val x = box.left + scroll.scrollX - grid.translationX - (panel?.left ?: 0) - member.left
        val y = box.top + scroll.scrollY + scrollY - grid.translationY - (panel?.top ?: 0) - member.top
        canvas.save()
        canvas.clipRect(0, 0, member.width, member.height)
        canvas.drawColor(Color.BLACK)
        memberBounds.set(x, y, x + box.width, y + box.height)
        canvas.drawBitmap(image, null, memberBounds, memberPaint)
        canvas.restore()
    }
    private val memberBounds = RectF()
    private val memberPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 200 }

    internal fun motionTiles(): List<TileMotion.Target> {
        return tiles.mapNotNull { tile ->
            val view = holders[tile.id] ?: return@mapNotNull null
            if (!inView(view) || view.width <= 0) return@mapNotNull null
            val key = (view.getChildAt(0) as? StackFace)?.key ?: tile.id
            TileMotion.Target(view, TileWave.Cell(tile.x, tile.y, tile.cols, tile.rows), key)
        }
    }

    internal fun motionFooter(): List<View> = grid.footer()

    // During the system's slide back to Home the window can still be offset
    // after the cards have settled. Never redirect a hit on another control.
    internal fun returnTouchMissedTile(event: MotionEvent): Boolean {
        if (editing || folder != null || tileMenu != null || exit != null ||
            (abs(event.rawX - event.x) < 1f && abs(event.rawY - event.y) < 1f)) return false
        val origin = IntArray(2)
        rootView.getLocationOnScreen(origin)
        if (origin[0] != 0 || origin[1] != 0) return false
        val bounds = Rect()
        val x = event.x.toInt()
        val y = event.y.toInt()
        if (grid.footer().any { it.getGlobalVisibleRect(bounds) && bounds.contains(x, y) }) return false
        var hit = false
        for (holder in holders.values) {
            if (!inView(holder) || !holder.getGlobalVisibleRect(bounds)) continue
            if (bounds.contains(x, y)) return false
            if (holder.tile.appTile && bounds.contains(event.rawX.toInt(), event.rawY.toInt()) &&
                (holder.getChildAt(0) as? TileFace)?.player == null) hit = true
        }
        return hit
    }

    fun pin(id: String, size: String = "m") {
        if (id.isBlank()) return
        val existing = owner(id)
        if (existing?.folder == true) {
            if (editing) finishEdit(animate = false)
            openFolder(existing)
            return
        }
        if (existing == null) commit(placement.normalize(tiles + Tile(id, size)))
        // A provider may require a tap to complete setup. Never consume that
        // first tap just to leave the editor after adding an Android widget.
        if (id.startsWith("widget:")) {
            finishEdit(animate = false)
            revealSelection(id)
            return
        }
        edit(existing?.id ?: id)
        revealSelection()
    }

    internal fun updateWorkspaces(edits: Map<String, StagePreset>) {
        if (edits.isEmpty()) return
        val updated = StagePreset.update(tiles, edits)
        if (updated == tiles) return
        // A workspace edit is not a desktop edit. Keep the current scroll,
        // selection and undo history without rolling back an app on undo.
        for (history in listOf(previous, future)) {
            repeat(history.size) { history.addLast(StagePreset.update(history.removeFirst(), edits)) }
        }
        tiles = updated
        syncTiles()
        onSave(tiles)
    }

    internal fun pinWorkspaces(additions: List<Tile>) {
        if (additions.isEmpty()) return
        val merged = additions.fold(tiles, StagePreset::merge)
        commit(placement.normalize(merged))
        val last = additions.last()
        tiles.firstOrNull { it.workspace == last.workspace && it.title == last.title }
            ?.let { revealSelection(it.id) }
    }

    internal fun renameWorkspace(tile: Tile, title: String) {
        if (tile.workspace == null || tile !in tiles) return
        commit(tiles.map { if (it == tile) it.copy(title = title) else it })
    }

    internal fun fitWidget(tile: Tile, size: String) {
        if (!tile.id.startsWith("widget:") || tile !in tiles) return
        commit(placement.place(tiles, tile.copy(size = size)))
        revealSelection(tile.id)
    }

    /** Refuse a stale draft, including aliases that changed during an app scan. */
    internal fun applyLayout(original: List<Tile>, plan: LayoutPlan): Boolean {
        if (tiles != original || drag != null || sizing != null || tiles == plan.tiles) return false
        // Keep the selection on Back. On Apply, flush any deferred catalog
        // refresh while the preview still covers the screen, then revalidate.
        if (editing) finishEdit(animate = false)
        if (tiles != original || !plan.preserves(original) || rules.unique(plan.tiles, grid = placement) != plan.tiles) return false
        val oldOffset = restingOffset
        commit(plan.tiles)
        top()
        showLayoutUndo(oldOffset)
        return true
    }

    private var layoutUndo: View? = null
    private val expireUndo = Runnable { dismissLayoutUndo() }
    private fun dismissLayoutUndo() {
        val bar = layoutUndo ?: return
        removeCallbacks(expireUndo)
        layoutUndo = null
        removeView(bar)
    }

    /** Shares the edit toolbar's undo stack. A later edit invalidates this
     * shortcut, while expiry leaves the full history available. */
    private fun showLayoutUndo(oldOffset: Int) {
        val applied = tiles
        val bar = home.row().apply {
            setBackgroundColor(palette.panel)
            elevation = dp(6).toFloat()
            accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
            addView(home.label(tr("已应用布局"), 16).apply {
                pad(16, 0)
                press { dismissLayoutUndo() }
            }, AUTO, FILL)
            addView(home.label(tr("撤销"), 16, home.accentText).apply {
                gravity = Gravity.CENTER
                minimumWidth = dp(76)
                pad(14, 0)
                setBackgroundColor(accent)
                press {
                    if (layoutUndo === parent && tiles === applied && !editing) {
                        history(previous, future)
                        grid.post { scrollToOffset(oldOffset) }
                    }
                }
            }, AUTO, FILL)
        }
        layoutUndo = bar
        addView(bar, LayoutParams(AUTO, dp(48), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(12)
        })
        val timeout = if (android.os.Build.VERSION.SDK_INT >= 29)
            context.getSystemService(AccessibilityManager::class.java)?.getRecommendedTimeoutMillis(6000,
                AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS) else null
        postDelayed(expireUndo, timeout?.toLong() ?: 6000L)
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
        if (original != null && original.folder && folder?.group == original) {
            changeFolder(original, group)
            return
        }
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

    fun top() {
        rebound.reset()
        scroll.scrollTo(0, 0)
    }

    private var driftStart = 0L
    private var driftSecond = 0L
    private var editProgress = 0f
    private var editTransition: ValueAnimator? = null
    private var exit: EditExit? = null

    fun edit(id: String? = null) {
        resetFooter()
        rebound.reset()
        dismissTileMenu(fast = true)
        dismissLayoutUndo()
        closeFolder(false)
        if (exit != null) finishEdit(animate = false)
        val entering = !editing
        editing = true
        selected = id?.takeIf { holders.containsKey(it) }
        if (entering) {
            val motion = !home.reducedMotion()
            driftStart = SystemClock.uptimeMillis()
            driftSecond = if (motion && home.prefs.getBoolean("editShake", true))
                home.liveMotionDuration(1000L) else 0L
            editProgress = if (motion) 0f else 1f
            if (motion) editTransition = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = home.liveMotionDuration(210L, valueAnimator = true)
                interpolator = easing
                addUpdateListener {
                    editProgress = it.animatedValue as Float
                    updateEditVisuals()
                }
                start()
            }
        }
        updateControls()
        grid.requestLayout()
        if (entering) onEdit(true)
    }

    fun finishEdit(animate: Boolean = true) {
        if (!editing || (animate && exit != null)) return
        dismissTileMenu()
        stopDrag(false)
        editTransition?.removeAllListeners()
        editTransition?.cancel()
        if (!animate || editProgress == 0f || !isShown || home.reducedMotion()) {
            completeExit()
            return
        }
        val pose = EditExit(editProgress, tools.translationY,
            if (toolsAtTop) -height.toFloat() else toolsHeight.toFloat(),
            offset, grid.normalMaxScroll)
        exit = pose
        grid.updateControls()
        grid.updateControlAlpha()
        editTransition = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = home.liveMotionDuration(300L, valueAnimator = true)
            addUpdateListener {
                pose.fraction = it.animatedValue as Float
                editProgress = pose.progress
                if (offset != pose.scroll) scrollToOffset(pose.scroll)
                updateEditVisuals()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (exit === pose) completeExit()
                }
            })
            start()
        }
    }

    // A tap on a sliding control must not hit a tile underneath it.
    // Leave vertical gestures inside Android widgets to the widget itself.
    private fun hitsWidget(event: MotionEvent): Boolean {
        val x = event.x + scroll.scrollX - grid.translationX
        val y = event.y + scrollY
        return holders.values.any { it.tile.id.startsWith("widget:") &&
            x >= it.left && x < it.right && y >= it.top && y < it.bottom }
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (exit != null) return true
        if (footer != null && !footer.pinned) {
            val eligible = canRebound() && (event.actionMasked != MotionEvent.ACTION_DOWN || !hitsWidget(event))
            if (footer.intercept(event, eligible)) return true
        }
        return super.onInterceptTouchEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent) = exit != null || footer?.handle(event) == true ||
        (event.actionMasked == MotionEvent.ACTION_DOWN && dismissPreview()) || super.onTouchEvent(event)

    private fun completeExit() {
        exit = null
        editTransition = null
        editProgress = 0f
        driftSecond = 0L
        toolsAtTop = false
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
        selected = if (!editing) null else (next.firstOrNull { !holders.containsKey(it.id) }
            ?: next.firstOrNull { it.id == selected }
            ?: next.firstOrNull { !before.contains(it) })?.id
        commit(next, remember = false)
        if (editing) revealSelection()
    }

    private fun commit(snapshot: List<Tile>, remember: Boolean = true) {
        val next = rules.unique(snapshot, grid = placement)
        if (tiles == next) return
        dismissTileMenu(fast = true)
        dismissLayoutUndo()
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
        val labels = arrayOf(tr("小   1 × 1"), tr("中   2 × 2"), tr("宽   4 × 2"), tr("大   4 × 4"))
        android.app.AlertDialog.Builder(context)
            .setTitle(tr("磁贴大小 · 拖动手柄可自定"))
            .setItems(labels) { _, i ->
                if (!editing || selected != tile.id || tile !in tiles) return@setItems
                val (w,h) = options[i]
                commit(placement.place(tiles, placement.resize(tile, w, h, anchor = false)))
                revealSelection()
            }.setNegativeButton(tr("取消"), null).show()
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
        if (toolsAtTop) {
            toolsAtTop = false
            positionTools()
        }
        grid.post {
            if (exit != null) return@post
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
        if (editing || drag != null || sizing?.moved == true) dismissTileMenu(fast = true)
        protectEdgeDrag()
        for ((button, enabled) in listOf(undo to previous.isNotEmpty(), redo to future.isNotEmpty(),
            tidy to tiles.isNotEmpty(), autoLayout to tiles.isNotEmpty())) {
            button.isEnabled = enabled
            button.alpha = if (enabled) 1f else .36f
        }
        val tile = selected?.let { holders[it]?.tile }?.takeIf(::configurable)
        configure.visibility = if (tile != null && tile.workspace == null) VISIBLE else GONE
        rename.visibility = if (tile?.workspace != null) VISIBLE else GONE
        done.setBackgroundColor(accent)
        (done.getChildAt(1) as TextView).setTextColor(home.accentText)
        done.getChildAt(0).invalidate()
        grid.updateControls()
        updateEditVisuals()
    }

    private fun updateEditVisuals() {
        tools.alpha = exit?.barAlpha ?: editProgress
        positionTools()
        grid.updateControlAlpha()
        for (holder in holders.values) {
            val chosen = holder.tile.id == selected
            val moving = drag?.source?.id == holder.tile.id
            holder.alpha = when {
                inlineFolder != null && holder.tile.id != inlineFolder?.group?.id -> 1f - .52f * (inlineFolder?.expansion ?: 0f)
                moving -> .84f
                !editing || chosen -> 1f
                else -> 1f - .42f * editProgress
            }
            val size = when {
                moving -> 1.03f
                !editing -> 1f
                chosen -> 1f - .02f * editProgress
                else -> 1f - .035f * editProgress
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
        folder?.let { panel ->
            val group = shown.firstOrNull { it.id == panel.group.id }
            if (group == null) closeFolder(false)
            else panel.update(group, refresh)
        }
        val wanted = shown.mapTo(HashSet()) { it.id }
        for (id in holders.keys.toList()) {
            if (id !in wanted) grid.removeView(holders.remove(id))
        }
        for (item in shown) {
            val holder = holders.getOrPut(item.id) {
                Holder(item).also { grid.addView(it) }
            }
            val replace = refresh || holder.tile.size != item.size || holder.childCount == 0 ||
                holder.tile.members != item.members || holder.tile.title != item.title ||
                holder.tile.workspace != item.workspace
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
        grid.animateChanges = animate && folder == null
        updateControls()
        grid.requestLayout()
    }

    private inner class Holder(var tile: Tile) : FrameLayout(context) {
        private val widget = tile.id.startsWith("widget:")
        private val sink = EditPress()
        val drift by lazy(LazyThreadSafetyMode.NONE) { TileDrift(tile.id) }
        private var downX = 0f
        private var downY = 0f
        private var tilt: TileTilt? = null
        private val transform by lazy { Matrix() }
        private var pressure = 0f
        private var returnTilt: ValueAnimator? = null

        private fun clearTilt() {
            returnTilt?.cancel()
            returnTilt = null
            if (pressure != 0f) {
                pressure = 0f
                invalidate()
            }
        }

        private fun tiltAt(event: MotionEvent) {
            val plane = tilt ?: TileTilt().also { tilt = it }
            plane.touch(event.x, event.y, width, height)
            pressure = 1f
            invalidate()
        }
        private fun startTilt(event: MotionEvent, timeout: Long) {
            if (!home.reducedMotion()) {
                sink.begin(event.downTime, timeout)
                if (home.prefs.getBoolean("pressTilt", true)) tiltAt(event)
            }
            invalidate()
        }
        private fun endDepth(animate: Boolean) {
            if (!sink.active) return
            if (animate) sink.release(SystemClock.uptimeMillis(), home.liveMotionDuration(185L))
            else sink.cancel()
            invalidate()
        }

        private fun liftTilt() {
            if (pressure == 0f) return
            returnTilt = ValueAnimator.ofFloat(pressure, 0f).apply {
                duration = home.liveMotionDuration(100L, valueAnimator = true)
                interpolator = easing
                addUpdateListener {
                    pressure = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }
        fun drawCutout(canvas: Canvas) = paintCutout(canvas, this)

        override fun dispatchDraw(canvas: Canvas) {
            // Draw the cutout and live face as one plane. Leave the holder's hit
            // rectangle and the launch wave's own animation matrix untouched.
            val now = SystemClock.uptimeMillis()
            val depth = sink.depth(now)
            val tiltAmount = if (editing) 0f else pressure * (1f - depth)
            val transformed = tiltAmount > 0f || depth > 0f
            if (transformed) {
                canvas.save()
                canvas.translate(width * .5f, height * .5f)
                if (depth > 0f) {
                    val scale = 1f - .10f * depth
                    canvas.scale(scale, scale)
                }
                if (tiltAmount > 0f) {
                    val plane = requireNotNull(tilt)
                    plane.project(width, height, tiltAmount)
                    transform.setValues(plane.matrix)
                    canvas.concat(transform)
                }
                canvas.translate(width * -.5f, height * -.5f)
            }
            if ((getChildAt(0) as? StackFace)?.turning != true) drawCutout(canvas)
            // Widget content is provided by another app. Paint the same tile underneath it.
            if (widget) {
                // drawColor fills the clip, even when the widget is tilted.
                widgetFill.color = home.tileColor(accent)
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), widgetFill)
            }
            super.dispatchDraw(canvas)
            if (sink.changing(now)) postInvalidateOnAnimation()
            if (transformed) canvas.restore()
            else if (tracking && !editing && !held && !swiping && musicPress == null) canvas.drawColor(0x19000000)
        }
        private var initialScroll = 0
        private val held get() = hold.held
        private var tracking = false
        private var pressMode = TilePress.NORMAL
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
            if (!tracking || held || editing || pressMode != TilePress.NORMAL || !tile.stack || !isShown ||
                offset != initialScroll || !hasWindowFocus()) return@Runnable
            stackReady = true
            parent.requestDisallowInterceptTouchEvent(true)
        }
        private fun disarmStack() {
            removeCallbacks(armStack)
            if (!stackReady) return
            stackReady = false
        }
        fun menuKey() = if (tile.stack) (getChildAt(0) as? StackFace)?.key
            else tile.id.takeIf { tile.simple }

        private val hold = TileHold(this, valid = { afterPreview ->
            tracking && drag == null && sizing == null && exit == null && initialScroll == offset &&
                pressMode == TilePress.begin(editing, selected == tile.id) &&
                (!afterPreview || hasTileMenu(this))
        }) {
            disarmStack()
            clearTilt()
            cancelMusic()
            !editing && showTileMenu(this, menuKey())
        }

        init {
            isFocusable = true
            descendantFocusability = FOCUS_BLOCK_DESCENDANTS
            setOnClickListener {
                if (editing) finishEdit() else onOpen(tile, this)
            }
            setOnLongClickListener {
                // Keep a stationary hold under the finger even on the last visible row.
                toolsAtTop = raiseTools(top)
                edit(tile.id)
                true
            }
        }

        override fun onInterceptTouchEvent(event: MotionEvent) = editing || !widget

        // RemoteViews buttons and lists may own DOWN and disallow interception.
        // Watch the stream before it is dispatched, leaving normal gestures alone.
        private var widgetDown: MotionEvent? = null
        private fun holdDelay() = if (tile.stack) STACK_EDIT_MS
            else TilePress.firstDelay(ViewConfiguration.getLongPressTimeout())
        private val widgetHold = Runnable {
            val down = widgetDown ?: return@Runnable
            widgetDown = null
            clearTilt()
            try {
                if (editing || drag != null || sizing != null || !isShown || !hasWindowFocus() ||
                    offset != initialScroll) {
                    endDepth(false)
                    return@Runnable
                }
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

        private fun cancelWidgetHold(lift: Boolean = false) {
            val down = widgetDown ?: return
            removeCallbacks(widgetHold)
            widgetDown = null
            down.recycle()
            endDepth(lift)
            if (lift) liftTilt() else clearTilt()
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (widget) {
                val down = widgetDown
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        cancelWidgetHold()
                        clearTilt()
                        if (!editing && drag == null && sizing == null && event.pointerCount == 1) {
                            initialScroll = offset
                            widgetDown = MotionEvent.obtainNoHistory(event)
                            val delay = holdDelay()
                            startTilt(event, delay)
                            handler.postAtTime(widgetHold, event.downTime + delay)
                        }
                    }
                    MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> if (down != null) {
                        val moved = max(abs(event.rawX - down.rawX), abs(event.rawY - down.rawY)) > slop
                        when {
                            moved || offset != initialScroll || event.pointerCount != 1 -> cancelWidgetHold()
                            event.actionMasked == MotionEvent.ACTION_UP -> cancelWidgetHold(lift = true)
                            pressure > 0f -> tiltAt(event)
                        }
                    }
                    else -> cancelWidgetHold()
                }
            }
            return super.dispatchTouchEvent(event)
        }

        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            if (!hasWindowFocus) {
                cancelWidgetHold()
                clearTilt()
                endDepth(false)
                if (tracking && !swiping) releasePress()
            }
            super.onWindowFocusChanged(hasWindowFocus)
        }

        private fun beginPress(event: MotionEvent) {
            downX = event.rawX
            downY = event.rawY
            initialScroll = offset
            tracking = true
            hold.cancel()
            swiping = false
            pressMode = TilePress.begin(editing, selected == tile.id)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            // Keep empty widget padding eligible for a hold without opening "widget:<id>".
            if (widget && !editing) return true
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (drag != null || sizing != null) return false
                    clearTilt()
                    beginPress(event)
                    if (tile.stack) (getChildAt(0) as? StackFace)?.finishTurn()
                    if (pressMode.capturesDown) {
                        parent.requestDisallowInterceptTouchEvent(true)
                        // Keep direct repositioning, but a fresh stationary hold reopens the ring.
                        if (!hasTileMenu(this)) handler.postAtTime(hold, event.downTime + holdDelay())
                    } else if (editing) {
                        // Allow ScrollView to claim the gesture until a stationary hold.
                        handler.postAtTime(hold, event.downTime + pressMode.delay(holdDelay()))
                    } else {
                        val delay = holdDelay()
                        if (tile.stack) {
                            readyAt = event.eventTime + STACK_READY_MS
                            handler.postAtTime(armStack, readyAt)
                        }
                        handler.postAtTime(hold, event.downTime + delay)
                        musicPress = musicButtons()?.press(event.x,event.y)
                        if (musicPress == null) startTilt(event, delay)
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!tracking) return true
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    val moved = max(abs(dx), abs(dy)) > slop
                    if (!moved && pressure > 0f) tiltAt(event)
                    if (drag == null && (moved || swiping)) {
                        cancelMusic()
                        removeCallbacks(hold)
                        endDepth(held)
                        clearTilt()
                        if (pressMode.canDrag(held) && editing && selected == tile.id) {
                            animate().cancel()
                            drag = Drag(tile, downX, downY, initialScroll)
                            updateControls()
                            postOnAnimation(autoScroll)
                        } else if (swiping || (stackReady && event.eventTime >= readyAt)) {
                            if (!swiping) disarmStack()
                            val stack = getChildAt(0) as? StackFace
                            if (stack?.drag(event, dx, dy) == true) {
                                if (!swiping) {
                                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    invalidate()
                                }
                                swiping = true
                            } else releasePress() // unused axis belongs to the board/pager
                        } else {
                            if (held) dismissPreview()
                            releasePress()
                        }
                    }
                    if (drag != null) updateDrag(event.rawX, event.rawY)
                }
                MotionEvent.ACTION_UP -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    val distance = max(abs(dx), abs(dy))
                    val slide = tracking && (swiping || (stackReady && distance > slop && event.eventTime >= readyAt))
                    val click = tracking && pressMode.canTap(held) && drag == null && !slide && distance <= slop &&
                        pressMode == TilePress.begin(editing, selected == tile.id)
                    val button = musicPress
                    musicPress = null
                    if (drag != null) updateDrag(event.rawX, event.rawY)
                    releasePress(lift = click)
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
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                    if (held) dismissPreview()
                    if (swiping) (getChildAt(0) as? StackFace)?.cancelSwipe()
                    releasePress()
                    stopDrag(false)
                }
            }
            return true
        }

        fun cancelDragPress() {
            if (!tracking) return
            releasePress()
            // A cancelled drag may still have a finger down. Keep the rest of the stream here.
            parent?.requestDisallowInterceptTouchEvent(true)
        }

        private fun releasePress(lift: Boolean = false) {
            endDepth(lift || held)
            if (lift) liftTilt() else clearTilt()
            cancelMusic()
            disarmStack()
            tracking = false
            hold.cancel()
            invalidate()
            parent?.requestDisallowInterceptTouchEvent(false)
        }

        override fun onDetachedFromWindow() {
            sink.cancel()
            clearTilt()
            cancelWidgetHold()
            cancelMusic()
            disarmStack()
            tracking = false
            hold.cancel()
            if (hasTileMenu(this)) dismissTileMenu(fast = true)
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
        grid.placeHandles()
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
        holders[d.source.id]?.cancelDragPress()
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
        rebound.reset()
        resetFooter()
        dismissTileMenu(fast = true)
        // Neither a drag nor its pending resize may commit with the old screen's
        // raw coordinates, even if only the height changed while unfolding.
        if (drag != null || sizing != null) stopDrag(false)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        if (!hasWindowFocus) resetFooter()
        if (!hasWindowFocus) rebound.reset()
        if (!hasWindowFocus) dismissTileMenu(fast = true)
        if (!hasWindowFocus && (drag != null || sizing != null)) stopDrag(false)
        super.onWindowFocusChanged(hasWindowFocus)
    }

    override fun onDetachedFromWindow() {
        resetFooter()
        rebound.reset()
        dismissTileMenu(fast = true)
        dismissLayoutUndo()
        folderMotion?.end()
        editTransition?.end()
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
            contentDescription = tr("桌面设置")
            isFocusable = true
            setOnClickListener { onSettings() }
        }
        private val apps = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            isFocusable = true
            contentDescription = tr("所有应用")
            setOnClickListener { onApps() }
            addView(TextView(context).apply {
                text = tr("所有应用")
                fitLine(11, 17)
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                setTextColor(palette.foreground)
                setPadding(0, 0, dp(10), 0)
            }, LinearLayout.LayoutParams(0, FILL, 1f))
            addView(Symbol("apps"), LinearLayout.LayoutParams(dp(26), dp(26)))
        }
        fun footer(): List<View> = listOf(gear, apps)

        fun attachFooter(bar: FrameLayout) {
            bar.addView(gear, FrameLayout.LayoutParams(dp(46), FILL,
                Gravity.BOTTOM or Gravity.START).apply { marginStart = dp(7) })
            bar.addView(apps, FrameLayout.LayoutParams(dp(198), FILL,
                Gravity.BOTTOM or Gravity.END).apply { marginEnd = dp(16) })
        }

        private val empty = TextView(context).apply {
            text = tr("向左滑动，长按应用即可固定到开始屏幕")
            textSize = 16f
            setTextColor(palette.muted)
            gravity = Gravity.CENTER
        }
        private val remove = TileHandle(home, TileHandle.Action.REMOVE, roundHit = true).apply {
            contentDescription = tr("取消固定")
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
        private val resize = TileHandle(home, TileHandle.Action.RESIZE, roundHit = true).apply {
            contentDescription = tr("拖动调整大小，轻点选择预设尺寸")
            isFocusable = true
            translationZ = dp(6).toFloat()
            setOnClickListener { sizePicker() }
            setOnTouchListener { v, e -> sizeTouch(v, e) }
        }
        fun releaseSizeHandle() {
            resize.isPressed = false
            resize.parent?.requestDisallowInterceptTouchEvent(false)
        }
        private fun center(view: View) = RingPoint(
            (view.left - scroll.scrollX + view.width * .5f) / density,
            (view.top - scroll.scrollY + view.height * .5f) / density)
        fun removeCenter() = center(remove)
        fun resizeCenter() = center(resize)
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
        private var breakAt: FolderLayout? = null
        private var layoutSource: List<Tile>? = null
        private var bandStart = 0
        private var bandLength = 0
        private var reveal = 0
        var normalMaxScroll = 0
            private set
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
            val handles = if (editing && selected != null) VISIBLE else GONE
            remove.contentDescription = if (selected?.let { holders[it]?.tile?.stack } == true)
                tr("移除当前应用或取消固定聚合磁贴") else tr("取消固定")
            remove.visibility = if (sizing?.moved == true) GONE else handles
            resize.visibility = handles
            gear.visibility = if (editing && exit == null) GONE else VISIBLE
            apps.visibility = gear.visibility
            empty.visibility = if (tiles.isEmpty()) gear.visibility else GONE
        }

        fun updateControlAlpha() {
            remove.alpha = editProgress
            resize.alpha = editProgress
            val footerAlpha = exit?.fraction ?: if (editing) 0f else 1f
            gear.alpha = footerAlpha
            apps.alpha = footerAlpha
            empty.alpha = footerAlpha
        }

        fun col(x: Int) = margin + (x * step).roundToInt()
        fun row(y: Int) = topInset + (y * step).roundToInt()
        private fun View.exact(w: Int, h: Int) {
            measure(MeasureSpec.makeMeasureSpec(max(1, w), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(max(1, h), MeasureSpec.EXACTLY))
        }

        fun folderScroll(panel: FolderPanel, origin: Int): Int {
            if (panel.measuredWidth == 0 || viewport <= 0) return origin
            val safe = if (horizontal) 0 else home.boardControlsInset
            val last = bandStart + bandLength + margin - viewport
            return max(origin, last).coerceAtMost(bandStart - safe - dp(8)).coerceAtLeast(0)
        }

        fun desktopTarget(panel: FolderPanel, id: String, rawX: Float, rawY: Float): Tile {
            getLocationOnScreen(location)
            val x = rawX - location[0]
            val y = rawY - location[1]
            val below = (if (horizontal) x else y) > bandStart + bandLength
            val col = ((x - margin - (if (below && horizontal) bandLength else 0)) / step - 1).roundToInt()
            val row = ((y - topInset - (if (below && !horizontal) bandLength else 0)) / step - 1).roundToInt()
            // A drop on the title strip pins to the first vacancy.
            if (!horizontal && y in bandStart.toFloat()..(bandStart + panel.headerHeight).toFloat()) return Tile(id)
            return placement.clamp(Tile(id, x = col, y = row))
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = availableWidth
            val h = availableHeight
            val metrics = format.metrics(w, h, density, reserveFooter)
            margin = metrics.margin
            gap = metrics.gap
            topInset = if (horizontal || home.statusBarHidden) margin else dp(12)
            step = metrics.step
            val shown = visibleLayout
            val panel = inlineFolder
            var extra = 0
            if (panel != null) {
                val layout = breakAt?.takeIf { layoutSource === shown } ?:
                    FolderLayout(shown, panel.group, format.lanes, horizontal).also {
                        breakAt = it
                        layoutSource = shown
                    }
                bandStart = if (horizontal) col(layout.cut) else row(layout.cut)
                panel.anchor = if (horizontal) row(panel.group.y) - topInset + (panel.group.rows * step - gap) / 2f
                    else col(panel.group.x) - margin + (panel.group.cols * step - gap) / 2f
                val inset = if (reserveFooter) dp(format.footerDp) else 0
                panel.measurePanel(if (horizontal) h - inset - 2 * margin else w - 2 * margin, gap, step)
                bandLength = (if (horizontal) panel.measuredWidth else panel.measuredHeight) + gap
                reveal = (bandLength * panel.expansion).roundToInt()
                extra = reveal + (layout.extra * step * panel.expansion).roundToInt()
            } else {
                layoutSource = null
                breakAt = null
                bandLength = 0
                reveal = 0
            }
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
                normalMaxScroll = max(0, col(occupied) - gap + margin - w)
                setMeasuredDimension(max(w, col(colCount) - gap + margin + extra), h)
            } else {
                gear.exact(dp(46), dp(61))
                apps.exact(min(w - dp(65), dp(198)), dp(61))
                // Fade the footer into its normal row while the extra edit rows still exist.
                footerY = (if (tiles.isEmpty()) empty.measuredHeight else row(occupied) - gap) + extra
                normalMaxScroll = max(0, footerY - extra + dp(73) - h)
                setMeasuredDimension(w, if (editing) row(rowCount) - gap + dp(12) else footerY + dp(73))
            }
        }

        private fun View.at(x: Int, y: Int) {
            layout(x, y, x + measuredWidth, y + measuredHeight)
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            if (changed) rebound.reset()
            val panel = inlineFolder
            if (panel != null) {
                panel.at(if (horizontal) bandStart else margin, if (horizontal) topInset else bandStart)
                panel.reveal(reveal)
            }
            for ((_, v) in holders) {
                val t = v.tile
                val shift = breakAt?.shifts?.get(t.id)?.let {
                    reveal + (it * step * (panel?.expansion ?: 0f)).roundToInt()
                } ?: 0
                val x = col(t.x) + if (horizontal) shift else 0
                val y = row(t.y) + if (horizontal) 0 else shift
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
            placeHandles()
        }

        // Preserve the scroll position. Move only the controls if the toolbar or
        // the physical camera would cover a corner of the selected tile.
        fun placeHandles(preview: View? = null, barAbove: Boolean = toolsAtTop) {
            if (preview == null && !editing) return
            val active = preview ?: selected?.let { holders[it] } ?: return
            val side = remove.measuredWidth
            val moving = drag != null
            val panel = preview?.parent as? FolderPanel
            val left = if (moving) active.x.roundToInt() else (panel?.left ?: 0) + active.left
            val tileTop = if (moving) active.y.roundToInt() else (panel?.top ?: 0) + active.top
            val tiny = active !is Holder || active.tile.cols == 1 && active.tile.rows == 1
            remove.tileCenter = if (tiny) RingPoint(left + active.width * .5f, tileTop + active.height * .5f) else null
            resize.tileCenter = remove.tileCenter
            val top = scroll.scrollY
            if (preview == null && !moving && toolsAtTop && exit == null) {
                if (active.top - top < scroll.height - toolsHeight - side * 2) toolsAtTop = false
                positionTools()
            }
            val corner = left + active.width - dp(27)
            val x = if (moving) corner.coerceIn(scroll.scrollX, scroll.scrollX + (scroll.width - side).coerceAtLeast(0))
                else min(width - side, corner)
            val y = max(0, tileTop - dp(12))
            val bottom = tileTop + active.height - dp(30)
            if ((!moving && panel == null && !inView(active)) || sizing != null) {
                remove.at(x, y)
                resize.at(x, bottom)
                return
            }
            val bar = if (moving || (if (preview != null) barAbove else toolsAtTop)) 0 else toolsHeight
            val last = top + (scroll.height - bar - side).coerceAtLeast(0)
            val resizeY = bottom.coerceIn(top, last)
            val removeY = min(y, resizeY - side).coerceAtLeast(top)
            val crowded = resizeY - removeY < side
            val removeX = if (!crowded) x else if (x - side >= scroll.scrollX) x - side else x + side
            remove.at(avoidCamera(removeX, removeY, side), removeY)
            resize.at(avoidCamera(x, resizeY, side), resizeY)
        }

        private fun avoidCamera(x: Int, y: Int, side: Int): Int {
            if (android.os.Build.VERSION.SDK_INT < 28) return x
            val cutout = rootWindowInsets?.displayCutout ?: return x
            if (y - scroll.scrollY >= cutout.safeInsetTop) return x
            getLocationOnScreen(location)
            val left = x + location[0]
            val top = y + location[1]
            for (hole in cutout.boundingRects) {
                if (!hole.intersects(left, top, left + side, top + side)) continue
                val before = hole.left - side - dp(2)
                val after = hole.right + dp(2)
                val preferLeft = left - before <= after - left
                val minX = location[0] + scroll.scrollX
                val maxX = minX + scroll.width - side
                return (if (before >= minX && (preferLeft || after > maxX)) before else after)
                    .coerceIn(minX, maxX.coerceAtLeast(minX)) - location[0]
            }
            return x
        }

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            if (menuOnly && event.actionMasked == MotionEvent.ACTION_DOWN) return true
            val panel = inlineFolder ?: return false
            return event.actionMasked == MotionEvent.ACTION_DOWN && (folderMotion != null ||
                event.x < panel.left || event.x >= panel.right || event.y < panel.top || event.y >= panel.bottom)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!editing && inlineFolder == null && !menuOnly) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                }
                MotionEvent.ACTION_UP -> {
                    if (max(abs(downX - event.x), abs(downY - event.y)) <= slop) {
                        if (!dismissPreview()) {
                            if (inlineFolder != null) closeFolder() else finishEdit()
                        }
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
            pen.alpha = (pen.alpha * editProgress).roundToInt()
            for (y in rows) {
                for (x in cols) {
                    if (shown.any { x >= it.x && x < it.x + it.cols && y >= it.y && y < it.end }) continue
                    box.set(col(x) + 1f, row(y) + 1f, col(x + 1) - gap - 1f, row(y + 1) - gap - 1f)
                    canvas.drawRect(box, pen)
                }
            }
        }

        private var driftTime = 0.0
        private var driftAmount = 0f
        private var drifting = false

        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            super.onWindowFocusChanged(hasWindowFocus)
            if (editing) invalidate()
        }

        // Offset the complete rendered tile, including a widget or wallpaper,
        // without touching the drag translations, hit rectangle or grid geometry.
        override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
            if (driftAmount == 0f || child !is Holder || child.tile.id == selected || !inView(child))
                return super.drawChild(canvas, child, drawingTime)
            val path = child.drift
            canvas.save()
            canvas.translate(path.x(driftTime) * driftAmount, path.y(driftTime) * driftAmount)
            val result = super.drawChild(canvas, child, drawingTime)
            canvas.restore()
            drifting = true
            return result
        }

        override fun dispatchDraw(canvas: Canvas) {
            drifting = false
            driftAmount = 0f
            if (editing && driftSecond > 0L &&
                windowVisibility == VISIBLE && hasWindowFocus() && isShown) {
                // Let neighbours float throughout a drag. On exit shrink the last
                // drawn offset to zero instead of following another arc.
                if (exit == null) driftTime = (SystemClock.uptimeMillis() - driftStart) / driftSecond.toDouble()
                driftAmount = editProgress * density
            }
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
                    pen.alpha = (pen.alpha * editProgress).roundToInt()
                    pen.strokeWidth = 2f * density
                    canvas.drawRect(box, pen)
                }
            }
            drag?.merge?.let { dest ->
                val label = if (dest.folder) tr("松手加入文件夹") else tr("松手创建文件夹")
                val w = sizeInk.measureText(label) + dp(22)
                val x = (box.centerX() - w/2).coerceIn(scroll.scrollX.toFloat(), scroll.scrollX + (scroll.width - w).coerceAtLeast(0f))
                val y = if (box.top - dp(37) > scroll.scrollY) box.top - dp(37) else box.top + dp(4)
                sizeInk.color = 0xf2111111.toInt()
                canvas.drawRect(x, y, x + w, y + dp(32), sizeInk)
                sizeInk.color = Color.WHITE
                canvas.drawText(label, x + w/2, y + dp(21), sizeInk)
            }
            if (drag == null) super.dispatchDraw(canvas)
            if (drifting && exit == null) postInvalidateOnAnimation()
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
                "layout" -> {
                    c.drawRect(2f, 3f, 12f, 10f, ink)
                    c.drawRect(2f, 14f, 8f, 21f, ink)
                    c.drawRect(12f, 14f, 22f, 21f, ink)
                    path.reset()
                    path.moveTo(18.5f, 1.5f)
                    path.lineTo(20f, 5f)
                    path.lineTo(23f, 6.5f)
                    path.lineTo(20f, 8f)
                    path.lineTo(18.5f, 11.5f)
                    path.lineTo(17f, 8f)
                    path.lineTo(14f, 6.5f)
                    path.lineTo(17f, 5f)
                    path.close()
                    ink.style = Paint.Style.FILL
                    c.drawPath(path, ink)
                    ink.style = Paint.Style.STROKE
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
