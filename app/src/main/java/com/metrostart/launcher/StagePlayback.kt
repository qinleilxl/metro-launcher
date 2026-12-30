package com.metrostart.launcher

/** One display in one workspace. Keep only the tokens we actually asked to
 * pause. The same app can publish several sessions, including a cast receiver. */
internal class StagePlayback<T : Any> {
    class Session<T>(val token: T, val playing: Boolean, val command: (pause: Boolean) -> Unit)

    private var task: WindowTaskPolicy.Identity? = null
    private val paused = mutableMapOf<T, Long>()

    fun update(current: WindowTaskPolicy.Identity?, pause: Boolean, now: Long,
               localSessions: (WindowTaskPolicy.Identity) -> List<Session<T>>): Boolean {
        if (current != task) paused.clear()
        task = current
        if (current == null || (!pause && paused.isEmpty())) return false
        // A quick second Home can cancel the first return before the window
        // reattaches. Keep the original tokens until a confirmed return.
        val sessions = runCatching { localSessions(current) }.getOrDefault(emptyList())
        for (session in sessions.distinctBy { it.token }) {
            if (pause) {
                if (session.playing && runCatching { session.command(true) }.isSuccess)
                    paused[session.token] = now
            } else {
                val sent = paused[session.token] ?: continue
                // Transport commands are ordered, but playback-state callbacks
                // are asynchronous. On a fast return play must follow pause even
                // when the player still reports PLAYING. Never send a toggle.
                if (!session.playing || now - sent in 0L..500L) runCatching { session.command(false) }
            }
        }
        if (!pause) paused.clear()
        return paused.isNotEmpty()
    }
}
