package com.metrostart.launcher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The caller supplies the tile background and logical coordinates, as for the other live tiles. */
internal class WeatherFace(private val w: Float, private val h: Float) {
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val light = Typeface.create("sans-serif-light", Typeface.NORMAL)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val cloud = Path().apply {
        moveTo(12f, 33f)
        cubicTo(0f, 33f, 0f, 16f, 12f, 16f)
        cubicTo(16f, 1f, 37f, 4f, 38f, 19f)
        cubicTo(48f, 20f, 47f, 33f, 37f, 33f)
        close()
    }
    private val moon = Path().apply {
        moveTo(22f, 5f)
        cubicTo(0f, 7f, 1f, 42f, 25f, 42f)
        cubicTo(34f, 42f, 40f, 36f, 42f, 30f)
        cubicTo(24f, 34f, 14f, 16f, 22f, 5f)
        close()
    }
    private val clock = DateTimeFormatter.ofPattern("HH:mm", I18n.locale)
    private val pad = if (w >= 240f && h >= 240f) 12f else 8f

    var animated = false
        private set
    private var drifting = false
    private var phase = 0f
    private var swell = 0f

    fun draw(c: Canvas, data: WeatherReading, stale: Boolean, wallpaper: Boolean, motion: Boolean = false) {
        animated = false
        drifting = motion
        if (drifting) {
            phase = (SystemClock.uptimeMillis() % 12000L) / 12000f
            swell = kotlin.math.sin(phase * 2f * Math.PI.toFloat())
        }

        if (wallpaper) {
            c.drawColor(0x68000000)
            text.setShadowLayer(2.5f, 0f, 1f, 0x99000000.toInt())
        } else text.clearShadowLayer()
        val time = clock.format(Instant.ofEpochMilli(data.updatedAt).atZone(data.zone))
        val stamp = if (stale) tr("缓存 {0}", time) else time
        if (w < 64f || h < 64f) {
            c.strip(data, stale, time)
            return
        }

        val today = LocalDate.now(data.zone)
        val limit = if (w >= 240f && h >= 240f) 7 else 3
        val days = data.days.filter { !it.date.isBefore(today) }.take(limit)
        val width = w - 2 * pad
        val area = h - pad - 25f
        when {
            days.isNotEmpty() && w >= 240f && h < 240f -> {
                val forecastWidth = width * .47f
                c.current(data, width - forecastWidth - 12f, area)
                c.forecast(days, today, w - pad - forecastWidth, pad, forecastWidth, area, rows = true)
            }
            days.isNotEmpty() && h >= 180f -> {
                val nowHeight = area * if (h < 240f) .58f else .53f
                c.current(data, width, nowHeight)
                c.forecast(days, today, pad, pad + nowHeight + 5f, width, area - nowHeight - 5f, rows = w < 170f)
            }
            else -> c.current(data, width, area)
        }
        val foot = if (w >= 180f) 12f else 11f
        c.label(SOURCE, pad, h - 13f, foot, width * .44f)
        c.label(stamp, w - pad, h - 13f, foot, width * .55f, Paint.Align.RIGHT)
    }

    private fun Canvas.strip(data: WeatherReading, stale: Boolean, time: String) {
        val temp = "${data.temperature}°"
        if (w < 64f) {
            val tall = h >= 180f
            if (h < 64f) {
                if (stale) label(tr("缓存"), w/2, 9f, 11f, w - 4, Paint.Align.CENTER)
                val center = if (stale) 27f else 21f
                glyph(data.code, 11f, center, 17f)
                label(temp, w - 2f, center, if (stale) 21f else 24f, w - 24f, Paint.Align.RIGHT, true)
            } else {
                label(data.city, w/2, 14f, 12f, w - 5, Paint.Align.CENTER)
                glyph(data.code, w/2, h * .32f, if (tall) 45f else 32f)
                label(temp, w/2, h * .58f, 28f, w - 5, Paint.Align.CENTER, true)
                label(if (stale) tr("缓存") else data.text, w/2, h * .76f, 12f, w - 5, Paint.Align.CENTER)
                if (tall) label(time, w/2, h - 30f, 12f, w - 5, Paint.Align.CENTER)
            }
            label(SOURCE, w/2, h - 11f, 11f, w - 4, Paint.Align.CENTER)
        } else if (w < 180f) {
            label(temp, 6f, 18f, 27f, 52f, thin = true)
            label(data.city, 6f, 41f, 13f, 54f)
            label(if (stale) tr("缓存") else data.text, w - 6f, 18f, 12f, 48f, Paint.Align.RIGHT)
            label(SOURCE, w - 6f, 41f, 11f, 48f, Paint.Align.RIGHT)
        } else {
            glyph(data.code, 26f, h/2, 39f)
            label(temp, 52f, h/2, 34f, 59f, thin = true)
            label(if (stale && w < 240f) tr("缓存") else data.city, 119f, 16f, 14f, 56f)
            if (w >= 240f) {
                label(data.text, w - pad, 16f, 13f, w - 185f, Paint.Align.RIGHT)
                label(if (stale) tr("缓存 {0}", time) else time, 119f, 39f, 11f, w - 179f)
            }
            label(SOURCE, w - pad, 39f, 11f, 47f, Paint.Align.RIGHT)
        }
    }

    private fun Canvas.current(data: WeatherReading, width: Float, height: Float) {
        val title = (width * .15f).coerceIn(15f, 21f)
        val y = pad + title * .58f
        // Give short city names' remaining space to longer conditions, e.g. 晴间多云.
        val cityWidth = minOf(width * .49f, data.city.length * title + 2f)
        val conditionWidth = width - cityWidth - 4f
        val citySize = minOf(title, maxOf(12f, cityWidth / data.city.length.coerceAtLeast(1)))
        val conditionSize = minOf(title * .87f, maxOf(12f, conditionWidth / data.text.length.coerceAtLeast(1)))
        label(data.city, pad, y, citySize, cityWidth)
        label(data.text, pad + width, y, conditionSize, conditionWidth, Paint.Align.RIGHT)
        val info = listOfNotNull(
            data.feelsLike?.let { tr("体感 {0}°", it) },
            data.humidity?.let { tr("湿度 {0}%", it) },
            data.windScale?.let { tr("风力 {0}级", it) },
            data.aqi?.let { "AQI $it" }
        ).take((width / 54f).toInt().coerceAtLeast(1))
        val font = (width * .08f).coerceIn(13f, 16f)
        val detailsHeight = if (info.isEmpty()) 0f else font + 7f
        if (info.isNotEmpty()) {
            val cell = width / info.size
            for ((i, value) in info.withIndex()) {
                label(value, pad + (i + .5f) * cell, pad + height - font / 2,
                    font, cell - 4f, Paint.Align.CENTER, true)
            }
        }
        val room = height - title - 6f - detailsHeight
        val center = pad + height - detailsHeight - room / 2
        if (room > width && width >= w / 2f) {
            val side = minOf(width * .85f, room * .46f)
            glyph(data.code, pad + width / 2, center - room * .24f, side)
            label("${data.temperature}°", pad + width / 2, center + room * .24f, side, width, Paint.Align.CENTER, true)
            return
        }
        val icon = minOf(width * .41f, room * .94f)
        glyph(data.code, pad + icon / 2, center, icon)
        label("${data.temperature}°", pad + width, center, room * .94f,
            width - icon - 3f, Paint.Align.RIGHT, true)
    }

    private fun Canvas.forecast(days: List<WeatherDay>, today: LocalDate, x: Float, y: Float,
                                width: Float, height: Float, rows: Boolean) {
        drifting = false  // Only the current condition moves, never the forecast rows.
        val cell = if (rows) width else width / days.size
        val band = if (rows) height / days.size else height
        val size = if (rows) 12f else minOf(cell * .20f, band * .22f).coerceIn(12f, 16f)
        for ((i, day) in days.withIndex()) {
            val name = when (day.date.toEpochDay() - today.toEpochDay()) {
                0L -> tr("今天")
                1L -> tr("明天")
                2L -> tr("后天")
                else -> day.date.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, I18n.locale)
            }
            if (rows) {
                val cy = y + (i + .5f) * band
                label(name, x, cy, size, cell * .26f)
                glyph(day.code, x + cell * .375f, cy, minOf(band - 3f, cell * .215f))
                label("${day.high}°", x + cell * .73f, cy, size, cell * .23f, Paint.Align.RIGHT, true)
                label("${day.low}°", x + cell, cy, size, cell * .23f, Paint.Align.RIGHT, true, 200)
            } else if (days.size > 3) {
                // Seven columns need separate high and low rows, especially below freezing.
                val cx = x + (i + .5f) * cell
                label(name, cx, y + size * .6f, size, cell - 2f, Paint.Align.CENTER)
                glyph(day.code, cx, y + band * .37f, minOf(band * .33f, cell * .77f))
                label("${day.high}°", cx, y + band * .69f, size + 2f, cell - 3f, Paint.Align.CENTER, true)
                label("${day.low}°", cx, y + band - size * .55f, size, cell - 3f, Paint.Align.CENTER, true, 200)
            } else {
                val cx = x + (i + .5f) * cell
                val detailed = band >= 98f
                label(name, cx, y + size * .6f, size, cell, Paint.Align.CENTER)
                glyph(day.code, cx, y + band * (if (detailed) .39f else .48f), minOf(band * .39f, cell * .65f))
                if (detailed) label(day.text, cx, y + band * .69f, size, cell - 3f, Paint.Align.CENTER)
                label("${day.high}° / ${day.low}°", cx, y + band - size * .6f, size, cell - 3f, Paint.Align.CENTER, true)
            }
        }
    }

    private fun Canvas.label(value: String, x: Float, cy: Float, size: Float, limit: Float,
                             align: Paint.Align = Paint.Align.LEFT, thin: Boolean = false, alpha: Int = 255) {
        text.textSize = size
        text.typeface = if (thin && size >= 20f) light else Typeface.DEFAULT
        text.textAlign = align
        text.alpha = alpha
        if (thin) text.textSize *= minOf(1f, limit / text.measureText(value).coerceAtLeast(1f))
        val s = if (thin) value else TextUtils.ellipsize(value, text, limit, TextUtils.TruncateAt.END).toString()
        drawText(s, x, cy - (text.descent() + text.ascent()) / 2, text)
    }

    // The API adapter maps QWeather conditions to these local symbols.
    private fun Canvas.glyph(code: Int, cx: Float, cy: Float, side: Float) {
        save()
        translate(cx - side / 2, cy - side / 2)
        scale(side / 48f, side / 48f)
        line.strokeWidth = if (side < 29f) 3.45f else 2.9f
        if (drifting && code in 0..38) {
            animated = true
            when (code) {
                0, 2, 38 -> rotate(phase * 90f, 24f, 24f)
                1, 3 -> rotate(swell * 10f, 24f, 24f)
                37 -> rotate(phase * 120f, 24f, 24f)
                in 26..36 -> translate(swell * 2.3f, 0f)
                in 10..25 -> translate(swell * 1.7f, 0f)
                else -> translate(0f, swell * 1.8f)
            }
        }
        when (code) {
            0, 2, 38 -> sun()
            1, 3 -> drawPath(moon, line)
            in 4..9 -> {
                val x = if (drifting) swell * 3.2f else 0f
                if (code in 5..8) {
                    save()
                    translate(x, 9f)
                    clipOutPath(cloud)
                    translate(-x, -8f)
                    scale(.55f, .55f)
                    if (code == 6 || code == 8) drawPath(moon, line) else sun()
                    restore()
                }
                translate(x, if (code in 5..8) 9f else 4f)
                drawPath(cloud, line)
            }
            in 10..25 -> {
                translate(0f, -3f)
                drawPath(cloud, line)
                when (code) {
                    11, 12 -> {
                        drawLine(26f, 33f, 19f, 40f, line)
                        drawLine(19f, 40f, 28f, 40f, line)
                        drawLine(28f, 40f, 22f, 47f, line)
                    }
                    else -> for (i in 0..2) {
                        val x = 14f + i * 10f
                        val y = if (drifting) 36f + ((phase * 9f + i * .35f) % 1f) * 8f else 39f
                        if (code < 20 || code == 20 && i == 1) drawLine(x + 1f, y, x - 2f, y+5f, line)
                        else drawCircle(x, if (drifting) y + 2f else 40f + i % 2 * 5, 1.1f, line)
                    }
                }
            }
            in 26..31 -> {
                translate(0f, -4f)
                drawPath(cloud, line)
                drawLine(7f, 40f, 41f, 40f, line)
                drawLine(13f, 47f, 35f, 47f, line)
            }
            in 32..36 -> {
                drawLine(5f, 16f, 23f, 16f, line)
                drawArc(18f, 6f, 28f, 16f, 90f, -240f, false, line)
                drawLine(8f, 24f, 37f, 24f, line)
                drawArc(31f, 12f, 43f, 24f, 90f, -230f, false, line)
                drawLine(4f, 32f, 28f, 32f, line)
                drawArc(23f, 32f, 33f, 42f, -90f, 240f, false, line)
            }
            37 -> repeat(3) {
                drawLine(24f, 4f, 24f, 44f, line)
                rotate(60f, 24f, 24f)
            }
            else -> label("?", 24f, 24f, 40f, 44f, Paint.Align.CENTER)
        }
        restore()
    }

    private fun Canvas.sun() {
        drawCircle(24f, 24f, 10.5f, line)
        repeat(8) {
            drawLine(24f, 3f, 24f, 8f, line)
            rotate(45f, 24f, 24f)
        }
    }

    private companion object { val SOURCE get() = tr("和风天气") }
}
