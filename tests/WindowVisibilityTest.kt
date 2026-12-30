package com.metrostart.launcher

import com.metrostart.launcher.WindowVisibility.Event

fun main() {
    val host = WindowInteraction()
    check(!host.accepts(null))
    repeat(10) {
        host.resume()
        val down = host.session
        check(host.accepts(down))
        host.pause()
        check(!host.accepts(down) && !host.accepts(null))
        host.resume() // Fast overview without detaching the texture
        check(!host.accepts(down) && host.accepts(host.session))
        host.pause()
    }
    val screen = WindowVisibility()
    val changes = mutableListOf<Boolean>()
    fun signal(event: Event = Event.CHECK, allowed: Boolean = true) {
        if (screen.update(event) { allowed }) changes.add(screen.available)
    }
    signal()
    signal()
    check(screen.available && !screen.waiting && changes == listOf(true))

    // A stale engine, display or lifecycle callback immediately after SCREEN_OFF
    // must not reattach even if the system still reports interactive/unlocked.
    signal(Event.SCREEN_OFF)
    signal()
    check(!screen.available && !screen.waiting)
    signal(Event.SCREEN_ON, false)
    signal(allowed = false) // keyguard can outlast USER_PRESENT
    check(!screen.available && screen.waiting)
    signal()
    signal()
    check(changes == listOf(true, false, true))

    // A device without a lock may only send a wake broadcast.
    signal(Event.SCREEN_OFF)
    signal(Event.SCREEN_ON)
    check(screen.available && changes.size == 5)

    // Foreground and screen signals may arrive in either order.
    signal(Event.USER_BACKGROUND)
    signal(Event.SCREEN_OFF)
    signal(Event.SCREEN_ON)
    signal()
    check(!screen.available && !screen.waiting)
    signal(Event.SCREEN_OFF)
    signal(Event.USER_FOREGROUND)
    signal()
    check(!screen.available && !screen.waiting)
    signal(Event.SCREEN_ON, false)
    signal(Event.USER_BACKGROUND)
    signal()
    check(!screen.available && !screen.waiting)
    signal(Event.USER_FOREGROUND)
    check(screen.available && changes.size == 7)

    // Starting behind the lock and re-locking without SCREEN_OFF both fail closed.
    val cold = WindowVisibility()
    check(!cold.update(Event.CHECK) { false } && cold.waiting)
    check(cold.update(Event.CHECK) { true } && cold.available)
    check(cold.update(Event.CHECK) { false } && !cold.available)
    println("PASS: window lock, wake without keyguard, delayed unlock and user switches")
}
