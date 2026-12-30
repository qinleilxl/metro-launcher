package com.metrostart.launcher

import android.graphics.Canvas
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager.LayoutParams

/** ColorOS resumes HOME behind Quickstep, sometimes long before it reveals the window.
 * Draw only our own board, in memory, during that handoff. Never capture the display. */
internal class HomePreview(private val home: HomeActivity, private val root: View,
                           private val onFirstFrame: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val screen = WindowScreen(home) { if (!it) dismiss() }
    private var preview: View? = null
    private val timeout = Runnable { dismiss() }
    private val redraw = ViewTreeObserver.OnPreDrawListener {
        preview?.invalidate()
        true
    }

    fun show() {
        if (preview != null) return
        if (!LocalBridge.homeReturnActive || !root.isLaidOut || !root.isAttachedToWindow ||
            home.hasWindowFocus() || home.isInMultiWindowMode || home.display?.displayId != 0 ||
            home.window.attributes.flags and LayoutParams.FLAG_SECURE != 0 ||
            !Settings.canDrawOverlays(home)) return

        try {
            screen.watch()
            if (!screen.available) return screen.close()
            val params = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT,
                LayoutParams.TYPE_APPLICATION_OVERLAY, LayoutParams.FLAG_NOT_TOUCHABLE or
                    LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    LayoutParams.FLAG_HARDWARE_ACCELERATED or LayoutParams.FLAG_DIM_BEHIND,
                PixelFormat.OPAQUE).apply {
                // Android limits non-touchable overlay opacity. Dim the outgoing
                // wallpaper so its image doesn't bleed through the tiles.
                dimAmount = 1f
                title = "Metro Home preview"
                layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                setFitInsetsTypes(0)
            }
            val view = object : View(home) {
                override fun onDraw(canvas: Canvas) {
                    if (preview !== this) return
                    if (width != root.width || height != root.height || !root.isAttachedToWindow ||
                        !screen.available || !LocalBridge.homeReturnActive) {
                        main.post(timeout)
                        return
                    }
                    root.draw(canvas)
                }
            }
            view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            home.windowManager.addView(view, params)
            preview = view
            // The preview can spend several vsyncs waiting for its first
            // buffer. Start the tile clock only once that buffer is submitted.
            view.viewTreeObserver.registerFrameCommitCallback {
                if (preview === view) onFirstFrame()
            }
            root.viewTreeObserver.addOnPreDrawListener(redraw)
            main.postDelayed(timeout, 950L)
        } catch (failure: RuntimeException) {
            screen.close()
            dismiss()
            Log.w("MetroHome", "Home preview unavailable", failure)
        }
    }

    fun dismiss() {
        val view = preview ?: return
        preview = null
        main.removeCallbacks(timeout)
        root.viewTreeObserver.takeIf { it.isAlive }?.removeOnPreDrawListener(redraw)
        screen.close()
        runCatching { home.windowManager.removeViewImmediate(view) }
    }
}
