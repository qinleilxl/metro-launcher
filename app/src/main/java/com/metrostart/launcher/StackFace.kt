package com.metrostart.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import kotlin.math.abs

/** Only the front tile is kept at rest. During a drag the adjacent real face shares its hinge. */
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
    private var commit = false
    var drawCutout: ((Canvas) -> Unit)? = null
    val turning get() = incoming != null

    init {
        addView(current, FILL, FILL)
        contentDescription = "聚合磁贴，${current.contentDescription}"
    }

    fun finishTurn() { settling?.end() }

    fun drag(vertical: Boolean, delta: Float): Boolean {
        val direction = Edge.pulled(vertical, delta)
        val next = cube.next(direction)
        if (next.isEmpty()) return false
        edge = direction
        if (incoming?.key != next) {
            incoming?.let { removeView(it) }
            incoming = make(next).also {
                addView(it, FILL, FILL)
                it.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
                it.layout(0, 0, width, height)
            }
            current.animate().cancel()
            current.rotationX = 0f
            (parent as? View)?.invalidate()
        }
        val extent = if (vertical) height else width
        fraction = if (ValueAnimator.areAnimatorsEnabled())
            (abs(delta) / extent.coerceAtLeast(1)).coerceAtMost(1f) else 0f
        invalidate()
        return true
    }

    fun settle(advance: Boolean) {
        if (!turning || settling != null) return
        commit = advance
        if (advance) {
            // Preserve the result if a package refresh replaces the view mid-settle.
            cube = cube.turn(edge)
            home.stackCubes[group.id] = cube
        }
        val target = if (commit) 1f else 0f
        val remaining = abs(target - fraction)
        if (remaining < .005f || !ValueAnimator.areAnimatorsEnabled()) {
            complete()
            return
        }
        settling = ValueAnimator.ofFloat(fraction, target).apply {
            duration = (75f + remaining * 155f).toLong()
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

    private fun complete() {
        val next = incoming ?: return
        settling = null
        incoming = null
        if (commit) {
            removeView(current)
            current = next
            contentDescription = "聚合磁贴，${current.contentDescription}"
            (parent as? View)?.contentDescription = contentDescription
        } else removeView(next)
        commit = false
        fraction = 0f
        current.invalidate()
        (parent as? View)?.invalidate()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        settling?.removeAllListeners()
        settling?.cancel()
        settling = null
        super.onDetachedFromWindow()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (turning) complete()
    }

    private fun panel(c: Canvas, face: TileFace, quad: FloatArray, darkness: Int) {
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
            p.project(width.toFloat(), height.toFloat(), edge, fraction)
            val first = if (edge.leading) next else current
            val second = if (edge.leading) current else next
            if (p.first[4] > .5f && p.first[5] > .5f) panel(canvas, first, p.first, p.firstShade)
            if (width - p.second[0] > .5f && height - p.second[1] > .5f)
                panel(canvas, second, p.second, p.secondShade)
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
