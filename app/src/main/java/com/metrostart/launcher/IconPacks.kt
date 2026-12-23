package com.metrostart.launcher

import android.content.Intent
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import android.util.Xml
import org.xmlpull.v1.XmlPullParser

internal data class PackSourceApp(val pkg: String, val label: String)

internal class InstalledIconPack(
    val source: PackSourceApp, val updated: Long, val index: IconPackIndex
) {
    fun match(app: AppEntry) = index.match(app.pkg, app.id,
        if (Build.VERSION.SDK_INT >= 31) app.activity?.activityInfo?.targetActivity else null)
}

/** Read foreign resources through PackageManager. Never run the pack's activities
 * or create a code-loading context. Discovery and XML parsing run on home.io. */
internal class IconPacks(private val home: HomeActivity) {
    private val pm = home.packageManager
    private val prefs = home.prefs
    private val resources = LruCache<String, Resources>(6)
    private val drawables = LruCache<String, Drawable.ConstantState>(96)
    @Volatile private var current: InstalledIconPack? = null
    val active get() = current?.takeIf { it.source.pkg == prefs.getString(PREF, null) }

    @Suppress("DEPRECATION")
    fun discover(): List<PackSourceApp> {
        val apps = linkedMapOf<String, PackSourceApp>()
        val intents = listOf(
            Intent("org.adw.launcher.THEMES"), Intent("org.adw.ActivityStarter.THEMES"),
            Intent("com.novalauncher.THEME"), Intent("ch.deletescape.lawnchair.ICONPACK"),
            Intent("com.gau.go.launcherex.theme"), Intent("com.sonymobile.home.ICON_PACK"),
            Intent(Intent.ACTION_MAIN).addCategory("com.anddoes.launcher.THEME")
        )
        for (intent in intents) {
            for (match in runCatching { pm.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())) {
                val info = match.activityInfo?.applicationInfo ?: continue
                val pkg = info.packageName
                if (pkg == home.packageName || !info.enabled) continue
                apps.getOrPut(pkg) {
                    PackSourceApp(pkg, runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg))
                }
            }
        }
        return apps.values.sortedBy { it.label.lowercase() }
    }

    // A package change, including a removed pack, must invalidate manual icons too.
    fun refresh() {
        resources.evictAll()
        drawables.evictAll()
        val pkg = prefs.getString(PREF, null) ?: return
        val next = load(pkg)
        if (prefs.getString(PREF, null) == pkg) current = next
    }

    fun select(pack: InstalledIconPack?) {
        current = pack
        prefs.edit().putString(PREF, pack?.source?.pkg).apply()
        home.refreshCatalogFaces()
    }

    @Suppress("DEPRECATION")
    fun load(pkg: String): InstalledIconPack? = runCatching {
        val info = pm.getPackageInfo(pkg, 0)
        val app = info.applicationInfo?.takeIf { it.enabled } ?: return null
        current?.takeIf { it.source.pkg == pkg && it.updated == info.lastUpdateTime }?.let { return it }
        val source = PackSourceApp(pkg, app.loadLabel(pm).toString())
        val res = resourcesFor(pkg)
        val index = IconPackIndex()
        readIndex(res, pkg, "appfilter", index)
        // drawable.xml often has hand-pickable variants absent from appfilter.
        readIndex(res, pkg, "drawable", index)
        if (index.icons.isEmpty()) return null
        InstalledIconPack(source, info.lastUpdateTime, index)
    }.getOrNull()

    private fun readIndex(res: Resources, pkg: String, name: String, index: IconPackIndex) {
        val xml = res.getIdentifier(name, "xml", pkg)
        if (xml != 0 && runCatching {
                res.getXml(xml).use { readItems(it, res, index) }
            }.isSuccess) return
        runCatching {
            res.assets.open("$name.xml").use { stream ->
                val parser = Xml.newPullParser()
                parser.setInput(stream, null)
                readItems(parser, res, index)
            }
        }
    }

    private fun readItems(xml: XmlPullParser, res: Resources, index: IconPackIndex) {
        var tags = 0
        while (tags < 100_000 && xml.next() != XmlPullParser.END_DOCUMENT) {
            if (xml.eventType != XmlPullParser.START_TAG) continue
            tags++
            if (xml.name != "item") continue
            val value = xml.getAttributeValue(null, "drawable") ?: continue
            // Compiled binary XML can contain resource IDs instead of names.
            val id = value.removePrefix("@").toIntOrNull()
            val name = if (id != null) runCatching { res.getResourceEntryName(id) }.getOrNull() ?: continue else value
            index.add(xml.getAttributeValue(null, "component"), name)
        }
    }

    private fun resourcesFor(pkg: String) = resources.get(pkg)
        ?: pm.getResourcesForApplication(pkg).also { resources.put(pkg, it) }

    fun automatic(entry: AppEntry): Drawable? {
        val pack = active ?: return null
        val name = pack.match(entry) ?: return null
        return drawable(PackIcon(pack.source.pkg, name))
    }

    fun drawable(icon: PackIcon): Drawable? = runCatching {
        val res = resourcesFor(icon.pack)
        val key = icon.key
        drawables.get(key)?.let { return it.newDrawable(res).mutate() }
        val id = res.getIdentifier(icon.drawable, "drawable", icon.pack)
        if (id == 0) return null
        res.getDrawable(id, null).mutate().also { drawable ->
            drawable.constantState?.let { drawables.put(key, it) }
        }
    }.getOrNull()

    private companion object {
        const val PREF = "icons.pack"
    }
}
