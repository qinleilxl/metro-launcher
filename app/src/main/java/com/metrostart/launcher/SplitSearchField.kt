package com.metrostart.launcher

import android.content.Context
import android.graphics.Color
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText

/** A tap can return focus from a virtual display after EditText's own IME
 * request has already failed. Only retry for the field the user tapped. */
internal class SplitSearchField(context: Context) : EditText(context) {
    private var deadline = 0L
    private val showInput = Runnable { showWhenReady() }

    init {
        hint = tr("搜索应用")
        setSingleLine()
        textSize = 16f
        setTextColor(Color.WHITE)
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_FLAG_NO_FULLSCREEN
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        textSize = 16f
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val handled = super.onTouchEvent(event)
        // The first tap can be consumed taking focus, without performClick().
        // Let EditText handle selection, scrolling and cancelled gestures itself.
        if (handled && event.actionMasked == MotionEvent.ACTION_UP && isFocused && !hasSelection() &&
            event.x >= 0 && event.x < width && event.y >= 0 && event.y < height) openInput()
        return handled
    }

    fun openInput() {
        if (!isShown || !requestFocus()) return
        removeCallbacks(showInput)
        deadline = SystemClock.uptimeMillis() + 500L
        postOnAnimation(showInput)
    }

    private fun showWhenReady() {
        if (!isAttachedToWindow || !isShown || !isFocused || SystemClock.uptimeMillis() > deadline) return
        val ime = context.getSystemService(InputMethodManager::class.java) ?: return
        // isActive also makes the input manager reconcile a pending focus change.
        if (!hasWindowFocus() || !ime.isActive(this)) {
            postDelayed(showInput, 32L)
            return
        }
        if (Build.VERSION.SDK_INT >= 30) {
            if (rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true) return
            windowInsetsController?.let {
                it.show(WindowInsets.Type.ime())
                return
            }
        }
        ime.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(showInput)
        super.onDetachedFromWindow()
    }
}
