package com.metrostart.launcher

import android.animation.ValueAnimator
import android.app.AlertDialog
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.LocalDate

/** Self-contained example, without touching notifications, photos or other personal data. */
private class LiveSample(private val home: HomeActivity) : View(home) {
    private val flip = LiveTransition()
    private val calendar = home.getDrawable(R.drawable.g_calendar)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
    }
    private var style = "flip"
    private var start = 0L
    private var duration = 0L
    private var day = ""
    private var week = ""
    init {
        setBackgroundColor(home.accent)
        contentDescription = tr("重播换面动画")
        press { replay(style) }
    }
    fun replay(next: String) {
        val date = LocalDate.now()
        day = date.dayOfMonth.toString()
        week = date.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, I18n.locale)
        style = next
        duration = if (style == "none") 0L else home.liveMotionDuration(LiveTransition.duration(style))
        start = SystemClock.uptimeMillis()
        invalidate()
    }
    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val progress = if (duration == 0L || !ValueAnimator.areAnimatorsEnabled()) 1f
            else (SystemClock.uptimeMillis() - start - 180L) / duration.toFloat()
        flip.draw(c, w, h, style, progress) { second ->
            if (second) {
                ink.textSize = h * .52f
                c.drawText(day, w/2, h*.59f, ink)
                ink.textSize = h * .15f
                c.drawText(week, w/2, h*.83f, ink)
            } else {
                calendar?.setBounds(width/4, height/4, width*3/4, height*3/4)
                calendar?.draw(c)
            }
        }
        if (progress < 1f) postInvalidateOnAnimation()
    }
}

internal fun HomeActivity.livePicker(initial: String, onPick: (String) -> Unit) {
    if (isFinishing || isDestroyed) return
    var selection = initial.takeIf(liveStyles::containsKey) ?: "flip"
    val sample = LiveSample(this)
    val page = column().apply {
        setBackgroundColor(palette.background)
        pad(16, 10)
        addView(label(tr("动态磁贴动画"), 23), FILL, dp(45))
        addView(sample, LinearLayout.LayoutParams(dp(104), dp(104)).apply { gravity = Gravity.CENTER })
        addView(label(tr("点磁贴重播  ·  无动画时内容仍会更新"), 13, palette.muted)
            .apply { gravity = Gravity.CENTER; pad(0, 9) }, FILL, AUTO)
    }
    val choices = column()
    val controls = mutableMapOf<String, TextView>()
    fun select(key: String) {
        selection = key
        for ((k, v) in controls) {
            v.isSelected = k == selection
            v.setBackgroundColor(if (v.isSelected) accent else palette.field)
            v.setTextColor(if (v.isSelected) Color.WHITE else palette.foreground)
            v.text = (if (v.isSelected) "✓ " else "") + liveStyles.getValue(k)
        }
        sample.replay(key)
    }
    for (pair in liveStyles.entries.chunked(2)) {
        val line = row()
        for ((key, name) in pair) {
            val view = label(name, 16).apply {
                gravity = Gravity.CENTER
                press { select(key) }
            }
            controls[key] = view
            line.addView(view, LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(2),dp(2),dp(2),dp(2)) })
        }
        choices.addView(line)
    }
    page.addView(ScrollView(this).apply { addView(choices) }, FILL, AUTO)
    val dialog = AlertDialog.Builder(this).setView(page).setNegativeButton(tr("取消"), null)
        .setPositiveButton(tr("确定")) { _, _ -> onPick(selection) }.create()
    dialog.show()
    sample.post { select(selection) }
}
