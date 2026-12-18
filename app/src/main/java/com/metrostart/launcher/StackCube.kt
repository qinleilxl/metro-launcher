package com.metrostart.launcher

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sign
import kotlin.math.sin

/** The editor and saved layout use physical positions. A finger pulls in the opposite edge. */
internal enum class Edge(val slot: Int, val vertical: Boolean, val leading: Boolean) {
    TOP(1,true,true), BOTTOM(2,true,false), LEFT(3,false,true), RIGHT(4,false,false);
    val opposite get() = when (this) {
        TOP -> BOTTOM
        BOTTOM -> TOP
        LEFT -> RIGHT
        RIGHT -> LEFT
    }

    companion object {
        fun pulled(vertical: Boolean, delta: Float) = when {
            vertical -> if (delta < 0) BOTTOM else TOP
            else -> if (delta < 0) RIGHT else LEFT
        }
    }
}

/** Stored face order: front, top, bottom, left, right, back. The back is shared
 * by both axes. Rotate through empty positions so reversing a gesture always
 * restores the preceding orientation, even after changing axes. */
internal class StackCube(val layout: List<String>, private val faces: List<String> = layout) {
    val front get() = faces[0]
    fun at(edge: Edge) = faces[edge.slot]
    val back get() = faces[5]
    fun next(edge: Edge) = at(edge).ifEmpty { back }.ifEmpty { at(edge.opposite) }

    fun turn(edge: Edge): StackCube {
        if (next(edge).isEmpty()) return this
        val ring = intArrayOf(0, edge.slot, 5, edge.opposite.slot)
        val step = (1..3).first { faces[ring[it]].isNotEmpty() }
        val result = faces.toMutableList()
        for (i in ring.indices) result[ring[i]] = faces[ring[(i+step)%4]]
        return StackCube(layout, result)
    }
}

/** One press can trace several legs. Only publish the resulting orientation on UP. */
internal class StackSwipe(
    initial: StackCube,
    private val slop: Float,
    private val horizontalThreshold: Float,
    private val verticalThreshold: Float
) {
    var base = initial
        private set
    private var started = false
    private var vertical = false
    private var originX = 0f
    private var originY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var bend = 0f

    private fun along(x: Float, y: Float) = if (vertical) y else x
    private fun across(x: Float, y: Float) = if (vertical) x else y
    private fun threshold(v: Boolean) = if (v) verticalThreshold else horizontalThreshold
    private val delta get() = along(lastX - originX, lastY - originY)
    val edge get() = Edge.pulled(vertical, delta)
    val distance get() = abs(delta)
    val advance get() = distance >= threshold(vertical)
    fun result() = if (advance) base.turn(edge) else base

    fun move(x: Float, y: Float): Boolean {
        val dx = x - originX
        val dy = y - originY
        if (!started) {
            vertical = abs(dy) >= abs(dx)
            if (base.next(Edge.pulled(vertical, along(dx, dy))).isEmpty()) return false
            started = true
        } else if (!advance || abs(along(dx, dy)) < threshold(vertical)) {
            // Small initial drift or pulling a preview back: redirect without turning.
            bend = 0f
            val cross = across(dx, dy)
            if (abs(cross) > abs(along(dx, dy)) + slop &&
                base.next(Edge.pulled(!vertical, cross)).isNotEmpty()) vertical = !vertical
        } else {
            // Only accumulate motion across the current path. A straight diagonal,
            // even a long one, should not register as two successive turns.
            val forward = along(x - lastX, y - lastY)
            val cross = bend + across(x - lastX, y - lastY)
            bend = sign(cross) * (abs(cross) - abs(forward) * 1.2f).coerceAtLeast(0f)
            // Forward movement already filters diagonal drags. A little over
            // one touch slop is enough to start following the new axis.
            if (abs(bend) >= minOf(1.2f * slop, threshold(!vertical))) {
                val next = base.turn(edge)
                if (next.next(Edge.pulled(!vertical, bend)).isNotEmpty()) {
                    base = next
                    // Count motion since the corner, not since the original touch.
                    originX = if (vertical) x - bend else x
                    originY = if (vertical) y else y - bend
                    vertical = !vertical
                    bend = 0f
                }
            }
        }
        lastX = x
        lastY = y
        return true
    }
}

/** Two perspective quads share their nearest edge. The outer edges recede into the tile.
 * Keep the hinge inside the original bounds even on wide or tall tiles. */
internal class CubeProjection {
    val source = FloatArray(8)
    val first = FloatArray(8)
    val second = FloatArray(8)
    val center = FloatArray(8)
    var centerShade = 0
        private set
    private val vertices = FloatArray(14)
    private val front = intArrayOf(3, 2, 0, 1)
    private val right = intArrayOf(2, 6, 4, 0)
    private val bottom = intArrayOf(1, 0, 4, 5)
    var firstShade = 0
        private set
    var secondShade = 0
        private set

    fun project(w: Float, h: Float, edge: Edge, progress: Float) {
        // First always means top/left in screen space. Don't mirror the icons on reverse swipes.
        val angle = (if (edge.leading) 1f-progress else progress) * (Math.PI / 2)
        val c = cos(angle).toFloat().coerceIn(0f,1f)
        val s = sin(angle).toFloat().coerceIn(0f,1f)
        val a = 1f / (1f + .48f * s)
        val b = 1f / (1f + .48f * c)
        val split = c*a / (c*a + s*b)
        // Light from the top left separates equal-colored faces at the midpoint.
        firstShade = (72f * (1f - c)).toInt()
        secondShade = (108f * (1f - s*s)).toInt()
        source.setCorners(0f,0f, w,0f, w,h, 0f,h)
        if (edge.vertical) {
            val seam = h * split
            val x = w * (1f-a) * .5f
            val u = w * (1f-b) * .5f
            first.setCorners(x,0f, w-x,0f, w,seam, 0f,seam)
            second.setCorners(0f,seam, w,seam, w-u,h, u,h)
        } else {
            val seam = w * split
            val y = h * (1f-a) * .5f
            val v = h * (1f-b) * .5f
            first.setCorners(0f,y, seam,0f, seam,h, 0f,h-y)
            second.setCorners(seam,0f, w,v, w,h-v, seam,h)
        }
    }

    /** Keep the departing side, the new front and the arriving side on one
     * cube. At either axis this is the same projection as the two-panel drag. */
    fun corner(w: Float, h: Float, horizontal: Edge, x: Float, vertical: Edge, y: Float) {
        val yaw = x * (Math.PI / 2)
        val pitch = y * (Math.PI / 2)
        val sx = sin(yaw).toFloat()
        val cx = cos(yaw).toFloat()
        val sy = sin(pitch).toFloat()
        val cy = cos(pitch).toFloat()
        // The camera is centered on the active hinge for a single-axis turn.
        val offsetX = .5f * sy / (sx + sy).coerceAtLeast(.00001f)
        val offsetY = .5f - offsetX
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        // Vertex 0 is the shared near corner. Bits 0, 1, 2 step left, up
        // and away from it. The opposite corner is never visible.
        for (i in 0..6) {
            val left = (i and 1).toFloat()
            val up = (i shr 1 and 1).toFloat()
            val back = (i shr 2).toFloat()
            val z = sx * left + cx * back
            val scale = 1f / (1f + .48f * (cy * z + sy * up))
            val px = (offsetX - cx * left + sx * back) * scale
            val py = (offsetY - cy * up + sy * z) * scale
            vertices[2*i] = px
            vertices[2*i+1] = py
            minX = minOf(minX, px)
            maxX = maxOf(maxX, px)
            minY = minOf(minY, py)
            maxY = maxOf(maxY, py)
        }
        for (i in 0..6) {
            val u = (vertices[2*i] - minX) / (maxX - minX)
            val v = (vertices[2*i+1] - minY) / (maxY - minY)
            vertices[2*i] = w * (if (horizontal.leading) 1f-u else u)
            vertices[2*i+1] = h * (if (vertical.leading) 1f-v else v)
        }
        // Reverse vertex order when reflecting the geometry, keeping icons upright.
        val flip = (if (horizontal.leading) 1 else 0) xor (if (vertical.leading) 3 else 0)
        source.setCorners(0f,0f, w,0f, w,h, 0f,h)
        copyFace(center, front, flip)
        copyFace(first, right, flip)
        copyFace(second, bottom, flip)
        firstShade = shade(sx, horizontal.leading)
        secondShade = shade(sy, vertical.leading)
        centerShade = (shade(cx, !horizontal.leading) + shade(cy, !vertical.leading)).coerceAtMost(108)
    }

    private fun shade(light: Float, leading: Boolean) =
        (if (leading) 72f * (1f - light) else 108f * (1f - light * light)).toInt()

    private fun copyFace(quad: FloatArray, indices: IntArray, flip: Int) {
        for (i in 0..3) {
            val v = indices[i xor flip] * 2
            quad[2*i] = vertices[v]
            quad[2*i+1] = vertices[v+1]
        }
    }

    private fun FloatArray.setCorners(x0:Float,y0:Float,x1:Float,y1:Float,x2:Float,y2:Float,x3:Float,y3:Float) {
        this[0]=x0; this[1]=y0; this[2]=x1; this[3]=y1
        this[4]=x2; this[5]=y2; this[6]=x3; this[7]=y3
    }
}
