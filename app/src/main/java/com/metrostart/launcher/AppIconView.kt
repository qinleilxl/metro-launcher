package com.metrostart.launcher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.view.View
import kotlin.math.roundToInt

/** Square, static artwork only. Never instantiate a live tile in a scrolling list. */
internal class AppIconView(private val home: HomeActivity, private val side: Int = home.dp(43)) : View(home) {
    private var ink: Drawable? = null
    private var base = 0
    private var layer: Drawable? = null
    private var picture: TilePicture? = null

    fun bind(icon: Drawable?, original: Boolean = false) {
        picture = null
        layer = null
        base = if (original) Color.TRANSPARENT else home.accent
        bindInk(icon, original)
    }

    private fun bindInk(icon: Drawable?, original: Boolean = false) {
        ink = icon
        val base = when {
            original -> side.toFloat()
            icon is AppSourceIcon -> side * .66f
            else -> (side - 2 * home.dp(4)).toFloat()
        }
        val inset = ((side - icon.scaledIconSide(base,side * .96f)) / 2).roundToInt()
        icon?.setBounds(inset, inset, side - inset, side - inset)
        invalidate()
    }

    fun bindApp(app: AppEntry, mode: Int, faceId: String) {
        if (mode == 2) return bind(home.catalog.sourceIcon(app,percent=100), original = true)
        if (mode == 1) return bindFace(faceId)
        val choice = home.catalog.iconChoice(app)
        val ownBackground = IconLibrary.drawerBackground(home.prefs.getString("face.$faceId.bg", null))
        if (ownBackground || choice == IconLibrary.FOREGROUND) {
            val style = home.faceStyle(faceId)
            if (IconLibrary.paired(choice, style.background, style.showIcon)) return bindFace(faceId, style)
            if (ownBackground) {
                // Keep the list's normal icon size. A picture-only tile can
                // stand on its own, but a plain swatch still needs a glyph.
                bindBackground(faceId, style)
                val icon = if (!style.showIcon && style.picture != null) null
                    else home.catalog.appIcon(app, false, choice)
                if (style.darkIcon) icon?.mutate()?.colorFilter = darkIconFilter
                return bindInk(icon)
            }
        }
        bind(home.catalog.appIcon(app, false, choice))
    }

    private fun bindBackground(id: String, style: FaceStyle) {
        val image = style.picture
        picture = image
        base = when (style.background) {
            // A list row has no wallpaper behind it. Keep monochrome glyphs legible.
            "transparent" -> if (style.darkIcon) Color.LTGRAY else if (home.palette.light) 0xff616161.toInt() else Color.TRANSPARENT
            "picture", "adaptive", "accent" -> home.accent
            else -> home.faceColor(id, style) or Color.BLACK
        }
        layer = home.catalog.styledBackground(id, style)?.apply { setBounds(0, 0, side, side) }
        if (image != null) home.artwork.render(image, side, side) { bmp ->
            // A recycled row may have changed app or display mode during decode.
            if (picture === image && bmp != null) {
                layer = BitmapDrawable(resources, bmp).apply { setBounds(0, 0, side, side) }
                invalidate()
            }
        }
    }

    fun bindFace(id: String, style: FaceStyle = home.faceStyle(id)) {
        bindBackground(id, style)
        ink = if (!style.showIcon) null else home.catalog.styledIcon(id, style)?.apply {
            if (style.darkIcon) mutate().colorFilter = darkIconFilter
            val base = if (this is AppSourceIcon) IconLibrary.SMALL_FRACTION else .66f
            val extent = if (style.fill) side else
                (scaledIconSide(side * base, side * .96f, style.scale != 100) * style.scale / 100f).roundToInt()
            val x = ((side - extent) * .5f + side * style.dx / 100f).roundToInt()
            val y = ((side - extent) * .5f + side * style.dy / 100f).roundToInt()
            setBounds(x, y, x + extent, y + extent)
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(base)
        layer?.draw(canvas)
        ink?.draw(canvas)
    }
}
