package com.metrostart.launcher

/** Rate limit framework requests, even when the listener repeatedly binds and dies. */
internal class ListenerRetry {
    private var attempts = 0
    private var lastRequest: Long? = null

    fun resume() { attempts = 0 }

    fun delayMs(now: Long): Long? {
        val elapsed = lastRequest?.let { now - it } ?: Long.MAX_VALUE
        // A later, independent disconnect should get a fresh budget.
        if (elapsed >= 30_000L) attempts = 0
        val delay = when (attempts) {
            0 -> 500L
            1 -> 2500L
            2 -> 8000L
            else -> return null
        }
        return maxOf(delay, 2500L - elapsed)
    }

    fun requested(now: Long) {
        lastRequest = now
        attempts++
    }
}
