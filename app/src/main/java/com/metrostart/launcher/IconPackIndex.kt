package com.metrostart.launcher

/** Store a resource name rather than an integer ID, which can change on every update. */
internal data class PackIcon(val pack: String, val drawable: String) {
    val key get() = "pack:$pack/$drawable"

    companion object {
        private val packagePattern = Regex("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+")
        private val drawablePattern = Regex("[a-zA-Z_][a-zA-Z0-9_]{0,254}")
        fun validName(value: String) = drawablePattern.matches(value)

        fun read(value: String?): PackIcon? {
            if (value == null || !value.startsWith("pack:")) return null
            val pack = value.substringAfter(':').substringBefore('/')
            val drawable = value.substringAfter('/', "")
            return if (pack.length <= 255 && packagePattern.matches(pack) && validName(drawable))
                PackIcon(pack, drawable) else null
        }
    }
}

/** appfilter.xml uses both fully-qualified and .short activity names. Keep
 * distinct launchers of the same package separate unless all entries agree. */
internal class IconPackIndex {
    private val components = HashMap<String, String>()
    private val packages = HashMap<String, String>()
    private val single = HashMap<String, String>()
    private val names = linkedSetOf<String>()
    val icons: Set<String> get() = names

    private fun canonical(pkg: String, cls: String) =
        if (cls.startsWith('.')) "$pkg/$pkg$cls" else "$pkg/$cls"

    fun add(componentInfo: String?, drawableName: String) {
        val name = drawableName.trim().removePrefix("@drawable/")
        if (!PackIcon.validName(name)) return
        names.add(name)
        val component = componentInfo?.trim()?.removeSurrounding("ComponentInfo{", "}")?.trim() ?: return
        if (component.isBlank() || component.length > 1024) return
        val pkg = component.substringBefore('/').trim()
        val activity = component.substringAfter('/', "").trim()
        if (pkg.isBlank() || '/' in activity) return
        if (activity.isEmpty() || activity == "*") {
            packages.putIfAbsent(pkg, name)
            return
        }
        if (components.putIfAbsent(canonical(pkg, activity), name) != null) return
        val previous = single.putIfAbsent(pkg, name)
        if (previous != null && previous != name) single[pkg] = ""
    }

    fun match(pkg: String, id: String, aliasTarget: String? = null): String? {
        // Only use the component for artwork. Preferences remain scoped to the
        // original profile, even for copies of the same Android application.
        val component = id.substringAfterLast(':')
        if (component.substringBefore('/') != pkg) return null
        val cls = component.substringAfter('/', "")
        return components[canonical(pkg, cls)]
            ?: aliasTarget?.let { components[canonical(pkg, it)] }
            ?: packages[pkg]
            ?: single[pkg]?.ifEmpty { null }
    }
}
