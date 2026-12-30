package com.metrostart.launcher

import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent

/** Initialized before launching an app, so missing input support fails the session early.
 * The display is supplied by the service's live window, never by the incoming event. */
internal class WindowEngineInput {
    private val type = runCatching { Class.forName("android.hardware.input.InputManagerGlobal") }
        .getOrElse { Class.forName("android.hardware.input.InputManager") }
    private val manager = type.getMethod("getInstance").invoke(null)
    private val target = InputEvent::class.java.getMethod("setDisplayId", Int::class.java)
    private val inject = type.getMethod("injectInputEvent", InputEvent::class.java, Int::class.java)

    private fun send(display: Int, event: InputEvent, confirm: Boolean): Boolean {
        require(display > 0)
        target.invoke(event, display)
        // Wait for a dispatch result on the initial press only. Moves must not block on drawing.
        return inject.invoke(manager, event, if (confirm) 1 else 0) == true
    }

    fun back(display: Int): Boolean {
        val now = SystemClock.uptimeMillis()
        val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0, 0,
            KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)
        return send(display, down, true) && send(display, KeyEvent.changeAction(down, KeyEvent.ACTION_UP), false)
    }

    inner class Gesture(private val display: Int) {
        private var last: MotionEvent? = null

        fun cancel() {
            val previous = last ?: return
            last = null
            try {
                previous.action = MotionEvent.ACTION_CANCEL
                runCatching { send(display, previous, false) }
            } finally {
                previous.recycle()
            }
        }

        fun touch(source: MotionEvent): Boolean {
            val count = source.pointerCount
            if (count !in 1..16 || source.actionIndex >= count) return false
            val action = source.actionMasked
            when (action) {
                MotionEvent.ACTION_DOWN -> cancel()
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP,
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    // Resize/detach cancels the gesture. Ignore its stale tail.
                    if (last?.downTime != source.downTime) return true
                }
                else -> return false
            }
            // A MotionEvent dispatched to a child view still carries the original display's
            // raw coordinates/transform. Rebuild from local coordinates for the target canvas.
            val pointers = Array(count) { i ->
                MotionEvent.PointerProperties().apply {
                    id = source.getPointerId(i)
                    toolType = MotionEvent.TOOL_TYPE_FINGER
                }
            }
            val points = Array(count) { i ->
                MotionEvent.PointerCoords().apply {
                    x = source.getX(i)
                    y = source.getY(i)
                    pressure = source.getPressure(i)
                    size = source.getSize(i)
                }
            }
            if (points.any { !it.x.isFinite() || !it.y.isFinite() }) return false
            val event = MotionEvent.obtain(source.downTime, source.eventTime, source.action,
                count, pointers, points, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            try {
                if (!send(display, event, action == MotionEvent.ACTION_DOWN)) return false
                last?.recycle()
                last = if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP) null else event
                return true
            } finally {
                if (last !== event) event.recycle()
            }
        }
    }
}
