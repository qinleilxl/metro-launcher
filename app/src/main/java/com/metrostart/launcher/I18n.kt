package com.metrostart.launcher

import java.util.Locale

/** Replace an entire catalog at once. Worker callbacks always see a complete snapshot. */
internal object I18n {
    private class Catalog(val locale: Locale, val strings: Map<String, String>,
                          val fallback: Map<String, String> = emptyMap()) {
        val revision = Any()
    }
    @Volatile private var current = Catalog(Locale.forLanguageTag("zh-Hans"), emptyMap())
    val locale get() = current.locale
    val revision get() = current.revision

    fun install(tag: String, strings: Map<String, String>, fallback: Map<String, String> = emptyMap()) {
        current = Catalog(Locale.forLanguageTag(tag), strings, fallback)
    }

    fun text(source: String) = current.let { it.strings[source] ?: it.fallback[source] ?: source }
}

internal fun tr(source: String) = I18n.text(source)
private val slot = Regex("""\{([0-9]+)\}""")

/** Substitute once. Braces, dollar signs and user-provided names are literal data. */
internal fun tr(source: String, vararg args: Any?): String = slot.replace(tr(source)) { match ->
    val index = match.groupValues[1].toIntOrNull()
    if (index != null && index in args.indices) args[index].toString() else match.value
}

/** Long-lived labels (including built-in tiles) must survive an in-process language switch. */
internal class Localized<T : Any>(private val create: () -> T) {
    private var cache: Pair<Any, T>? = null
    @Synchronized operator fun getValue(owner: Any?, property: kotlin.reflect.KProperty<*>): T {
        val revision = I18n.revision
        return cache?.takeIf { it.first === revision }?.second ?: create().also { cache = revision to it }
    }
}
