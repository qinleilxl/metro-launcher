package com.metrostart.launcher

/** Stable icon IDs are separate from app IDs. Several packages may share a glyph,
 * but changing one package or one profile must never affect any other instance. */
internal data class Glyph(
    val key: String,
    private val sourceName: String,
    private val sourceCategory: String,
    val packages: String,
    val aliases: String
) {
    val name get() = tr(sourceName)
    val category get() = tr(sourceCategory)
    fun matches(term: String) = term.isEmpty() || name.contains(term, true) || sourceName.contains(term, true) ||
        key.contains(term, true) || aliases.contains(term, true) || packages.contains(term, true)
}

internal object IconLibrary {
    const val FOREGROUND = "adaptive-foreground"
    const val ORIGINAL = "original"
    const val AUTO_PREF = "icons.auto"
    const val SCALE_PREF = "icons.appScale"
    const val MIN_SCALE = 70
    const val MAX_SCALE = 140
    const val SMALL_FRACTION = .60f

    // A manual tile size or fill takes precedence. Folder cells and list rows
    // leave less space for enlargement than standalone tiles.
    fun scaledSide(base: Float, percent: Int, limit: Float, custom: Boolean = false) =
        if (custom || percent == 100) base
        else minOf(limit, base * percent.coerceIn(MIN_SCALE, MAX_SCALE) / 100f)
    // Older releases saved the pair as two independent choices. Keep those
    // working without a migration, and leave foreground-only icons alone.
    fun paired(choice: String?, background: String, visible: Boolean) =
        choice == FOREGROUND && background == "adaptive" && visible

    // Only an explicit per-face choice overrides the drawer's accent. Global
    // tile defaults and wallpaper cutouts do not apply to the opaque list.
    fun drawerBackground(override: String?) = when (override) {
        "custom", "original", "picture", "adaptive" -> true
        else -> false
    }
    fun preference(instance: String) = "icons.app.$instance"
    val all = bundledGlyphs()
    val categories by Localized { all.map { it.category }.distinct() }
    private val byKey = all.associateBy { it.key }
    private val byPackage = buildMap {
        for (icon in all) for (pkg in icon.packages.split(' ')) {
            if (pkg.isNotEmpty()) put(pkg, icon)
        }
    }
    fun find(key: String?) = byKey[key]
    // A manual assignment can outlive the resource it referenced.
    fun currentChoice(key: String?): String? =
        if (key == ORIGINAL || key == FOREGROUND || ArtworkKey.icon(key) || PackIcon.read(key) != null) key
        else find(key)?.key

    fun resolve(pkg: String, choice: String?, automatic: Boolean): Glyph? {
        if (choice == ORIGINAL || choice == FOREGROUND || ArtworkKey.icon(choice)) return null
        return find(choice) ?: if (automatic) byPackage[pkg] else null
    }
}
