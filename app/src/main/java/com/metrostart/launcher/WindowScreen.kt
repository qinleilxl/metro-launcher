package com.metrostart.launcher

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.UserManager
import com.metrostart.launcher.WindowVisibility.Event

/** Shared by the overlay and split host. All transitions run on the UI thread. */
internal class WindowScreen(private val owner: Context, private val changed: (Boolean) -> Unit) :
    BroadcastReceiver() {
    private val state = WindowVisibility()
    private val main = Handler(Looper.getMainLooper())
    private var watching = false
    val available get() = watching && state.available

    fun watch() {
        // Only protected system actions. USER_PRESENT can come from SystemUI's
        // own UID and be missed with RECEIVER_NOT_EXPORTED on Android 13+.
        owner.registerReceiver(this, IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_USER_BACKGROUND)
            addAction(Intent.ACTION_USER_FOREGROUND)
        })
        watching = true
        refresh()
    }

    override fun onReceive(context: Context, intent: Intent) {
        refresh(when (intent.action) {
            Intent.ACTION_SCREEN_OFF -> Event.SCREEN_OFF
            Intent.ACTION_SCREEN_ON -> Event.SCREEN_ON
            Intent.ACTION_USER_BACKGROUND -> Event.USER_BACKGROUND
            Intent.ACTION_USER_FOREGROUND -> Event.USER_FOREGROUND
            Intent.ACTION_USER_PRESENT -> Event.CHECK
            else -> return
        })
    }

    private fun unlocked(): Boolean {
        val keys = owner.getSystemService(KeyguardManager::class.java) ?: return false
        return owner.getSystemService(PowerManager::class.java)?.isInteractive == true &&
            !keys.isKeyguardLocked && !keys.isDeviceLocked &&
            (Build.VERSION.SDK_INT < 31 || owner.getSystemService(UserManager::class.java)?.isUserForeground == true)
    }

    fun refresh(event: Event = Event.CHECK, attempt: Int = 0): Boolean {
        if (!watching) return false
        main.removeCallbacksAndMessages(null)
        if (state.update(event, ::unlocked)) changed(state.available)
        // Wake without a secure lock may never send USER_PRESENT. Allow the
        // keyguard and power services to catch up, without polling while asleep.
        if (state.waiting && attempt < 5) main.postDelayed({ refresh(attempt = attempt + 1) }, 100L shl attempt)
        return available
    }

    fun close() {
        main.removeCallbacksAndMessages(null)
        if (watching) owner.unregisterReceiver(this)
        watching = false
    }
}
