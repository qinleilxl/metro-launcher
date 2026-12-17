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
