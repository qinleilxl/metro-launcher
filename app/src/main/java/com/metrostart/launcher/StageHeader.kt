package com.metrostart.launcher

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.view.Gravity
import android.widget.LinearLayout

/** The title follows the promoted app. The four controls keep their positions. */
internal class StageHeader(
    context: Context, back: () -> Unit, switch: () -> Unit, pin: () -> Unit, expand: () -> Unit
) : LinearLayout(context) {
    private val label = context.windowLabel("").apply {
        gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setShadowLayer(context.dp(3).toFloat(), 0f, 1f, 0x66000000)
    }
    private val side = WindowButton(context, pattern = SplitPattern.STAGE, action = switch).apply {
        contentDescription = tr("切换侧栏位置")
        tooltipText = contentDescription
    }

    init {
        gravity = Gravity.CENTER_VERTICAL
        isBaselineAligned = false
        pad(4, 0)
        val size = context.dp(44)
        addView(WindowButton(context, WindowIcon.BACK, action = back), size, FILL)
        addView(side, size, FILL)
        weight(label, FILL)
        addView(WindowButton(context, WindowIcon.PIN, action = pin), size, FILL)
        addView(WindowButton(context, WindowIcon.EXPAND, action = expand), size, FILL)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // The split activity survives a cover/inner density change. Avoid
        // leaving the tappable areas and auto-size range in cover pixels.
        pad(4, 0)
        label.pad(8, 0)
        label.fitLine(11, 16)
        label.setShadowLayer(context.dp(3).toFloat(), 0f, 1f, 0x66000000)
        for (i in listOf(0, 1, 3, 4)) {
            val button = getChildAt(i)
            button.layoutParams = button.layoutParams.apply { width = context.dp(44) }
        }
    }

    fun bind(title: String?, right: Boolean, pinned: Boolean) {
        label.text = title ?: tr("分屏工作台")
        side.scaleX = if (right) -1f else 1f
        // Leave the title centered and the expand button at the outer edge.
        getChildAt(3).visibility = if (pinned) INVISIBLE else VISIBLE
        for (i in listOf(0, 3, 4)) getChildAt(i).apply {
            isEnabled = title != null
            alpha = if (isEnabled) 1f else .35f
        }
    }
}
