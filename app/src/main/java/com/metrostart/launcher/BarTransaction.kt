package com.metrostart.launcher

/** Only allow a transition from known three-button settings. Record recovery before either write. */
internal interface BarStore {
    fun read(): Pair<Int, Int>?
    fun pending(): Boolean
    fun mark(value: Boolean): Boolean
    fun setFullScreen(value: Int): Boolean
    fun setNavigation(value: Int): Boolean
}

internal class BarTransaction(private val store: BarStore) {
    private var canRetry = false

    fun hide(): Boolean {
        if (store.pending() || store.read() != BUTTONS || !store.mark(true)) return false
        canRetry = true
        if (store.setFullScreen(1) && store.setNavigation(2) && checkHidden(retryPartial = true)) return true
        restore()
        return false
    }

    // During the initial foreground request a ROM can reset one write while
    // processing the other. Retry only the missing key, once per explicit trial.
    fun checkHidden(retryPartial: Boolean): Boolean {
        if (!store.pending()) return false
        val actual = store.read()
        if (actual == HIDDEN) return true
        if (!retryPartial || !canRetry) return false
        canRetry = false
        val written = when (actual) {
            0 to 2 -> store.setFullScreen(1)
            1 to 0 -> store.setNavigation(2)
            else -> false
        }
        return written && store.read() == HIDDEN
    }

    // Observing an external switch to buttons must never write either system key.
    fun clearIfRestored() = store.pending() && store.read() == BUTTONS && store.mark(false)

    fun restore(): Boolean {
        canRetry = false
        if (!store.pending()) return true
        if (store.read() != BUTTONS) {
            // Still try the second key if the first is rejected.
            store.setFullScreen(0)
            store.setNavigation(0)
        }
        return clearIfRestored()
    }

    companion object {
        val BUTTONS = 0 to 0
        val HIDDEN = 1 to 2
    }
}
