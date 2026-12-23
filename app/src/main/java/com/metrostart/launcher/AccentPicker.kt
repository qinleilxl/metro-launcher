package com.metrostart.launcher

import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.*
import kotlin.math.roundToInt

private fun HomeActivity.recentColors(color: Int) =
    AccentColors.recent(prefs.getString("accent.recent", "").orEmpty(), color)

internal fun HomeActivity.rememberColor(color: Int) {
    if (color !in AccentColors.presets) {
        prefs.edit().putString("accent.recent", recentColors(color).joinToString(",", transform = AccentColors::hex)).apply()
    }
}

/** Shared by the global appearance page and the individual tile editor. */
internal class AccentGrid(private val a: HomeActivity, title: String, private val pick: (Int) -> Unit)
    : LinearLayout(a) {
    private val heading = a.label(title, 16)
    private val current = a.label("", 15, a.palette.muted)
    private val swatches = mutableMapOf<Int, TextView>()
    private val recent = a.column()
    private var selected = a.accent

    init {
        orientation = VERTICAL
        addView(a.row().apply {
            weight(heading)
            addView(current)
            addView(a.symbol(R.drawable.g_edit, tr("编辑颜色")).apply { pad(6, 6) }, a.dp(30), a.dp(30))
            press { customize() }
        }, FILL, a.dp(48))
        AccentColors.presets.keys.chunked(6).forEach { addView(line(it, true)) }
        addView(recent)
    }

    private fun line(colors: List<Int>, presets: Boolean) = a.row().apply {
        fun cell(v: View, span: Int = 1) {
            val gap = a.dp(2)
            addView(v, LayoutParams(0, a.dp(45), span.toFloat()).apply { setMargins(gap, gap, gap, gap) })
        }
        for (color in colors) {
            val ink = if (Color.luminance(color) > .42f) Color.BLACK else Color.WHITE
            val swatch = a.label("", 24, ink).apply {
                gravity = Gravity.CENTER
                contentDescription = (AccentColors.presets[color] ?: tr("自定义")) + " " + AccentColors.hex(color)
                background = GradientDrawable().apply {
                    setColor(color)
                    if (!presets) setStroke(a.dp(1), a.palette.disabled)
                }
                press { pick(color) }
            }
            if (presets) swatches[color] = swatch
            swatch.tag = color
            cell(swatch)
        }
        if (presets && colors.size < 6) {
            cell(a.label(tr("＋ 自定义"), 16).apply {
                gravity = Gravity.CENTER
                setBackgroundColor(a.palette.field)
                press { customize() }
            }, 6 - colors.size)
        } else if (colors.size < 6) cell(Space(a), 6 - colors.size)
    }

    private fun customize() = ColorMixer(a, selected, pick).show()

    fun select(color: Int) {
        selected = color
        current.text = (AccentColors.presets[color] ?: tr("自定义")) + "   " + AccentColors.hex(color)
        heading.setTextColor(a.accentInk)
        fun check(view: TextView) {
            view.isSelected = view.tag == selected
            view.text = if (view.isSelected) "✓" else ""
        }
        swatches.values.forEach(::check)
        recent.removeAllViews()
        val history = a.recentColors(color)
        if (history.isNotEmpty()) {
            recent.addView(a.label(tr("最近自定义"), 14, a.palette.muted).apply { pad(0, 6) })
            val row = line(history, false)
            for (i in history.indices) check(row.getChildAt(i) as TextView)
            recent.addView(row)
        }
    }
}

internal fun HomeActivity.chooseTileColor(start: Int, pick: (Int) -> Unit) {
    val page = MetroPanel(this, tr("磁贴颜色"))
    val grid = AccentGrid(this, tr("当前颜色")) { color -> closePage(); pick(color) }
    grid.select(start)
    page.body.addView(grid)
    showPage(page)
}

private val rainbow = IntArray(7) { Color.HSVToColor(floatArrayOf(it % 6 * 60f, 1f, 1f)) }

private class ColorMixer(private val a: HomeActivity, start: Int, private val pick: (Int) -> Unit) {
    private val page = MetroPanel(a, tr("自定义颜色"))
    private val hsv = FloatArray(3).also { Color.colorToHSV(start, it) }
    private var color = start
    private var writing = false
    private val save = a.label(tr("确定"), 17, a.accentInk)
    private val field = a.searchField("#RRGGBB")
    private val hint = a.label("", 14, a.palette.muted)
    private val sample = a.row()
    private val plane = ColorPlane(a, hsv) { update() }
    private val sliders = List(3) { SeekBar(a) }
    private val tracks = List(3) { GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, rainbow) }
    private val values = List(3) { a.label("", 15) }

    fun show() = with(a) {
        save.gravity = Gravity.CENTER
        save.press {
            val result = AccentColors.parse(field.text.toString()) ?: return@press
            closePage()
            pick(result)
        }
        page.bar.addView(save, dp(64), dp(48))
        val height = minOf(dp(82), (resources.displayMetrics.widthPixels - dp(42)) / 4)
        listOf(R.drawable.g_phone, R.drawable.g_mail, R.drawable.g_camera).forEachIndexed { index, icon ->
            val space = if (index == 1) dp(5) else 0
            sample.addView(symbol(icon, onAccent = true).apply {
                setPadding(0, height / 4, 0, height / 4)
            }, LinearLayout.LayoutParams(0, height, if (index == 1) 2f else 1f).apply {
                setMargins(space, 0, space, 0)
            })
        }
        page.body.addView(sample, FILL, AUTO)
        page.body.addView(plane, LinearLayout.LayoutParams(FILL, dp(164)).apply {
            topMargin = dp(16); bottomMargin = dp(8)
        })
        listOf(tr("色相"), tr("饱和度"), tr("亮度")).forEachIndexed { i, title ->
            val slider = sliders[i]
            slider.max = if (i == 0) 360 else 100
            slider.contentDescription = title
            slider.thumbTintList = null
            slider.thumb = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setSize(dp(17), dp(17))
                setStroke(dp(2), 0xff292929.toInt())
                setColor(Color.WHITE)
            }
            slider.progressTintList = null
            slider.progressDrawable = tracks[i].apply { setSize(dp(200), dp(9)) }
            slider.splitTrack = false
            slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, n: Int, user: Boolean) {
                    if (!user) return
                    hsv[i] = if (i == 0) n.toFloat() else n / 100f
                    update()
                }
                override fun onStartTrackingTouch(bar: SeekBar) = hideKeyboard()
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
            page.body.addView(row().apply {
                addView(label(title, 16), dp(57), AUTO)
                weight(slider, dp(50))
                values[i].gravity = Gravity.CENTER_VERTICAL or Gravity.END
                addView(values[i], dp(52), AUTO)
            })
        }
        page.body.addView(row().apply {
            addView(label("HEX", 16), dp(64), AUTO)
            field.setBackgroundColor(palette.field)
            field.typeface = Typeface.MONOSPACE
            field.contentDescription = tr("六位十六进制颜色")
            field.setSelectAllOnFocus(true)
            field.pad(12, 0)
            weight(field, dp(46))
        }, FILL, dp(64))
        page.body.addView(hint)
        field.onQuery { input ->
            if (writing) return@onQuery
            val parsed = AccentColors.parse(input)
            if (parsed == null) {
                save.isEnabled = false
                save.alpha = .36f
                field.setTextColor(palette.error)
                hint.setTextColor(palette.error)
                hint.text = tr("请输入六位颜色值，例如 #0098DF")
            } else {
                Color.colorToHSV(parsed, hsv)
                update(parsed, fromText = true)
            }
        }
        update(color)
        showPage(page)
    }

    private fun update(rgb: Int = Color.HSVToColor(hsv), fromText: Boolean = false) {
        color = rgb
        save.isEnabled = true
        save.alpha = 1f
        field.setTextColor(a.palette.foreground)
        hint.setTextColor(a.palette.muted)
        hint.text = if (Color.luminance(color) > .46f) tr("颜色较浅，白色图标和文字可能看不清。") else ""
        for (i in 0 until sample.childCount) sample.getChildAt(i).setBackgroundColor(color)
        plane.invalidate()
        for (i in sliders.indices) {
            val progress = (hsv[i] * if (i == 0) 1f else 100f).roundToInt()
            values[i].text = if (i == 0) "$progress°" else "$progress%"
            sliders[i].progress = progress
            fun shade(s: Float, v: Float) = Color.HSVToColor(floatArrayOf(hsv[0], s, v))
            val stops = when (i) {
                0 -> rainbow
                1 -> intArrayOf(shade(0f, hsv[2]), shade(1f, hsv[2]))
                else -> intArrayOf(Color.BLACK, shade(hsv[1], 1f))
            }
            tracks[i].colors = stops
        }
        if (!fromText) {
            writing = true
            field.setText(AccentColors.hex(color))
            field.setSelection(field.length())
            writing = false
        }
    }
}

/** The same values are also reachable with the labelled sliders. */
private class ColorPlane(val a: HomeActivity, val hsv: FloatArray, val changed: () -> Unit) : View(a) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val radius = a.dp(7).toFloat()
    private val full = floatArrayOf(0f, 1f, 1f)
    private var spectrum: Shader? = null
    private var shade: Shader? = null
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        spectrum = null
        shade = LinearGradient(0f, 0f, 0f, h.toFloat(), Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP)
    }
    override fun onDraw(canvas: Canvas) {
        if (spectrum == null || full[0] != hsv[0]) {
            full[0] = hsv[0]
            spectrum = LinearGradient(0f, 0f, width.toFloat(), 0f, Color.WHITE, Color.HSVToColor(full), Shader.TileMode.CLAMP)
        }
        paint.style = Paint.Style.FILL
        paint.shader = spectrum
        canvas.drawPaint(paint)
        paint.shader = shade
        canvas.drawPaint(paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        val inset = minOf(radius + a.dp(2), width / 2f, height / 2f)
        val x = (width * hsv[1]).coerceIn(inset, width - inset)
        val y = (height * (1f - hsv[2])).coerceIn(inset, height - inset)
        paint.strokeWidth = a.dp(4).toFloat()
        paint.color = 0x90000000.toInt()
        canvas.drawCircle(x, y, radius, paint)
        paint.strokeWidth = a.dp(2).toFloat()
        paint.color = Color.WHITE
        canvas.drawCircle(x, y, radius, paint)
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                a.hideKeyboard()
            }
            MotionEvent.ACTION_CANCEL -> return true
            MotionEvent.ACTION_UP -> performClick()
        }
        hsv[1] = (event.x / width).coerceIn(0f, 1f)
        hsv[2] = 1f - (event.y / height).coerceIn(0f, 1f)
        changed()
        return true
    }
    override fun performClick(): Boolean { super.performClick(); return true }
}
