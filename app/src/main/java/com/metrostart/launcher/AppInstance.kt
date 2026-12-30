package com.metrostart.launcher

/** Personal shortcuts retain their old component IDs. For a second instance,
 * scope every activity alias to its Android profile, even before the first scan. */
internal object AppInstance {
    private const val PREFIX = "profile:"
    fun id(component: String, serial: Long?) =
        if (serial == null) component else "$PREFIX$serial:$component"
    fun secondary(id: String) = id.startsWith(PREFIX)
    fun serial(id: String): Long? {
        if (!secondary(id)) return null
        val part = id.substring(PREFIX.length).substringBefore(':', "")
        return part.toLongOrNull()?.takeIf { it >= 0 && it.toString() == part }
    }

    // Resolve the profile separately. Never feed a composite id directly to
    // ComponentName, or reinterpret an invalid profile as the owner.
    fun component(id: String): String? {
        if (id.length !in 3..1024) return null
        val name = if (secondary(id)) {
            val serial = serial(id) ?: return null
            id.removePrefix("$PREFIX$serial:")
        } else id
        return name.takeIf { it.indexOf('/') in 1 until it.lastIndex &&
            it.indexOf('/') == it.lastIndexOf('/') &&
            it.none { ch -> ch == ':' || ch.isWhitespace() || ch.isISOControl() } }
    }
    fun packageKey(id: String, resolved: String?): String =
        if (secondary(id)) id.substringBefore('/') else resolved ?: id.substringBefore('/', "")
}

/** Keep saved tile IDs stable when an app switches its launcher alias. */
internal class AppIndex<T>(entries: List<T>, idOf: (T) -> String) {
    private val byId = entries.associateBy(idOf)
    private val byInstance = entries.groupBy { AppInstance.packageKey(idOf(it), null) }

    fun exact(id: String) = byId[id]

    fun resolve(id: String): T? {
        exact(id)?.let { return it }
        if ('/' !in id) return null
        // Never guess between distinct launcher activities or cross profiles.
        return byInstance[AppInstance.packageKey(id, null)]?.singleOrNull()
    }
}
