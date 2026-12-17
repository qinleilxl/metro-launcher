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
    fun hide(): Boolean {
        if (store.pending() || store.read() != BUTTONS || !store.mark(true)) return false
        if (store.setFullScreen(1) && store.setNavigation(2) && store.read() == HIDDEN) return true
        restore()
        return false
    }

    fun restore(): Boolean {
        if (!store.pending()) return true
        if (store.read() != BUTTONS) {
            // Still try the second key if the first is rejected.
            store.setFullScreen(0)
            store.setNavigation(0)
        }
        return store.read() == BUTTONS && store.mark(false)
    }

    companion object {
        val BUTTONS = 0 to 0
        val HIDDEN = 1 to 2
    }
}
