package com.metrostart.launcher

import kotlin.math.cos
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

/** Two perspective quads share their nearest edge. The outer edges recede into the tile.
 * Keep the hinge inside the original bounds even on wide or tall tiles. */
internal class CubeProjection {
    val source = FloatArray(8)
    val first = FloatArray(8)
    val second = FloatArray(8)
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

    private fun FloatArray.setCorners(x0:Float,y0:Float,x1:Float,y1:Float,x2:Float,y2:Float,x3:Float,y3:Float) {
        this[0]=x0; this[1]=y0; this[2]=x1; this[3]=y1
        this[4]=x2; this[5]=y2; this[6]=x3; this[7]=y3
    }
}
