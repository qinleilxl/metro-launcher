package com.metrostart.launcher

/** Work queued for one RESUMED interval must not acquire focus in the next,
 * even when the same surface and display survive a fast task switch. */
internal class WindowInteraction {
    @Volatile var session: Any? = null
        private set

    fun resume() { session = Any() }
    fun pause() { session = null }
    fun accepts(ticket: Any?) = ticket != null && ticket === session
}

/** A wake broadcast must not bring back the previous user's windows. A late
 * Activity callback must likewise not undo SCREEN_OFF while power state lags. */
internal class WindowVisibility {
    enum class Event { CHECK, SCREEN_OFF, SCREEN_ON, USER_BACKGROUND, USER_FOREGROUND }

    private var awake = true
    private var foreground = true
    var available = false
        private set
    val waiting get() = awake && foreground && !available

    fun update(event: Event, unlocked: () -> Boolean): Boolean {
        when (event) {
            Event.SCREEN_OFF -> awake = false
            Event.SCREEN_ON -> awake = true
            Event.USER_BACKGROUND -> foreground = false
            Event.USER_FOREGROUND -> foreground = true
            Event.CHECK -> Unit
        }
        val next = awake && foreground && unlocked()
        if (next == available) return false
        available = next
        return true
    }
}
