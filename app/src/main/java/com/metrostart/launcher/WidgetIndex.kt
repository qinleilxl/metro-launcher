package com.metrostart.launcher

import java.text.Collator
import java.text.Normalizer
import java.util.Locale

private fun searchKey(s: String) = Normalizer.normalize(s, Normalizer.Form.NFKC)
    .lowercase(Locale.ROOT).filterNot(Char::isWhitespace)

/** Keep the actual provider on each result. Labels can be identical even within one app. */
internal class WidgetIndex<T>(providers: List<T>, packageOf: (T) -> String,
                              appName: (String) -> String, widgetName: (T) -> String) {
    class Item<T>(val title: String, val provider: T) {
        val key = searchKey(title)
    }
    class Group<T>(val pkg: String, val title: String, val items: List<Item<T>>) {
        val key = searchKey(title)
    }

    private val all: List<Group<T>>
    init {
        val order = Collator.getInstance(Locale.CHINA)
        all = providers.groupBy(packageOf).map { (pkg, entries) ->
            val name = appName(pkg).trim().ifBlank { pkg }
            val items = entries.map { Item(widgetName(it).trim().ifBlank { name }, it) }
                .sortedWith(compareBy(order) { it.title })
            Group(pkg, name, items)
        }.sortedWith(compareBy<Group<T>, String>(order) { it.title }.thenBy { it.pkg })
    }

    fun find(query: String): List<Group<T>> {
        val key = searchKey(query)
        if (key.isEmpty()) return all
        return all.mapNotNull { group ->
            if (key in group.key) return@mapNotNull group
            val term = key.removePrefix(group.key)
            val hits = group.items.filter { key in it.key || term in it.key }
            if (hits.isEmpty()) null else Group(group.pkg, group.title, hits)
        }
    }
}
