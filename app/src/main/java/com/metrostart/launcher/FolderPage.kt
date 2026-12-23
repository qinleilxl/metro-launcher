package com.metrostart.launcher

import android.graphics.Color
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView

/** The usual full-page folder keeps its controls visible as the grid scrolls. */
internal class FolderPage(private val home: HomeActivity, group: Tile) : LinearLayout(home) {
    val scroll = ScrollView(home)
    private val title = home.label("", 40).apply { fitLine(21, 40) }
    private val count = home.label("", 15, home.accentInk).apply { fitLine(11, 15) }
    val titleBar = home.row()
    val panel = FolderPanel(home, group, horizontal = false, page = this)

    init {
        orientation = VERTICAL
        setBackgroundColor(home.palette.background)
        val gutter = home.dp(4)
        val inset = maxOf(home.dp(12), (resources.displayMetrics.widthPixels - home.dp(770)) / 2) - gutter
        setPadding(inset, home.dp(4), inset, 0)
        panel.header.setPadding(gutter, 0, gutter, 0)
        addView(panel.header, FILL, home.dp(50))
        titleBar.setPadding(gutter, 0, gutter, 0)
        titleBar.weight(title, home.dp(64))
        titleBar.addView(count, LayoutParams(AUTO, home.dp(48)).apply { leftMargin = home.dp(10) })
        count.maxWidth = home.dp(105)
        addView(titleBar, FILL, home.dp(66))
        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(panel, FILL, AUTO)
        addView(scroll, LayoutParams(FILL, 0, 1f))
    }

    fun updateTitle(group: Tile) {
        title.text = group.groupLabel
        count.text = tr("{0} 个应用", group.members.size)
    }

    fun dragTarget(group: Tile, dragging: Boolean, armed: Boolean) {
        count.visibility = if (dragging) GONE else VISIBLE
        title.gravity = if (dragging) Gravity.CENTER else Gravity.CENTER_VERTICAL
        title.setTextColor(when {
            armed -> home.accentText
            dragging -> home.accentInk
            else -> home.palette.foreground
        })
        titleBar.setBackgroundColor(when {
            armed -> home.accent
            dragging -> home.palette.panel
            else -> Color.TRANSPARENT
        })
        if (dragging) {
            title.fitLine(12, 20)
            title.text = if (armed) tr("松手移到开始屏幕") else tr("拖到此处移到开始屏幕")
        } else {
            title.fitLine(21, 40)
            updateTitle(group)
        }
    }
}
