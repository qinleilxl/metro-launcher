package com.metrostart.launcher

/** Rate limit framework requests, even when the listener repeatedly binds and dies. */
internal class ListenerRetry {
    private val intervals = longArrayOf(500L, 2500L, 8000L, 30_000L, 60_000L, 300_000L)
    private var stage = 0
    private var lastRequest: Long? = null
    private var connectedAt: Long? = null
    private var lastReset: Long? = null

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

    // The first attempt is always a plain rebind. A missing callback after that,
    // or repeated failed reads on a live listener, can justify a fresh binding.
    fun beginReset(now: Long, failedReads: Boolean = false): Boolean {
        if (!failedReads && stage == 0) return false
        if (lastReset?.let { now - it < 60_000L } == true) return false
        lastReset = now
        return true
    }
}

/** Notification reads have a separate retry budget from media-session discovery. */
internal class NoticeSync {
    enum class Result { ACCEPT, RETRY_SOON, RETRY_LATER, RECONNECT }

    private var lastRead: Long? = null
    private var failedSince: Long? = null
    val ready get() = lastRead != null && failedSince == null

    fun due(now: Long) = lastRead?.let { now - it >= 30_000L } ?: true

    fun reset() {
        lastRead = null
        failedSince = null
    }

    fun read(now: Long, size: Int?, hasRankedNotifications: Boolean): Result {
        lastRead = now
        // Android can turn a failed binder read into an empty array. An empty
        // ranking too means a genuine clear, which must take effect immediately.
        if (size != null && (size > 0 || !hasRankedNotifications)) {
            failedSince = null
            return Result.ACCEPT
        }
        val start = failedSince ?: now.also { failedSince = it }
        return when {
            now - start < 600L -> Result.RETRY_SOON
            now - start < 3_100L -> Result.RETRY_LATER
            else -> Result.RECONNECT
        }
    }
}
