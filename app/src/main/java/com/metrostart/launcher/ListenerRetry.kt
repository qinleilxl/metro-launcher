package com.metrostart.launcher

/** Rate limit framework requests, even when the listener repeatedly binds and dies. */
internal class ListenerRetry {
    private val intervals = longArrayOf(500L, 2500L, 8000L, 30_000L, 60_000L, 300_000L)
    private var stage = 0
    private var lastRequest: Long? = null
    private var connectedAt: Long? = null

    fun resume() { stage = 0 }

    fun connected(now: Long) { connectedAt = now }

    fun disconnected(now: Long) {
        // Only a stable connection starts a new episode. A long retry delay
        // or a brief bind followed by another disconnect must not reset it.
        connectedAt?.let { if (now - it >= 30_000L) resume() }
        connectedAt = null
    }

    fun delayMs(now: Long): Long? {
        if (connectedAt != null) return null
        val cooldown = lastRequest?.let { 2500L - (now - it) } ?: 0L
        return maxOf(intervals[stage], cooldown)
    }

    fun requested(now: Long) {
        lastRequest = now
        if (stage < intervals.lastIndex) stage++
    }
}
