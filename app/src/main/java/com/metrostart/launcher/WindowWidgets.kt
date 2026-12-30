package com.metrostart.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.TextView

internal val Context.windowAccent get() = getSharedPreferences("metro.v1", Context.MODE_PRIVATE)
    .getInt("accent", AccentColors.default)

internal fun Context.windowLabel(value: String) = TextView(this).apply {
    text = value
    gravity = Gravity.CENTER_VERTICAL
    pad(8, 0)
    setTextColor(Color.WHITE)
    fitLine(11, 16)
    isSingleLine = true
}

internal fun Context.windowToolbar() = row().apply {
    background = GradientDrawable().also {
        it.setColor(0xfa202022.toInt())
        it.cornerRadius = dp(26).toFloat()
        it.setStroke(dp(1), 0x38ffffff)
    }
    elevation = dp(6).toFloat()
    clipToOutline = true
    pad(4, 2)
}

internal enum class WindowIcon { BACK, EXPAND, SWAP, MINIMIZE, CLOSE, RESIZE, PIN, EXIT }

internal class WindowButton(
    context: Context, val icon: WindowIcon? = null, private val pattern: SplitPattern? = null,
    action: (() -> Unit)? = null
) : View(context) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val accent = context.windowAccent
    private val selectedInk = if (Color.luminance(accent) > .34f) Color.BLACK else Color.WHITE
    init {
        contentDescription = when (icon) {
            WindowIcon.BACK -> tr("返回")
            WindowIcon.CLOSE -> tr("关闭")
            WindowIcon.EXIT -> tr("退出分屏")
            WindowIcon.PIN -> tr("固定到开始屏幕")
            WindowIcon.EXPAND -> tr("全屏打开")
            WindowIcon.SWAP -> tr("交换窗口")
            WindowIcon.MINIMIZE -> tr("收起")
            WindowIcon.RESIZE -> tr("调整大小")
            null -> when (pattern) {
                SplitPattern.LEFT_RIGHT -> tr("左右分屏")
                SplitPattern.LEFT_TWO -> tr("左一右二")
                SplitPattern.TOP_TWO -> tr("上一下二")
                SplitPattern.FOUR -> tr("四宫格")
                SplitPattern.STAGE -> tr("分屏工作台")
                else -> tr("上下分屏")
            }
        }
        if (action != null) {
            tooltipText = contentDescription
            press(action)
        }
    }
    override fun setPressed(pressed: Boolean) {
        val changed = pressed != isPressed
        super.setPressed(pressed)
        if (changed && icon == WindowIcon.RESIZE) invalidate()
    }

    override fun onDraw(c: Canvas) {
        c.save()
        c.translate(width / 2f, height / 2f)
        val scale = minOf(resources.displayMetrics.density, minOf(width, height) / 28f)
        c.scale(scale, scale)
        if (isSelected) {
            ink.style = Paint.Style.FILL
            ink.color = accent
            c.drawCircle(0f, 0f, 18f, ink)
        }
        ink.color = if (isSelected) selectedInk else Color.WHITE
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = 1.7f
        ink.strokeJoin = Paint.Join.ROUND
        ink.strokeCap = Paint.Cap.ROUND
        fun line(x: Int, y: Int, u: Int, v: Int) = c.drawLine(x.toFloat(), y.toFloat(), u.toFloat(), v.toFloat(), ink)
        when (icon) {
            WindowIcon.BACK -> { line(-8,0,8,0); line(-8,0,-2,-6); line(-8,0,-2,6) }
            WindowIcon.CLOSE -> { line(-6,-6,6,6); line(6,-6,-6,6) }
            WindowIcon.PIN -> {
                c.rotate(36f)
                line(-6,-8,6,-8)
                line(-4,-8,-4,-1); line(4,-8,4,-1)
                line(-4,-1,-7,3); line(4,-1,7,3)
                line(-7,3,7,3); line(0,3,0,10)
            }
            WindowIcon.EXIT -> {
                line(0,-8,-8,-8); line(-8,-8,-8,8); line(-8,8,0,8)
                line(-2,0,9,0); line(4,-5,9,0); line(4,5,9,0)
            }
            WindowIcon.MINIMIZE -> line(-7,5,7,5)
            WindowIcon.SWAP -> {
                repeat(2) {
                    line(-8,-4,8,-4); line(8,-4,4,-8)
                    c.rotate(180f)
                }
            }
            WindowIcon.EXPAND -> {
                repeat(2) {
                    line(0,0,7,-7); line(7,-7,1,-7); line(7,-7,7,-1)
                    c.rotate(180f)
                }
            }
            WindowIcon.RESIZE -> {
                // Concentric with the 12dp outer corner. The hit area stays
                // larger than the visible arc, including on a white app.
                c.translate(2f, 2f)
                if (isPressed) {
                    ink.style = Paint.Style.FILL
                    ink.color = 0x68ffffff
                    c.drawCircle(0f, 0f, 9f, ink)
                    ink.style = Paint.Style.STROKE
                }
                ink.color = 0x83000000.toInt()
                ink.strokeWidth = 3.6f
                c.drawArc(-7f, -7f, 7f, 7f, 13f, 64f, false, ink)
                ink.color = Color.WHITE
                ink.strokeWidth = 2f
                c.drawArc(-7f, -7f, 7f, 7f, 13f, 64f, false, ink)
            }
            null -> {
                ink.style = Paint.Style.FILL
                if (pattern == SplitPattern.STAGE) {
                    repeat(3) { row ->
                        val y = row * 7f - 9f
                        c.drawRect(-11f, y, -6f, y + 5f, ink)
                    }
                    c.drawRect(-4f, -9f, 11f, 10f, ink)
                } else {
                    val bounds = SplitGeometry(requireNotNull(pattern), 220, 180, 3f)
                    c.scale(.1f,.1f)
                    c.translate(-110f,-90f)
                    for (box in bounds.panes) c.drawRect(box.left.toFloat(),box.top.toFloat(),
                        box.right.toFloat(),box.bottom.toFloat(),ink)
                }
            }
        }
        c.restore()
    }
}
