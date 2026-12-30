package com.metrostart.launcher

import android.app.AlertDialog
import android.graphics.Canvas
import android.view.View
import android.widget.ScrollView
import android.widget.SeekBar
import kotlin.math.roundToInt

internal fun HomeActivity.appIconSizeDialog(saved: () -> Unit) {
    val automatic = catalog.automaticIcons
    val pack = catalog.iconPacks.active
    // Find examples from the installed apps without loading a whole icon pack.
    val samples = catalog.apps.asSequence().filter { app ->
        val choice = catalog.iconChoice(app)
        choice == IconLibrary.ORIGINAL || (choice == null &&
            (!automatic || (IconLibrary.resolve(app.pkg, null, true) == null && pack?.match(app) == null)))
    }.mapNotNull { catalog.icon(it, true) as? AppSourceIcon }.take(3).toList().ifEmpty {
        catalog.apps.asSequence().mapNotNull { catalog.sourceIcon(it,true) }
            .take(3).toList()
    }
    var percent = catalog.appIconScale
    val value = label("$percent%", 18, accentInk)
    val preview = object : View(this) {
        // One fixed Metro glyph beside real app artwork, at small-tile scale.
        private val phone = getDrawable(R.drawable.g_phone)
        override fun onDraw(canvas: Canvas) {
            val gap = dp(6)
            val count = samples.size + 1
            val side = minOf(height, (width - (count - 1) * gap) / count).coerceAtLeast(1)
            val left = (width - count * side - (count - 1) * gap) / 2
            val top = (height - side) / 2
            for (i in 0 until count) {
                val app = samples.getOrNull(i - 1)
                val icon = app ?: phone ?: continue
                val size = if (app == null) side * .5f else
                    IconLibrary.scaledSide(side * IconLibrary.SMALL_FRACTION, percent, side * .9f)
                val inset = ((side - size) / 2).roundToInt()
                val save = canvas.save()
                canvas.translate((left + i * (side + gap)).toFloat(), top.toFloat())
                canvas.clipRect(0, 0, side, side)
                canvas.drawColor(accent)
                icon.setBounds(inset, inset, side - inset, side - inset)
                icon.draw(canvas)
                canvas.restoreToCount(save)
            }
        }
    }
    val slider = SeekBar(this).apply {
        min = IconLibrary.MIN_SCALE
        max = IconLibrary.MAX_SCALE
        progress = percent
        contentDescription = tr("原始应用图标")
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, n: Int, fromUser: Boolean) {
                percent = n
                value.text = "$n%"
                preview.invalidate()
            }
            override fun onStartTrackingTouch(bar: SeekBar) {}
            override fun onStopTrackingTouch(bar: SeekBar) {}
        })
    }
    val body = column().apply {
        pad(20, 12)
        addView(preview, FILL, dp(72))
        addView(row().apply {
            weight(label(tr("原始应用图标"), 17))
            addView(value)
        }, FILL, dp(48))
        addView(slider, FILL, dp(48))
    }
    fun applySize(size: Int) {
        if (catalog.appIconScale == size) return
        catalog.appIconScale = size
        refreshCatalogFaces()
        saved()
    }
    AlertDialog.Builder(this).setTitle(tr("图标大小") + " · " + tr("全局"))
        .setView(ScrollView(this).apply { addView(body) })
        .setNeutralButton(tr("恢复默认")) { _, _ -> applySize(100) }
        .setNegativeButton(tr("取消"), null)
        .setPositiveButton(tr("保存")) { _, _ -> applySize(percent) }
        .show()
}
