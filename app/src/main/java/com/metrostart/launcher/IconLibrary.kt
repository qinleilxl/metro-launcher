package com.metrostart.launcher

/** Stable icon IDs are separate from app IDs. Several packages may share a glyph,
 * but changing one package or one profile must never affect any other instance. */
internal data class Glyph(
    val key: String,
    val name: String,
    val category: String,
    val packages: String,
    val aliases: String
) {
    fun matches(term: String) = term.isEmpty() || name.contains(term, true) ||
        key.contains(term, true) || aliases.contains(term, true) || packages.contains(term, true)
}

internal object IconLibrary {
    const val FOREGROUND = "adaptive-foreground"
    const val ORIGINAL = "original"
    const val AUTO_PREF = "icons.auto"
    fun preference(instance: String) = "icons.app.$instance"
    val all = bundledGlyphs()
    val categories = all.map { it.category }.distinct()
    private val byKey = all.associateBy { it.key }
    private val byPackage = buildMap {
        for (icon in all) for (pkg in icon.packages.split(' ')) {
            if (pkg.isNotEmpty()) put(pkg, icon)
        }
    }
    fun find(key: String?) = byKey[key]
    // A manual assignment can outlive the resource it referenced.
    fun currentChoice(key: String?): String? =
        if (key == ORIGINAL || key == FOREGROUND || ArtworkKey.icon(key)) key else find(key)?.key

    fun resolve(pkg: String, choice: String?, automatic: Boolean): Glyph? {
        if (choice == ORIGINAL || choice == FOREGROUND || ArtworkKey.icon(choice)) return null
        return find(choice) ?: if (automatic) byPackage[pkg] else null
    }
}
