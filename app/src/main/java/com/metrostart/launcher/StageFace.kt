package com.metrostart.launcher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import kotlin.math.roundToInt

/** Mirror the saved workspace without flipping the icons or the label. */
internal class StageFace(private val home: HomeActivity, tile: Tile) : View(home) {
    private val preset = requireNotNull(tile.workspace)
    private val layout = StageFaceLayout(tile.cols, tile.rows, preset.apps.size, preset.railOnRight)
    private val icons = preset.apps.take(if (layout.more > 0) layout.rail.size else preset.apps.size)
        .map { home.catalog.tileIcon(it) ?: home.getDrawable(R.drawable.g_apps) }
    private val ink = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val label = tile.title.ifBlank { tr("分屏工作台") }

    init {
        contentDescription = listOf(tr("分屏工作台"), label, preset.apps.joinToString("、", transform = home.catalog::label))
            .distinct().joinToString(" · ")
    }

    override fun onDraw(c: Canvas) {
        c.drawColor(home.tileColor(home.accent))
        val u = width / layout.width
        val mid = layout.body * u / 2
        fun icon(i: Int, box: StageFaceLayout.Icon) {
            val x = (box.x * u).roundToInt()
            val y = (box.y * u).roundToInt()
            val r = (box.size * u / 2).roundToInt().coerceAtLeast(1)
            icons[i]?.apply {
                setBounds(x - r, y - r, x + r, y + r)
                draw(c)
            }
        }
        ink.color = 0x99ffffff.toInt()
        val x = layout.divider * u
        val half = layout.line * u / 2
        c.drawRect(x - u * .75f, mid - half, x + u * .75f, mid + half, ink)
        icon(0, layout.main)
        for ((i, box) in layout.rail.withIndex()) {
            val cx = box.x * u
            val cy = box.y * u
            val r = box.size * u * .38f
            when {
                icons.size == 1 -> c.drawRect(cx - r, cy - r, cx + r, cy + r, ink)
                i == layout.rail.lastIndex && layout.more > 0 -> {
                    ink.color = Color.WHITE
                    ink.textAlign = Paint.Align.CENTER
                    ink.textSize = box.size * u * .77f
                    c.drawText("+${layout.more}", cx, cy - (ink.ascent() + ink.descent()) / 2, ink)
                }
                else -> icon(i + 1, box)
            }
        }
        if (layout.titleSize > 0f) {
            ink.textAlign = Paint.Align.LEFT
            ink.color = Color.WHITE
            ink.textSize = layout.titleSize * u
            ink.setShadowLayer(2 * u, 0f, u, 0x66000000)
            c.drawText(TextUtils.ellipsize(label, ink, width - 16 * u, TextUtils.TruncateAt.END).toString(),
                8 * u, height - 8 * u, ink)
            ink.clearShadowLayer()
        }
    }
}
