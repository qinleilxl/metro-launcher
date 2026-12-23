package com.metrostart.launcher

internal enum class BackgroundMode(private val source: String) {
    SYSTEM("跟随系统"), LIGHT("纯白"), DARK("纯黑");
    val title get() = tr(source)

    fun isLight(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> !systemDark
        LIGHT -> true
        DARK -> false
    }

    companion object {
        // Keep the existing black canvas for upgrades, including custom wallpapers.
        fun read(saved: String?, upgrading: Boolean): BackgroundMode =
            entries.firstOrNull { it.name == saved } ?: if (upgrading) DARK else SYSTEM
    }
}
