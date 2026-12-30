package com.metrostart.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.widget.FrameLayout
import android.widget.TextView
import com.metrostart.launcher.WindowTaskPolicy.Check
import com.metrostart.launcher.WindowTaskPolicy.Missing

internal enum class StageResult { READY, FAILED }

/** A texture belongs to a visible pane; a virtual display belongs to the longer app session.
 * Reattaching a hidden pane must not relaunch its app or lose its navigation stack. */
internal class WindowCanvas(
    context: Context, private val bridge: WindowBridge, val component: String,
    private val onEmpty: () -> Unit, private val split: Boolean = false,
    private val onSelection: (() -> Unit)? = null,
    private val onStageResult: ((StageResult) -> Unit)? = null, private val focused: () -> Unit = {}
) : FrameLayout(context), TextureView.SurfaceTextureListener {
    private var texture = newTexture()
    private var resizeFrame = if (split) StageResizeFrame(texture, ::invalidate) else null
    val dividerPreview = if (split) DividerPreview(this, component) else null
    private val returnFrame = if (split) StageReturnFrame(this) else null
    private var reattached = false
    private var onWake: Runnable? = null
    private val status = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        textSize = 15f
        pad(14, 6)
        text = tr("正在打开…")
    }
    private var scheduled = false
    private var lastResize = 0L
    private var imeInset = 0
    // Includes the final size if UP or CANCEL races an in-flight resize.
    private var divider: WindowResize.DividerMotion? = null
    private val liveDivider get() = divider != null
    private var lastDividerFrame = -1L
    private var appliedScale = 1f
    private val applySize = Runnable {
        scheduled = false
        update()
    }
    @Volatile private var generation = 0
    private val interaction = (context as? SplitActivity)?.interaction ?: WindowInteraction().apply { resume() }
    private var applied: WindowSizing.Buffer? = null
    private var requested: WindowSizing.Buffer? = null
    private var warned = false
    private var failure: String? = null
    private val failed get() = failure != null
    @Volatile private var activityCheck = 0
    var opened = false
        private set
    private var reason = Check.CONTENT
    private var checkedSelection = false
    private var suspended = false
    @Volatile private var disposed = false
    // Accessed only from the bridge worker.
    private var display = 0
    private var playbackPending = false
    private var attached: SurfaceTexture? = null
    private var actual: WindowSizing.Buffer? = null

    // Watch only the virtual display of this pane. The host tablet's own
    // rotation and other apps' orientation preferences must stay untouched.
    private val displays by lazy { context.getSystemService(DisplayManager::class.java) }
    private var visibleDisplay = 0
    private var orientation = WindowResize.Orientation()
    private val portraitFit get() = tabletPane && orientation.portrait
    private var watchingDisplay = false
    private var rotatedStage = false
    val stagePortraitWidth: Int get() {
        val full = stageBuffer ?: return 0
        return if (rotatedStage) (stageHeight * full.height + full.width - 1) / full.width else 0
    }
    private val displayChanges = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) {
            if (!watchingDisplay || id != visibleDisplay || id <= 0) return
            val screen = displays.getDisplay(id) ?: return
            val turned = WindowResize.swappedAxes(screen.rotation)
            // A forced quarter turn reveals the activity's preferred shape.
            // Keep it after fitting; a second turn (e.g. fullscreen video)
            // can change it back. Never infer a lock just from a narrow pane.
            val mode = screen.mode
            val landscape = mode.physicalWidth > mode.physicalHeight
            if (tabletPane) {
                if (orientation.update(turned, landscape)) requestLayout()
            } else {
                val portrait = turned && landscape && (stageBuffer?.let { it.width > it.height } == true)
                if (rotatedStage != portrait) {
                    rotatedStage = portrait
                    requestLayout()
                }
            }
        }
    }
    private fun watchDisplay() {
        val watch = !disposed && (tabletPane || stageBuffer != null)
        if (watch != watchingDisplay) {
            watchingDisplay = watch
            if (watch) displays.registerDisplayListener(displayChanges, handler)
            else displays.unregisterDisplayListener(displayChanges)
        }
        rotatedStage = false
        if (watch) displayChanges.onDisplayChanged(visibleDisplay)
    }
    var tabletPane = false
        set(value) {
            if (field == value) return
            field = value
            resizeFrame?.clear()
            if (!value) orientation = WindowResize.Orientation()
            watchDisplay()
            forceLayout()
        }

    var stackLimit: WindowSizing.Buffer? = null
        set(value) {
            if (field != value) resizeFrame?.clear()
            field = value
        }
    var stageHeight = 0
    var stageBuffer: WindowSizing.Buffer? = null
        set(value) {
            if (field == value) return
            resizeFrame?.clear()
            if (value == null) imeInset = 0
            field = value
            watchDisplay()
        }
    var floatingScreen: WindowSizing.Screen? = null
    var stageLabel: String = component.substringBefore('/')
        set(value) {
            if (field == value) return
            field = value
            if (failed && inStage) showRetryLabel()
        }
    private val inStage get() = onRail || stageBuffer != null
    // A rail card uniformly scales the same full-size surface as the main pane.
    var retainedPreview: WindowSizing.Buffer? = null
    var onRail = false
        set(value) {
            if (field == value) return
            val promoted = field && !value
            field = value
            imeInset = 0
            // Invalidate the old role's pending confirmation before waiting for
            // measurement or IPC. A result from a preview cannot evict the main app.
            cancelCheck()
            reason = reason.onLayoutChange(Check.LAYOUT)
            resizeFrame?.clear()
            if (promoted && failed) return reopen()
            if (failed) showRetryLabel()
            // Equal buffer dimensions need no resize IPC, but still need a check.
            if (opened && !suspended) checkActivity()
            refresh()
        }

    fun dragDivider(motion: WindowResize.DividerMotion?) {
        if (motion != null) {
            divider = motion
            lastDividerFrame = -1L
            resizeFrame?.clear()
            if (tabletPane && opened && !suspended) resizeFrame?.sampleEdge()
        }
        resizing = motion != null
    }

    var resizing = false
        set(value) {
            if (field == value) return
            field = value
            if (!value) refresh()
        }

    var preview = false
        set(value) {
            if (field == value) return
            field = value
            if (value) resizeFrame?.clear()
            cancelResize()
            requestLayout()
        }

    private fun newTexture() = TextureView(context).apply {
        pivotX = 0f
        pivotY = 0f
        surfaceTextureListener = this@WindowCanvas
        setOnTouchListener { _, event -> touch(event) }
    }

    init {
        setBackgroundColor(0xff171717.toInt())
        addView(texture, FILL, FILL)
        addView(status, FILL, FILL)
    }

    // TextureView automatically changes the producer's default size when laid
    // out. Keep it at the committed pixel size, independent of the moving pane.
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        // Once opened, the texture is the sole visible child. Do not ask it to
        // resize to the moving bounds and then undo that measurement every frame.
        if (status.visibility == GONE && MeasureSpec.getMode(widthSpec) == MeasureSpec.EXACTLY &&
            MeasureSpec.getMode(heightSpec) == MeasureSpec.EXACTLY) {
            setMeasuredDimension(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec))
        } else super.onMeasure(widthSpec, heightSpec)
        val size = applied ?: requested ?: targetSize(measuredWidth, measuredHeight) ?: return
        texture.measure(MeasureSpec.makeMeasureSpec(size.width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(size.height, MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        // Blend transparent resize edges against the pane, never the wallpaper.
        val opaque = !tabletPane && stackLimit == null
        if (texture.isOpaque != opaque) texture.isOpaque = opaque
        super.onLayout(changed, left, top, right, bottom)
        val from = applied ?: requested
        val to = if (split) targetSize(width, height) else null
        val full = stageBuffer
        val scale = when {
            tabletPane -> WindowResize.tabletScale(width, height, texture.width, texture.height, portraitFit,
                if (applied != null && from != to) texture.width * appliedScale else 0f)
            rotatedStage -> WindowResize.scale(width, (height - imeInset).coerceAtLeast(1),
                texture.width, texture.height, true)
            full != null && texture.width == full.width -> WindowResize.stageScale(width, stageHeight, full)
            retainedPreview != null || full != null || floatingScreen != null ->
                WindowResize.scale(width, height, texture.width, texture.height, false)
            !preview && stackLimit != null -> WindowResize.widthScale(width, texture.width)
            from != null && to != null -> WindowResize.splitScale(width, height, from, to)
            else -> WindowResize.scale(width, height, texture.width, texture.height, preview)
        }
        texture.scaleX = scale
        texture.scaleY = scale
        val offset = (width - texture.width * scale) * .5f
        texture.translationX = when {
            portraitFit || rotatedStage -> offset
            inStage || floatingScreen != null -> minOf(0f, offset)
            else -> 0f
        }
        update()
    }

    private var turnFrame: Bitmap? = null
    var railOnRight = false
    private var progress = 0f
    private val projection = Matrix()
    private val values = FloatArray(9)
    private val page = Rect()
    private val ink = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    fun turn(previous: Bitmap?, fraction: Float) {
        turnFrame = previous
        progress = fraction
        invalidate()
    }

    private fun project(canvas: Canvas, outgoing: Boolean) {
        StageTurn.project(width, height, progress, outgoing, values, railOnRight)
        projection.setValues(values)
        canvas.save()
        canvas.concat(projection)
        canvas.clipRect(page)
    }

    private fun shade(canvas: Canvas, angle: Float) {
        ink.alpha = (82f * angle * angle).toInt()
        canvas.drawRect(page, ink)
        ink.alpha = 255
        canvas.restore()
    }

    override fun dispatchDraw(canvas: Canvas) {
        val previous = turnFrame
        val fitHeight = if (rotatedStage) (height - imeInset).coerceAtLeast(1) else null
        if (previous == null || stageBuffer == null || onRail) {
            super.dispatchDraw(canvas)
            resizeFrame?.draw(canvas, width, height, fitHeight, liveDivider && !portraitFit)
            returnFrame?.draw(canvas, texture)
            dividerPreview?.draw(canvas)
            return
        }
        // Keep the two independent pages inside the main pane. The outer
        // clip also protects the divider and the live rail during translation.
        page.set(0, 0, width, height)
        canvas.save()
        canvas.clipRect(page)
        project(canvas, outgoing = false)
        super.dispatchDraw(canvas)
        resizeFrame?.draw(canvas, width, height, fitHeight)
        returnFrame?.draw(canvas, texture)
        shade(canvas, 1f - progress)
        project(canvas, outgoing = true)
        canvas.drawBitmap(previous, null, page, ink)
        shade(canvas, progress)
        canvas.restore()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // The IME changes the clip independently of the virtual display.
        // Retain its cover through the layout that commits the new height.
        if (!tabletPane && (w != oldw || (h != oldh && stackLimit == null && stageBuffer == null))) resizeFrame?.clear()
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) = update()

    fun prepareStackDrag() {
        if (stackLimit != null && opened && !suspended) resizeFrame?.sampleEdge()
    }

    // The visible part of a workbench app changes, but its host always
    // occupies the original pane, including behind the moving IME.
    fun stageKeyboard(inset: Int, moving: Boolean) {
        resizeFrame?.keyboardMoving(moving)
        if (imeInset == inset) return
        imeInset = inset
        requestLayout()
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
        if (surface === texture.surfaceTexture && surface.timestamp > 0L) onWake?.let {
            removeCallbacks(it)
            onWake = null
            postOnAnimation(it)
            return
        }
        if (surface !== texture.surfaceTexture || requested?.height != texture.height || requested?.width != texture.width) return
        // A static app can post its only frame before the attach IPC returns.
        // The task check still has to succeed before this frame becomes visible.
        // TextureView also reports updates for an empty, just-created layer.
        // Only a latched buffer has a producer timestamp.
        if (!suspended && returnFrame?.showing == true) returnFrame.presented(surface.timestamp)
        if (applied == requested) {
            resizeFrame?.presented(surface)
            if (dividerPreview?.visible == true) dividerPreview.presented(surface.timestamp)
        }
    }
    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {}

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        detachOutput(surface)
        return true
    }

    private fun stableStage() = inStage && opened && !failed && !resizing && texture.isAvailable &&
        applied != null && applied == requested

    fun prepareReturn() {
        if (!disposed && !suspended && stableStage()) returnFrame?.capture(texture, onRail)
    }

    fun discardUnusedFrame(force: Boolean = false) {
        if (force || returnFrame?.showing != true) returnFrame?.clear()
    }

    // Leave the display and its navigation stack in the engine. Queue the
    // disconnect before the next board opens any new windows, even if Android
    // hasn't yet removed this TextureView from the old layout.
    fun parkForSwitch(): Boolean {
        if (disposed || failed) return false
        suspendOutput(true, retain = true, pausePlayback = true)
        return true
    }

    // Preserve the task and its return frame, but switch off the display even
    // when Android leaves our TextureView alive. Players without a MediaSession
    // can then pause through their own activity lifecycle.
    fun suspendOutput(value: Boolean, retain: Boolean = false, pausePlayback: Boolean = false) {
        if (disposed || (suspended == value && (!value || retain))) return
        val pause = value && !suspended && pausePlayback
        suspended = value
        if (!value) {
            if (inStage && reason == Check.RESTORE) returnFrame?.show(texture)
            else returnFrame?.clear()
            refresh()
            // Reusing an unchanged surface skips update()'s completion callback.
            if (opened && applied != null && applied == requested) checkActivity()
            return
        }
        val remember = retain && stableStage()
        if (pause || remember) bridge.enqueue { remote ->
            if (disposed || display <= 0) return@enqueue
            // Pause before detach can change the reported playback state.
            // A previous engine may not implement the new transaction yet.
            if (pause) playbackPending = runCatching { remote.setStagePlaybackPaused(display, true) }
                .getOrDefault(false)
            if (remember && attached != null) remote.isEmpty(display)
        }
        if (!retain || failed || !opened) returnFrame?.clear()
        texture.surfaceTexture?.let(::detachOutput)
    }

    private fun detachOutput(surface: SurfaceTexture) {
        reattached = true
        onWake?.let { removeCallbacks(it) }
        onWake = null
        imeInset = 0
        divider = null
        dividerPreview?.clear()
        resizeFrame?.clear()
        cancelResize()
        cancelCheck()
        if (split && opened) reason = reason.onLayoutChange(Check.RESTORE)
        ++generation
        requested = null
        applied = null
        if (disposed || bridge.closed) return
        bridge.enqueue { remote ->
            if (attached === surface) {
                remote.attach(display, null)
                attached = null
            }
        }
    }

    private fun cancelResize() {
        removeCallbacks(applySize)
        scheduled = false
    }

    fun refresh() {
        cancelResize()
        requestLayout()
    }

    private fun targetSize(w: Int, h: Int): WindowSizing.Buffer? {
        if (onRail) return retainedPreview
        stageBuffer?.let { full ->
            if (rotatedStage) return WindowResize.rotatedStageSize(h, imeInset, full)
            return WindowResize.stageSize(w, h, imeInset, full)
        }
        val dpi = resources.displayMetrics.densityDpi
        if (portraitFit && w >= h) return WindowResize.portraitBuffer(h, dpi)
        stackLimit?.let { return WindowResize.stackSize(w, h, it) }
        floatingScreen?.let { return it.buffer(dpi) }
        return WindowSizing.buffer(w, h, dpi, split = split)
    }

    private fun update() {
        if (preview || suspended || disposed || failed || bridge.closed || !texture.isAvailable) return
        val target = texture.surfaceTexture ?: return
        val size = targetSize(width, height) ?: return
        val now = SystemClock.uptimeMillis()
        val burst = divider?.remaining(now) ?: 0L
        if (burst > 0 && applied != null && size != applied) dividerPreview?.show()
        if (scheduled || requested != applied) return
        // Keep moving the pane every frame. Only a fast burst defers the
        // display transaction. Stopping mid-gesture flushes it automatically.
        if (resizing && burst > 0 && dividerPreview?.visible == true) {
            scheduled = true
            postDelayed(applySize, burst)
            return
        }
        val basis = stageBuffer
        val stack = stackLimit
        if (size == requested) {
            dividerPreview?.ready()
            if (!resizing) divider = null
            return
        }
        // TextureView also calls onSurfaceTextureUpdated for a size change
        // with no new pixels. Only a different producer timestamp counts.
        val frame = if (liveDivider) target.timestamp else -1L
        val delay = WindowResize.delay(resizing && applied != null, now, lastResize, liveDivider,
            waitingForFrame = liveDivider && frame == lastDividerFrame)
        if (delay > 0) {
            scheduled = true
            postDelayed(applySize, delay)
            return
        }
        val heightOnly = (stack != null || basis != null) &&
            applied?.let { it.width == size.width && it.dpi == size.dpi && it.height != size.height } == true
        val cover = when {
            applied == null -> null
            liveDivider -> null
            rotatedStage && applied?.height == size.height -> StageResizeFrame.Kind.IME
            portraitFit -> StageResizeFrame.Kind.PORTRAIT
            tabletPane -> StageResizeFrame.Kind.TABLET
            heightOnly && stack != null -> StageResizeFrame.Kind.STACK
            heightOnly -> StageResizeFrame.Kind.IME
            else -> null
        }
        if (cover != null && resizeFrame?.prepare(size, cover, ::update) == false) return
        if (liveDivider) dividerPreview?.submitted(frame)
        lastResize = now
        lastDividerFrame = frame
        cancelCheck()
        if (inStage && reason == Check.CONTENT) reason = Check.LAYOUT
        val ticket = ++generation
        requested = size
        // By the time the binder call returns, the divider may be dozens of
        // pixels further along. Use the scale for the submitted bounds.
        val submittedScale = WindowResize.scale(width, height, size.width, size.height, portraitFit)
        // TextureView sets the new buffer size when we commit the resized
        // display. Do not resize its producer ahead of the virtual display.
        if (applied == null || (cover == null && !liveDivider && stack == null))
            target.setDefaultBufferSize(size.width, size.height)
        // An attached display only needs resize(), no replacement surface.
        val output = if (applied == null) Surface(target) else null
        val fromRail = onRail
        bridge.enqueue { remote ->
            val error = try {
                // Detaching invalidates work still queued behind other panes.
                // Do not briefly reconnect a suspended window before its detach.
                if (disposed || bridge.closed || ticket != generation || output?.isValid == false) return@enqueue
                if (display == 0) {
                    val starter = context.windowStarter(component) { !disposed && !bridge.closed }
                    val id = remote.open(component, output, size.width, size.height, size.dpi, split, starter)
                    if (id > 0) {
                        display = id
                        attached = target
                        actual = size
                    }
                    id
                } else {
                    val crossing = attached !== target && WindowResize.changesAxes(actual, size)
                    if (attached !== target && output != null && remote.attach(display, output)) attached = target
                    if (crossing && attached === target) {
                        // Wake the old display before changing its axes. If both
                        // operations are batched while OFF, Android 14 can keep
                        // the previous rotation even for a portrait-only app.
                        bridge.publish {
                            if (disposed || ticket != generation || suspended) return@publish
                            val resume = Runnable {
                                if (disposed || ticket != generation || suspended) return@Runnable
                                onWake = null
                                requested = applied
                                update() // use the latest bounds, not the original request
                            }
                            onWake = resume
                            postDelayed(resume, 320L) // static apps may have already drawn
                        }
                        return@enqueue
                    }
                    if (actual != size && remote.resize(display, size.width, size.height, size.dpi)) actual = size
                    if (attached === target && actual == size) display else IWindowEngine.BAD_DISPLAY
                }
            } finally {
                output?.release()
            }
            bridge.publish {
                if (disposed || ticket != generation) return@publish
                if (error > 0) {
                    opened = true
                    applied = size
                    appliedScale = submittedScale
                    if (resizing && divider?.fast(SystemClock.uptimeMillis()) == false) dividerPreview?.ready()
                    visibleDisplay = error
                    if (watchingDisplay) displayChanges.onDisplayChanged(error)
                    status.visibility = GONE
                    // Pick up the latest layout, including an UP or CANCEL
                    // that arrived while this operation was in flight.
                    requestLayout()
                    checkActivity()
                } else if (inStage && reason == Check.RESTORE && error == IWindowEngine.BAD_DISPLAY) {
                    reopen()
                } else if (!onRail && inStage && reason == Check.LAYOUT &&
                    (fromRail && error == IWindowEngine.START_FAILED ||
                        output == null && error == IWindowEngine.BAD_DISPLAY)) {
                    // A tap can overtake a failed preview launch, or the existing
                    // display may reject the requested main-window dimensions.
                    reopen()
                } else {
                    showFailure(when (error) {
                        IWindowEngine.NO_APP -> tr("应用不可用或已在其他窗口打开")
                        IWindowEngine.UNSUPPORTED -> tr("当前系统不支持此窗口操作")
                        IWindowEngine.SERVICE_ERROR -> tr("窗口服务异常，请重新打开窗口")
                        IWindowEngine.LOCKED -> tr("请解锁并切回当前用户后重试")
                        IWindowEngine.INPUT_DENIED -> deniedMessage()
                        else -> tr("无法在虚拟屏幕打开此应用")
                    })
                }
            }
        }
    }

    private var projectionAtDown: WindowResize.Projection? = null
    private var marginGesture = false

    private fun touch(event: MotionEvent): Boolean {
        val size = applied ?: return true
        val session = interaction.session
        if (session == null && event.actionMasked == MotionEvent.ACTION_DOWN) return true
        if (disposed || suspended || bridge.closed || preview || resizing || returnFrame?.showing == true ||
            dividerPreview?.visible == true || size != requested ||
            texture.width != size.width || texture.height != size.height) return true
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            // The workbench and floating windows keep the host aspect ratio.
            // A portrait-only activity can rotate their virtual display too,
            // even without the tablet resize listener. Freeze for this gesture.
            val rotation = if (visibleDisplay > 0) displays.getDisplay(visibleDisplay)?.rotation else null
            val turned = rotation?.let(WindowResize::swappedAxes) ?: orientation.rotated
            projectionAtDown = if (turned) WindowResize.Projection(size.width, size.height) else null
            marginGesture = projectionAtDown?.contains(event.x, event.y) == false
        }
        if (marginGesture) return true
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            if (resizeFrame?.preparing != true) resizeFrame?.clear()
            cancelCheck()
            if (reason == Check.BACK) reason = Check.CONTENT
            focused()
        }
        if (event.actionMasked == MotionEvent.ACTION_UP ||
            (event.actionMasked == MotionEvent.ACTION_CANCEL && inStage)) checkActivity()
        val stageDown = inStage && event.actionMasked == MotionEvent.ACTION_DOWN
        val ticket = generation
        val mapped = MotionEvent.obtainNoHistory(event)
        projectionAtDown?.let { fit ->
            mapped.transform(Matrix().apply {
                setTranslate(-fit.left, -fit.top)
                postScale(1f / fit.scale, 1f / fit.scale)
            })
        }
        bridge.enqueue { remote ->
            try {
                if (disposed || bridge.closed || ticket != generation || display <= 0 || actual != size) return@enqueue
                if (!interaction.accepts(session)) {
                    // Never request task focus for a late DOWN. End any gesture
                    // already accepted by the engine without committing a tap.
                    if (mapped.actionMasked == MotionEvent.ACTION_DOWN) return@enqueue
                    mapped.action = MotionEvent.ACTION_CANCEL
                }
                if (!remote.touch(display, mapped) && ticket == generation && interaction.accepts(session)) {
                    // A task reclaimed while idle cannot receive DOWN. Do not
                    // mistake this for a denied input permission or an app exit.
                    if (stageDown && remote.isEmpty(display)) bridge.publish {
                        if (!disposed && ticket == generation && inStage && reason == Check.CONTENT) {
                            reason = Check.LAYOUT
                            checkActivity()
                        }
                    } else inputDenied()
                }
            } finally { mapped.recycle() }
        }
        return true
    }

    private fun deniedMessage() = if (context.deviceFamily == DeviceFamily.XIAOMI)
        tr("系统拒绝触控。小米设备请检查「USB 调试（安全设置）」。")
    else tr("系统拒绝触控，请尝试全屏打开应用。")

    private fun inputDenied() = bridge.publish {
        if (!disposed && !warned) {
            warned = true
            context.toast(deniedMessage())
        }
    }

    fun back() {
        val session = interaction.session ?: return
        val ticket = generation
        resizeFrame?.clear()
        returnFrame?.clear()
        if (disposed || applied == null) return
        reason = Check.BACK
        bridge.enqueue {
            if (!disposed && !bridge.closed && display > 0 && ticket == generation &&
                interaction.accepts(session) && !it.back(display)) inputDenied()
        }
        checkActivity()
    }

    // A root Back or an in-app link can finish the only activity on this display.
    // Confirm twice around transitions. Do not poll hidden or idle windows.
    private val check = Runnable { probe(activityCheck, 0) }
    private fun cancelCheck() {
        activityCheck++
        removeCallbacks(check)
    }

    fun pauseChecks() = cancelCheck()

    fun resumeChecks() {
        discardUnusedFrame()
        if (opened && applied != null && applied == requested) checkActivity()
    }

    private fun checkActivity() {
        cancelCheck()
        if (suspended || disposed || interaction.session == null) return
        if (inStage && reason == Check.RESTORE) check.run() else postDelayed(check, 650L)
    }

    private fun probe(ticket: Int, attempt: Int, followUp: Boolean = false) {
        if (disposed || suspended || !isAttachedToWindow || activityCheck != ticket) return
        val inspect = !checkedSelection && onSelection != null
        val workspace = if (inStage && reason == Check.RESTORE)
            (context as? SplitActivity)?.taskId else null
        bridge.enqueue { remote ->
            if (disposed || display <= 0 || activityCheck != ticket) return@enqueue
            val missing = remote.isEmpty(display)
            val moved = missing && workspace != null && activityCheck == ticket &&
                runCatching { remote.restoreTask(display, workspace) }.getOrDefault(false)
            if (moved) Log.i("MetroWindows", "Restored existing workspace task on display $display")
            val empty = missing && !moved
            // Reattachment alone is insufficient: the original task may have
            // moved to the phone, or this canvas may have been parked again.
            if (!empty && playbackPending && activityCheck == ticket && !disposed && attached != null) {
                playbackPending = false
                runCatching { remote.setStagePlaybackPaused(display, false) }
            }
            // The launcher activity can briefly be on top before a vendor
            // displays the chooser. Inspect once after the transition settles.
            val picker = inspect && !empty && remote.needsSelection(display)
            bridge.publish {
                if (disposed || suspended || !isAttachedToWindow || ticket != activityCheck) return@publish
                val delay = if (workspace != null) WindowTaskPolicy.restoreDelay(attempt)
                    else if (attempt == 0) 500L else null
                when {
                    !empty -> {
                        returnFrame?.confirmed(moved || attempt > 0 || reattached)
                        reattached = false
                        checkedSelection = true
                        if (picker && onRail && reason == Check.RETRY) {
                            // A background retry must not promote a system chooser
                            // over the user's current app. Leave selection to a tap.
                            showFailure(tr("无法在虚拟屏幕打开此应用"))
                        } else if (picker) {
                            reason = Check.CONTENT
                            onSelection()
                        } else if (!followUp && inStage && (reason == Check.LAYOUT || reason == Check.RETRY)) {
                            // A splash activity may outlive the initial check but
                            // exit when its replacement receives the new bounds.
                            postDelayed({ probe(ticket, 0, followUp = true) }, 950L)
                        } else {
                            reason = Check.CONTENT
                            onStageResult?.invoke(StageResult.READY)
                        }
                    }
                    delay != null -> postDelayed({ probe(ticket, attempt + 1, followUp) }, delay)
                    else -> when (reason.missing(inStage, onRail)) {
                        Missing.CLOSE -> onEmpty()
                        Missing.REOPEN -> {
                            Log.i("MetroWindows", "Task missing after $reason, reopening at current size")
                            reopen()
                        }
                        Missing.KEEP -> {
                            Log.i("MetroWindows", "Task missing after $reason, keeping workspace slot")
                            showFailure(tr("无法在虚拟屏幕打开此应用"))
                        }
                    }
                }
            }
        }
    }

    private fun showRetryLabel() {
        val message = failure ?: return
        // Full errors are unreadable on a narrow card. Keep the title
        // and retry action visible there, with the detail on the main view.
        val compact = onRail
        status.pad(if (compact) 4 else 14, 6)
        status.setAutoSizeTextTypeUniformWithConfiguration(9, if (compact) 13 else 15,
            1, TypedValue.COMPLEX_UNIT_SP)
        status.text = listOfNotNull(stageLabel, message.takeUnless { compact }, tr("点按打开")).joinToString("\n")
    }

    private fun showFailure(message: String) {
        dividerPreview?.clear()
        cancelCheck()
        returnFrame?.clear()
        resizeFrame?.clear()
        failure = message
        applied = null
        if (inStage) {
            opened = false
            status.setBackgroundColor(0xff202527.toInt())
            showRetryLabel()
            status.press { if (failed && !disposed && !suspended) reopen() }
        } else status.text = message
        status.visibility = VISIBLE
        if (inStage) {
            // A retained card doesn't need an empty full-size virtual display.
            releaseDisplay()
            onStageResult?.invoke(StageResult.FAILED)
        }
    }

    // Reopen the same component and profile once, after its new role is measured.
    private fun reopen() {
        cancelCheck()
        reason = Check.RETRY
        failure = null
        opened = false
        checkedSelection = false
        ++generation
        applied = null
        requested = null
        status.text = tr("正在打开…")
        status.visibility = VISIBLE
        releaseDisplay()
        // Display teardown in SurfaceFlinger is asynchronous. Reusing its
        // queue here can disconnect the new producer and freeze the old frame.
        // A normal exchange never replaces either the display or the texture.
        resizeFrame?.clear()
        texture.surfaceTextureListener = null
        removeView(texture)
        texture = newTexture()
        resizeFrame = if (split) StageResizeFrame(texture, ::invalidate) else null
        addView(texture, 0, LayoutParams(FILL, FILL))
        refresh()
    }

    private fun releaseDisplay() {
        visibleDisplay = 0
        rotatedStage = false
        orientation = WindowResize.Orientation()
        bridge.enqueue {
            if (display > 0) it.close(display)
            display = 0
            playbackPending = false
            actual = null
            attached = null
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        dividerPreview?.clear()
        tabletPane = false
        watchDisplay()
        returnFrame?.clear()
        resizeFrame?.clear()
        cancelCheck()
        cancelResize()
        releaseDisplay()
    }
}
