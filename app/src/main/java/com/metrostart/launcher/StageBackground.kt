package com.metrostart.launcher

import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowInsetsController
import android.view.WindowManager
import java.util.concurrent.ExecutorService

/** The workspace may outlive Home, including several replacements of localWall.jpg. */
internal class StageBackground(
    private val root: View, private val window: Window, private val prefs: SharedPreferences,
    private val worker: ExecutorService
) : SharedPreferences.OnSharedPreferenceChangeListener, View.OnAttachStateChangeListener {
    private enum class Surface { SPLIT, SYSTEM, PHOTO, WHITE, BLACK }
    private data class Photo(val name: String, val revision: Long)
    private var surface: Surface? = null
    private var active = false
    private var pending: Photo? = null
    private var loaded: Photo? = null

    init { root.addOnAttachStateChangeListener(this) }

    fun show(stage: Boolean) {
        if (active != stage) {
            active = stage
            if (stage) prefs.registerOnSharedPreferenceChangeListener(this)
            else prefs.unregisterOnSharedPreferenceChangeListener(this)
        }
        refresh()
    }

    override fun onViewAttachedToWindow(view: View) {
        if (active) {
            prefs.registerOnSharedPreferenceChangeListener(this)
            refresh()
        }
    }

    override fun onViewDetachedFromWindow(view: View) {
        prefs.unregisterOnSharedPreferenceChangeListener(this)
        pending = null
    }

    override fun onSharedPreferenceChanged(shared: SharedPreferences, key: String?) {
        if (active && (key == null || key == "wall" || key.startsWith("wall.") ||
                key == "showWall" || key == "backgroundMode")) refresh()
    }

    private fun refresh() {
        val name = prefs.getString("wall", "").orEmpty()
        val mode = BackgroundMode.read(prefs.getString("backgroundMode", null),
            prefs.contains("deviceOnlyV2") || prefs.contains("layout"))
        val night = root.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val solid = if (mode.isLight(night == Configuration.UI_MODE_NIGHT_YES)) Surface.WHITE else Surface.BLACK
        val next = when {
            !active -> Surface.SPLIT
            !prefs.getBoolean("showWall", true) -> solid
            name.isBlank() -> Surface.SYSTEM
            else -> Surface.PHOTO
        }
        if (next != Surface.PHOTO) {
            loaded = null
            pending = null
            applySurface(next)
            return
        }
        val photo = Photo(name, prefs.getLong(SavedWallpaper.REVISION, 0L))
        val current = root.background as? Crop
        val cached = if (name == "localWall") SavedWallpaper.image else null
        val image = cached ?: current?.takeIf { loaded == photo }?.bitmap
        if (image != null) {
            pending = null
            val position = prefs.savedWallpaperPosition()
            if (current?.bitmap !== image || current.position != position)
                root.background = Crop(root.resources, image, position)
            loaded = photo
            applySurface(next)
            return
        }
        // A cold launch from Recents can precede restoration of the desktop.
        // A later save, hide or teardown supersedes this read.
        if (pending == photo || worker.isShutdown) return
        pending = photo
        val context = root.context.applicationContext
        worker.execute {
            val decoded = Pictures(context).get(name)
            root.post {
                if (pending !== photo || !root.isAttachedToWindow) return@post
                pending = null
                if (decoded == null) {
                    applySurface(solid)
                } else {
                    if (name == "localWall") SavedWallpaper.remember(decoded)
                    root.background = Crop(root.resources, decoded, prefs.savedWallpaperPosition())
                    loaded = photo
                    applySurface(Surface.PHOTO)
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun applySurface(next: Surface) {
        if (next == surface) return
        surface = next
        val system = next == Surface.SYSTEM
        val light = next == Surface.WHITE
        val flag = WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER
        if (system) window.addFlags(flag) else window.clearFlags(flag)
        window.statusBarColor = if (next == Surface.SPLIT) Color.BLACK else Color.TRANSPARENT
        window.setBackgroundDrawable(ColorDrawable(if (system) Color.TRANSPARENT else Color.BLACK))
        if (Build.VERSION.SDK_INT >= 30) {
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
            window.insetsController?.setSystemBarsAppearance(if (light) mask else 0, mask)
        } else {
            val mask = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            val decor = window.decorView
            decor.systemUiVisibility = if (light) decor.systemUiVisibility or mask else decor.systemUiVisibility and mask.inv()
        }
        if (next != Surface.PHOTO) root.background = ColorDrawable(when {
            system -> Color.TRANSPARENT
            light -> Color.WHITE
            else -> Color.BLACK
        })
    }

    private class Crop(resources: Resources, image: Bitmap, val position: WallpaperPosition) :
        BitmapDrawable(resources, image) {
        private val dest = RectF()
        override fun draw(canvas: Canvas) {
            if (bounds.isEmpty) return
            val frame = position.frame(bitmap.width, bitmap.height, bounds.width(), bounds.height())
            dest.set(frame.left, frame.top, frame.left + frame.width, frame.top + frame.height)
            canvas.drawBitmap(bitmap, null, dest, paint)
        }
    }
}
