package com.metrostart.launcher

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import kotlin.concurrent.thread
import com.metrostart.launcher.PackSource.read

/** Simplified Chinese uses the source templates. English is an APK asset.
 * The six optional catalogs are verified text stored outside the APK. */
internal object LanguagePacks {
    const val SYSTEM = PackSource.SYSTEM
    const val BUILTIN = PackSource.BUILTIN
    const val ENGLISH = PackSource.ENGLISH
    private const val KEY = "ui.language"
    private const val AUTO = "ui.autoUpdateLanguage"
    private var english: Map<String, String>? = null
    private var running: PackUpdate? = null
    private val retryAfter = mutableMapOf<String, Long>()
    @Volatile var pendingRefresh = false
        private set

    private fun prefs(c: Context) = c.getSharedPreferences("metro.v1", Context.MODE_PRIVATE)
    private fun supported(tag: String) = tag == BUILTIN || tag == ENGLISH || tag in LanguageIndex.packs
    fun selection(c: Context) = prefs(c).getString(KEY, SYSTEM)?.takeIf(::supported) ?: SYSTEM
    private fun requested(c: Context) = selection(c).let {
        if (it == SYSTEM) PackSource.systemTag(c.resources.configuration.locales[0]) else it
    }
    fun automatic(c: Context) = prefs(c).getBoolean(AUTO, true)

    @Synchronized fun setAutomatic(c: Context, enabled: Boolean) {
        prefs(c).edit().putBoolean(AUTO, enabled).apply()
        if (enabled) {
            retryAfter.remove(requested(c))
            checkForUpdate(c)
        }
    }

    fun name(tag: String): String {
        val locale = Locale.forLanguageTag(tag)
        if (locale.language == "zh") {
            val script = locale.getDisplayScript(locale)
            val language = locale.getDisplayLanguage(locale)
            return if (script.contains(language)) script else script + language
        }
        return locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }
    }

    private fun file(c: Context, tag: String): AtomicFile {
        require(tag in LanguageIndex.packs)
        return AtomicFile(File(c.noBackupFilesDir, "languages/$tag.json"))
    }

    fun version(c: Context, tag: String): Int? {
        if (tag !in LanguageIndex.packs || !file(c, tag).baseFile.isFile) return null
        return PackSource.version(tag, prefs(c).getString("pack.$tag", null))
    }

    private fun decode(tag: String, bytes: ByteArray): Map<String, String> {
        val root = JSONObject(bytes.toString(Charsets.UTF_8))
        require(root.getInt("schema") == 1 && root.getString("tag") == tag)
        val strings = root.getJSONObject("strings")
        require(strings.length() > 0)
        return strings.keys().asSequence().associateWith { strings.get(it) as String }
    }

    // Stage, sync and verify before the single atomic replacement. No failure
    // during download, decoding or staging can truncate the previous version.
    private fun save(c: Context, pack: PackSource.Pack) {
        val target = file(c, pack.tag).baseFile
        val dir = requireNotNull(target.parentFile)
        check(dir.isDirectory || dir.mkdirs())
        val temp = File.createTempFile("pack-", ".tmp", dir)
        try {
            temp.outputStream().use { out ->
                out.write(pack.bytes)
                out.fd.sync()
            }
            check(temp.readBytes().contentEquals(pack.bytes))
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
        prefs(c).edit().putString("pack.${pack.tag}", pack.hash).apply()
        retryAfter.remove(pack.tag)
    }

    /** A manual download or a file chosen in the document picker. */
    fun install(c: Context, tag: String?, uri: Uri?): String {
        val pack = if (uri == null) {
            requireNotNull(tag)
            PackSource.fetch(tag, allowLegacy = version(c, tag) == null)
        } else {
            require(uri.scheme == "content")
            PackSource.verify(read(requireNotNull(c.contentResolver.openInputStream(uri))), tag)
        }
        decode(pack.tag, pack.bytes)
        synchronized(this) {
            require(requireNotNull(PackSource.version(pack.tag, pack.hash)) >= (version(c, pack.tag) ?: 0))
            save(c, pack)
            if (I18n.locale.toLanguageTag() == pack.tag) pendingRefresh = true
        }
        return pack.tag
    }

    private fun updateTicket(c: Context): PackUpdate? {
        val tag = I18n.locale.toLanguageTag()
        if (tag !in LanguageIndex.packs || tag != requested(c) || !automatic(c)) return null
        return PackUpdate.current(tag, version(c, tag), true, I18n.revision)
    }

    /** The APK's digest index is the update manifest. Checking a current,
     * absent or built-in language does not contact the server. */
    @Synchronized fun checkForUpdate(context: Context) {
        if (running != null) return
        val c = context.applicationContext
        val ticket = updateTicket(c) ?: return
        if (SystemClock.elapsedRealtime() < (retryAfter[ticket.tag] ?: 0)) return
        running = ticket
        thread(name = "MetroLanguageUpdate") {
            try {
                val pack = PackSource.fetch(ticket.tag, allowLegacy = false)
                decode(pack.tag, pack.bytes)
                synchronized(this) {
                    pendingRefresh = ticket.applyIfCurrent(pack, updateTicket(c)) { save(c, it) } || pendingRefresh
                }
            } catch (_: Exception) {
                synchronized(this) {
                    if (ticket == updateTicket(c))
                        retryAfter[ticket.tag] = SystemClock.elapsedRealtime() + PackUpdate.RETRY_MS
                }
            } finally {
                synchronized(this) { running = null }
            }
        }
    }

    @Synchronized fun remove(c: Context, tag: String): Boolean {
        val target = file(c, tag)
        target.delete()
        if (target.baseFile.exists()) return false
        prefs(c).edit().remove("pack.$tag").apply()
        retryAfter.remove(tag)
        if (selection(c) == tag) select(c, BUILTIN) else init(c)
        return true
    }

    @Synchronized fun select(c: Context, choice: String) {
        require(choice == SYSTEM || supported(choice))
        prefs(c).edit().putString(KEY, choice).apply()
        init(c)
    }

    private fun english(c: Context) = english ?: decode(ENGLISH, read(c.assets.open("metro-en.json")))
        .also { english = it }

    @Synchronized fun init(context: Context) {
        pendingRefresh = false
        val tag = requested(context)
        if (tag in LanguageIndex.packs && file(context, tag).baseFile.isFile) {
            val loaded = runCatching {
                val pack = PackSource.verify(read(file(context, tag).openRead()), tag)
                val strings = decode(tag, pack.bytes)
                // Recover if the process stopped between the rename and preference flush.
                if (prefs(context).getString("pack.$tag", null) != pack.hash)
                    prefs(context).edit().putString("pack.$tag", pack.hash).apply()
                strings
            }.getOrNull()
            if (loaded != null) {
                I18n.install(tag, loaded, if (tag == "zh-Hant") emptyMap() else english(context))
                return
            }
            prefs(context).edit().remove("pack.$tag").apply()
        }
        val fallback = if (tag == BUILTIN || tag == "zh-Hant") BUILTIN else ENGLISH
        if (selection(context) != SYSTEM && tag != fallback)
            prefs(context).edit().putString(KEY, fallback).apply()
        I18n.install(fallback, if (fallback == ENGLISH) english(context) else emptyMap())
    }
}
