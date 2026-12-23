package com.metrostart.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import kotlin.math.abs

/** Keep just the front at rest. During a bend, both hinges share that face. */
internal class StackFace(private val home: HomeActivity, private val group: Tile) : FrameLayout(home) {
    private var cube = home.stackCubes[group.id]?.takeIf { it.layout == group.members } ?: StackCube(group.members)
    val key get() = cube.front
    private fun make(id: String) = TileFace(home, Tile(id, group.size))
    var current = make(key)
        private set
    private val packages = group.members.associateWith { if (it.isBlank()) null else home.catalog.find(it)?.statusKey }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val shade = Paint()
    private val projection = CubeProjection()
    private val transform = Matrix()
    private var incoming: TileFace? = null
    private var edge = Edge.BOTTOM
    private var fraction = 0f
    private var settling: ValueAnimator? = null
    private var swipe: StackSwipe? = null
    private var departing: TileFace? = null
    private var previousEdge = Edge.LEFT
    private var previousAmount = 0f
    private var corner: ValueAnimator? = null
    private var blend = 1f
    private val shown get() = if (swipe == null) fraction else fraction * blend
    var drawCutout: ((Canvas) -> Unit)? = null
    val turning get() = incoming != null

    init {
        addView(current, FILL, FILL)
        contentDescription = tr("聚合磁贴，{0}", current.contentDescription)
    }

    fun finishTurn() {
        if (turning || current.key != cube.front) complete()
    }

    private fun threshold(extent: Int) =
        (extent * .22f).coerceIn(home.dp(20).toFloat(), home.dp(44).toFloat())

    fun drag(event: MotionEvent, dx: Float, dy: Float): Boolean {
        val gesture = swipe ?: StackSwipe(cube, ViewConfiguration.get(context).scaledTouchSlop.toFloat(),
            threshold(width), threshold(height))
        // Android can batch several samples into a single MOVE. Keep the path
        // through the corner but only render once per event.
        if (swipe != null) for (i in 0 until event.historySize) {
            gesture.move(dx + event.getHistoricalX(i) - event.x, dy + event.getHistoricalY(i) - event.y)
        }
        if (!gesture.move(dx, dy)) return false
        swipe = gesture
        showSwipe(gesture)
        return true
    }

    fun release() {
        val gesture = swipe ?: return
        // Publish the final face even if a refresh detaches us during the animation.
        cube = gesture.result()
        home.stackCubes[group.id] = cube
        settle(gesture.advance)
    }

    fun cancelSwipe() {
        if (current.key == cube.front) settle(false) else finishTurn()
    }

    // All children have identical fixed bounds. Keep faces for this press only,
    // including those a reversal may need again, without remeasuring the board.
    private fun face(id: String): TileFace {
        for (i in 0 until childCount) {
            val child = getChildAt(i) as TileFace
            if (child.key == id) return child
        }
        val child = make(id)
        child.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addViewInLayout(child, -1, LayoutParams(FILL, FILL), true)
        child.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
        child.layout(0, 0, width, height)
        return child
    }

    private fun showSwipe(gesture: StackSwipe) {
        val nextEdge = gesture.edge
        val base = face(gesture.base.front)
        val next = face(gesture.base.next(nextEdge))
        val animate = ValueAnimator.areAnimatorsEnabled()
        val old = incoming
        if (old == null) {
            current.animate().cancel()
            current.rotationX = 0f
            (parent as? View)?.invalidate()
        } else if (nextEdge.vertical != edge.vertical && animate) {
            // Represent the same pose relative to the new front. A small
            // correction before the threshold keeps the original front.
            val amount = shown
            when (base) {
                old -> bend(current, edge.opposite, 1f - amount)
                current -> bend(old, edge, amount)
                else -> clearCorner() // Several corners in a batched MOVE.
            }
        } else if (base !== current) clearCorner()
        current = base
        incoming = next
        edge = nextEdge
        val extent = if (edge.vertical) height else width
        fraction = if (animate) (gesture.distance / extent.coerceAtLeast(1)).coerceAtMost(1f) else 0f
        invalidate()
    }

    private fun clearCorner() {
        corner?.cancel()
        corner = null
        departing = null
        blend = 1f
    }

    private fun bend(old: TileFace, side: Edge, amount: Float) {
        clearCorner()
        departing = old
        previousEdge = side
        previousAmount = amount
        // Animate only the handoff. The new angle still follows every MOVE.
        corner = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = (68f + amount * 40f).toLong()
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                blend = it.animatedValue as Float
                if (blend == 1f) departing = null
                invalidate()
            }
        }
        blend = 0f
        corner?.start()
    }

    private fun settle(advance: Boolean) {
        if (!turning || settling != null) return
        fraction = shown
        swipe = null
        val target = if (advance) 1f else 0f
        val remaining = abs(target - fraction)
        if ((remaining < .005f && departing == null) || !ValueAnimator.areAnimatorsEnabled()) {
            complete()
            return
        }
        settling = ValueAnimator.ofFloat(fraction, target).apply {
            duration = maxOf(if (departing != null) 110L else 75L, (75f + remaining * 155f).toLong())
            interpolator = DecelerateInterpolator(1.2f)
            addUpdateListener {
                fraction = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) { complete() }
            })
        }
        settling?.start()
    }

    private fun stopMotion() {
        swipe = null
        clearCorner()
        settling?.removeAllListeners()
        settling?.cancel()
        settling = null
    }

    private fun complete() {
        stopMotion()
        incoming = null
        fraction = 0f
        current = face(cube.front)
        for (i in childCount - 1 downTo 0) {
            val child = getChildAt(i)
            if (child !== current) removeViewInLayout(child)
        }
        current.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
        contentDescription = tr("聚合磁贴，{0}", current.contentDescription)
        (parent as? View)?.contentDescription = contentDescription
        current.invalidate()
        (parent as? View)?.invalidate()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        stopMotion()
        super.onDetachedFromWindow()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        finishTurn()
    }

    private fun panel(c: Canvas, face: TileFace, quad: FloatArray, darkness: Int) {
        // Cull edge-on and back-facing panels before applying the homography.
        if ((quad[2]-quad[0])*(quad[7]-quad[1]) - (quad[3]-quad[1])*(quad[6]-quad[0]) <= .5f) return
        if (!transform.setPolyToPoly(projection.source, 0, quad, 0, 4)) return
        c.save()
        c.concat(transform)
        c.clipRect(0, 0, width, height)
        drawCutout?.invoke(c)
        drawChild(c, face, drawingTime)
        if (darkness > 0) {
            shade.alpha = darkness
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), shade)
        }
        c.restore()
    }

    override fun dispatchDraw(canvas: Canvas) {
        val next = incoming
        if (next != null) {
            val p = projection
            val old = departing
            val residual = previousAmount * (1f - blend)
            if (old != null && residual > .001f) {
                if (edge.vertical) p.corner(width.toFloat(), height.toFloat(), previousEdge, residual, edge, shown)
                else p.corner(width.toFloat(), height.toFloat(), edge, shown, previousEdge, residual)
                panel(canvas, if (edge.vertical) old else next, p.first, p.firstShade)
                panel(canvas, if (edge.vertical) next else old, p.second, p.secondShade)
                panel(canvas, current, p.center, p.centerShade)
            } else {
                p.project(width.toFloat(), height.toFloat(), edge, shown)
                panel(canvas, if (edge.leading) next else current, p.first, p.firstShade)
                panel(canvas, if (edge.leading) current else next, p.second, p.secondShade)
            }
            return
        }

        super.dispatchDraw(canvas)
        // A tick marks the actual side of each neighbor. A dot replaces it for unread items.
        val unit = minOf(resources.displayMetrics.density, minOf(width, height) / 75f)
        for (side in Edge.entries) {
            val id = cube.at(side).ifEmpty { cube.back }
            if (id.isEmpty()) continue
            val pkg = packages[id]
            val notice = pkg != null && LiveFeed.badge(pkg, id == "phone").count > 0
            canvas.save()
            canvas.translate(width * .5f, height * .5f)
            canvas.rotate(when(side) { Edge.TOP -> 0f; Edge.BOTTOM -> 180f; Edge.LEFT -> 270f; Edge.RIGHT -> 90f })
            canvas.translate(0f, -(if (side.vertical) height else width) * .5f + 3f * unit)
            if (notice) {
                ink.alpha = 210
                canvas.drawCircle(0f, 0f, 1.45f * unit, ink)
            } else {
                val length = 3f * unit
                val r = maxOf(.5f, .5f * unit)
                ink.alpha = 52
                canvas.drawRoundRect(-length, -r, length, r, r, r, ink)
            }
            canvas.restore()
        }
    }
}
