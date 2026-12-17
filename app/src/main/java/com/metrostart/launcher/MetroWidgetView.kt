package com.metrostart.launcher

import android.appwidget.AppWidgetHostView
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.VectorDrawable
import android.os.Build
import android.util.SparseIntArray
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView
import java.util.WeakHashMap

/** Keep the provider's actual RemoteViews, including clicks, scrolling and live updates. */
internal class MetroWidgetView(private val home: HomeActivity) : AppWidgetHostView(home) {
    private var appliedAccent: Int? = null
    // The provider can replace list rows independently of the root layout.
    private val originals = WeakHashMap<Drawable, Int>()
    private data class Ink(val colors: ColorStateList, val radius: Float, val dx: Float, val dy: Float, val shadow: Int)
    private val ink = WeakHashMap<TextView, Ink>()
    private val icons = WeakHashMap<ImageButton, ColorFilter?>()

    fun refreshTheme() {
        val color = home.accent
        if (color == appliedAccent) return
        appliedAccent = color
        restoreSurfaces()
        if (Build.VERSION.SDK_INT >= 31) {
            // Only providers using Android's dynamic colors can use the extra accents.
            runCatching { setColorResources(accentResources(color)) }
        }
        styleSurfaces()
        invalidate()
    }

    private fun accentResources(color: Int): SparseIntArray {
        val mapping = SparseIntArray()
        // Keep light and dark variants distinct for provider-defined controls.
        for (palette in 1..3) {
            for (tone in intArrayOf(0, 10, 50, 100, 200, 300, 400, 500, 600, 700, 800, 900, 1000)) {
                val id = resources.getIdentifier("system_accent${palette}_$tone", "color", "android")
                if (id == 0) continue
                val tint = if (tone < 500) 255 else 0
                fun channel(value: Int) = tint + (value - tint) * minOf(tone, 1000 - tone) / 500
                mapping.put(id, Color.rgb(channel(Color.red(color)), channel(Color.green(color)), channel(Color.blue(color))))
            }
        }
        return mapping
    }

    override fun updateAppWidget(remoteViews: RemoteViews?) {
        // A provider can reuse the existing views and their drawables during reapply.
        restoreSurfaces()
        super.updateAppWidget(remoteViews)
        styleSurfaces()
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        styleSurfaces()
    }

    private fun restoreSurfaces() {
        icons.forEach { (button, original) -> button.colorFilter = original }
        icons.clear()
        ink.forEach { (label, original) ->
            label.setTextColor(original.colors)
            label.setShadowLayer(original.radius, original.dx, original.dy, original.shadow)
        }
        ink.clear()
        originals.forEach { (surface, original) ->
            if (surface is ColorDrawable) surface.color = original else surface.alpha = original
        }
        originals.clear()
    }

    private fun styleSurfaces() {
        val root = getChildAt(0) ?: return
        if (root.width <= 0) return
        val dp = resources.displayMetrics.density

        fun whiteLabel(label: TextView) {
            if (label is Button && label.background != null) return
            if (ink.containsKey(label)) {
                // A provider can set a new color on an existing row without replacing it.
                if (label.currentTextColor != Color.WHITE) label.setTextColor(Color.WHITE)
                return
            }
            ink[label] = Ink(label.textColors, label.shadowRadius, label.shadowDx, label.shadowDy, label.shadowColor)
            label.setTextColor(Color.WHITE)
            // Match tile lettering even on bright colors. A shadow keeps it legible on photos.
            label.setShadowLayer(1.6f * dp, 0f, .5f * dp, 0x99000000.toInt())
        }

        fun whiteIcon(button: ImageButton) {
            if (icons.containsKey(button) || button.width > root.width * .45f) return
            // Only standalone toolbar glyphs. Preserve square artwork and filled buttons.
            val bg = button.background
            if (bg != null && bg !is RippleDrawable && bg.alpha != 0) return
            if (button.drawable !is VectorDrawable && button.imageTintList == null) return
            icons[button] = button.colorFilter
            button.setColorFilter(Color.WHITE)
        }

        fun clearBackground(drawable: Drawable?) {
            if (drawable == null || originals.containsKey(drawable)) return
            val surface = drawable.mutate()
            originals[surface] = if (surface is ColorDrawable) surface.color else surface.alpha
            surface.alpha = 0
        }

        // Include full-width list rows, but leave compact chips, photos and controls intact.
        fun style(view: View, depth: Int, onTile: Boolean) {
            if (view.visibility == GONE || depth > 8) return
            val marked = view.id == android.R.id.background
            // A full-width action can encode its state in its background alone.
            // Never strip that drawable just because the control fills a row.
            val control = (view.isClickable || view.isLongClickable) &&
                (view !is ViewGroup || view.width < root.width || view.height < root.height)
            if (!control && (marked || view === root || (view is ViewGroup && view.width >= root.width * .80f))) {
                clearBackground(view.background)
                if (marked && view is ImageView) clearBackground(view.drawable)
            }
            // Text in a narrow column may still be on the tile. Exclude nested filled
            // surfaces instead of relying on the width of the text's immediate parent.
            val bg = view.background
            val bare = onTile && (bg == null || bg.alpha == 0 || bg is RippleDrawable || originals.containsKey(bg))
            if (bare) {
                if (view is TextView) whiteLabel(view)
                if (view is ImageButton) whiteIcon(view)
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) style(view.getChildAt(i), depth + 1, bare)
            }
        }
        style(root, 0, true)
    }

}
