package com.metrostart.launcher

/** Media sessions are scoped to a personal app. A missing binding is never a wildcard. */
internal object PlaybackRouting {
    // Keep Android's session order. A duplicate notification must not register
    // a second callback or replace the active controller for the same token.
    fun <T, K> sessions(active: List<T>, notifications: Collection<T>, token: (T) -> K) =
        (active.take(12) + notifications).distinctBy(token)

    fun owner(id: String, statusKey: String?, builtin: Boolean): String? {
        if ((builtin && id != "music") || AppInstance.secondary(id)) return null
        return statusKey?.takeIf { it.isNotBlank() && !AppInstance.secondary(it) }
    }

    // Android supplies a priority-ordered list. Prefer playing over paused within a package only.
    internal data class Candidate<T>(val pkg: String, val playing: Boolean, val session: T)

    fun <T> select(candidates: List<Candidate<T>>): Map<String, Candidate<T>> {
        val selected = mutableMapOf<String, Candidate<T>>()
        for (candidate in candidates) {
            val current = selected[candidate.pkg]
            if (current == null || (!current.playing && candidate.playing))
                selected[candidate.pkg] = candidate
        }
        return selected
    }
}
