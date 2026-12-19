package com.metrostart.launcher

/** Personal shortcuts retain their old component IDs. For a second instance,
 * scope every activity alias to its Android profile, even before the first scan. */
internal object AppInstance {
    private const val PREFIX = "profile:"
    fun id(component: String, serial: Long?) =
        if (serial == null) component else "$PREFIX$serial:$component"
    fun secondary(id: String) = id.startsWith(PREFIX)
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
