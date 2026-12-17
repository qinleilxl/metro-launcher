package com.metrostart.launcher

import android.graphics.Canvas
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Shader
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Matrix
import android.view.animation.PathInterpolator
import kotlin.math.cos
import kotlin.math.sin
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF

/** Only indices are retained. Revoking contacts access removes all cells immediately. */
internal class PeopleWall(private val view: TileFace, layout: String, private val frost: Int,
                          private val preview: Boolean) {
    private val tile = view.tile
    private val w = 63f * tile.cols - 7f
    private val h = 63f * tile.rows - 7f
    private val round = layout == "circles"
    private val grid = PeopleGrid(tile.cols, tile.rows, layout)
    private val shades = intArrayOf(0x20000000, 0x05000000, 0x1dffffff, 0x39ffffff)
    private val surface = Paint(Paint.FILTER_BITMAP_FLAG)
    private val viewport = IntArray(2)
    private val location = IntArray(2)
    private val backdrop = RectF()
    private var layers: Array<Bitmap>? = null
    private var transmission = 0
    // Static fine grain. The texture stays still between ticks, even when another cell turns.
    private val grain by lazy {
        val random = kotlin.random.Random(735)
        val pixels = IntArray(64 * 64) { if (random.nextBoolean()) Color.WHITE else Color.BLACK }
        val noise = Bitmap.createBitmap(pixels, 64, 64, Bitmap.Config.ARGB_8888)
        Paint().apply {
            shader = BitmapShader(noise, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
                setLocalMatrix(Matrix().apply { setScale(.52f, .52f) })
            }
        }
    }
    private val ease = PathInterpolator(.42f, 0f, .58f, 1f)
    private val matrix = Matrix()
    private val values = floatArrayOf(1f,0f,0f, 0f,1f,0f, 0f,0f,1f)
    private val clip = Path()
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val crop = Rect()
    private val destination = RectF()
    private val flip = LiveTransition()
    private var start = 0L
    private var duration = 0L

    fun advance(data: PeopleContent, now: Long, durationMs: Long) {
        grid.bind(data.photos.size, data.initials.size)
        grid.advance()
        start = now
        duration = durationMs
    }

    fun draw(c: Canvas, data: PeopleContent, now: Long, style: String, animate: Boolean,
             label: Boolean, baseAlpha: Int, dpScale: Float): Boolean {
        grid.bind(data.photos.size, data.initials.size)
        prepareGlass(baseAlpha)
        val fraction = if (!animate || duration == 0L) 1f else (now - start).toFloat()/duration
        val ch = h / grid.rows
        val cw = w / grid.cols
        val block = if (grid.merged >= 0) grid.merged else if (fraction < 1) grid.oldMerged else -1
        var running = false
        for (i in 0 until grid.slots) {
            val large = grid.inBlock(i, block)
            if (large && i != block) continue
            val width = if (large) cw * 2 else cw
            val height = if (large) ch * 2 else ch
            val save = c.save()
            c.translate((i % grid.cols) * cw, (i / grid.cols) * ch)
            c.clipRect(0f,0f,width,height)
            if (round) {
                clip.rewind()
                clip.addCircle(cw / 2, ch / 2, minOf(cw,ch) * .47f, Path.Direction.CW)
                c.clipPath(clip)
            }
            if (fraction < 1 && (if (large) grid.merged != grid.oldMerged else grid.changed(i))) {
                running = true
                if (style == "flip") {
                    // The standard square cell turns about its centre on X.
                    // Both half-turns approach the edge from the same side.
                    val t = ease.getInterpolation(fraction.coerceAtLeast(0f))
                    val angle = minOf(t,1f-t) * Math.PI.toFloat()
                    values[4] = cos(angle)
                    values[7] = .001f * dpScale * sin(angle)
                    if (values[4] > .0001f) {
                        matrix.setValues(values)
                        c.translate(width/2,height/2)
                        c.concat(matrix)
                        c.translate(-width/2,-height/2)
                        group(c,data,i,t <= .5f,cw,ch,label,large)
                    }
                } else {
                    flip.draw(c, width, height, style, fraction) { next ->
                        group(c,data,i,!next,cw,ch,label,large)
                    }
                }
            } else group(c,data,i,false,cw,ch,label,large)
            c.restoreToCount(save)
        }
        layers = null
        return running
    }

    private fun group(c: Canvas, data: PeopleContent, i: Int, previous: Boolean,
                      cw: Float, ch: Float, label: Boolean, large: Boolean) {
        if (!large) {
            cell(c,data,i,previous,cw,ch,label && i / grid.cols == grid.rows-1)
        } else if ((if (previous) grid.oldMerged else grid.merged) == i) {
            cell(c,data,i,previous,cw*2,ch*2,false)
        } else {
            for (row in 0..1) for (col in 0..1) {
                val slot = i + row * grid.cols + col
                c.save()
                c.translate(cw*col,ch*row)
                cell(c,data,slot,previous,cw,ch,label && slot / grid.cols == grid.rows-1)
                c.restore()
            }
        }
    }

    private fun prepareGlass(baseAlpha: Int) {
        transmission = 255 - baseAlpha
        layers = if (frost == 0 || transmission == 0) null else view.home.peopleFrost.levels()
        val image = layers?.firstOrNull() ?: return
        // Match the board's CENTER_CROP and actual scroll offset, or the editor preview's crop.
        val area = if (preview) view else view.home.board
        area.getLocationInWindow(viewport)
        view.getLocationInWindow(location)
        val scale = maxOf(area.width.toFloat() / image.width, area.height.toFloat() / image.height)
        val left = viewport[0] - location[0] + (area.width - image.width * scale) * .5f
        val top = viewport[1] - location[1] + (area.height - image.height * scale) * .5f
        val sx = w / view.width
        val sy = h / view.height
        backdrop.set(left * sx, top * sy, (left + image.width * scale) * sx, (top + image.height * scale) * sy)
    }

    private fun glass(c: Canvas, slot: Int, tone: Int, width: Float, height: Float) {
        layers?.let { levels ->
            val image = levels[frost - 1 + tone]
            val x = (slot % grid.cols) * w / grid.cols
            val y = (slot / grid.cols) * h / grid.rows
            destination.set(backdrop)
            destination.offset(-x, -y)
            surface.alpha = (36 + frost * 48 + tone * 23) * transmission / 255
            c.save()
            c.clipRect(0f, 0f, width + .25f, height + .25f)
            c.drawBitmap(image, null, destination, surface)
            c.restore()
        }
        surface.color = shades[tone]
        if (tone >= 2) surface.alpha = surface.alpha * (6 + frost) / 8
        c.drawRect(0f, 0f, width + .25f, height + .25f, surface)
        if (frost > 0) {
            grain.alpha = frost * (3 + tone)
            c.drawRect(0f, 0f, width, height, grain)
        }
    }

    private fun cell(c: Canvas, data: PeopleContent, slot: Int, previous: Boolean,
                     width: Float, height: Float, caption: Boolean) {
        val index = grid.index(slot, previous)
        val image = data.photos.getOrNull(index)
        if (image == null) {
            val tone = if (index < 0) grid.tone(slot, previous) else (index * 3 + 2) % shades.size
            glass(c, slot, tone, width, height)
            if (index < 0) return
            val initial = data.initials[index - data.photos.size]
            val space = if (caption) height - minOf(height * .54f, 21f) else height
            ink.color = Color.WHITE
            ink.textSize = minOf(minOf(width, height) * .50f, space * .72f)
            ink.setShadowLayer(1.6f, 0f, .6f, 0x77000000)
            c.drawText(initial, width / 2, (space - ink.ascent() - ink.descent()) / 2, ink)
            ink.clearShadowLayer()
            return
        }
        if (image.isRecycled) return
        ink.alpha = 255
        val scale = maxOf(width / image.width, height / image.height)
        val dw = (image.width - width / scale).toInt().coerceIn(0, image.width - 1) / 2
        val dh = (image.height - height / scale).toInt().coerceIn(0, image.height - 1) / 2
        crop.set(dw, dh, image.width - dw, image.height - dh)
        destination.set(0f, 0f, width + .25f, height + .25f)
        c.drawBitmap(image, crop, destination, ink)
    }
}
