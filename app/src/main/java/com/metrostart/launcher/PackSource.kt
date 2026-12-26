package com.metrostart.launcher

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

/** A versioned, immutable set of plain-text files. Tests can supply local responses. */
internal object PackSource {
    const val SYSTEM = "system"
    const val BUILTIN = "zh-Hans"
    const val ENGLISH = "en"
    const val LATEST = 5
    private const val LIMIT = 1024 * 1024
    private const val RELEASES = "https://github.com/qinleilxl/metro-launcher/releases/download"
    // Previous releases stay valid offline, including after an APK upgrade.
    private val v1 = mapOf(
        "zh-Hant" to "c2f8c951073837409944008155bd49c927f15832e43957c02579d477e6ef8a39",
        "it" to "e8942aaaa6f7fc4a737afb8a919e755a6821999f8b3c31f857ecb47a71689e80",
        "fr" to "1f9a208f023f4db60448b385a77695f0ce45ccb7c6a1dd1fa6a884faeecd7ce4",
        "de" to "d1e02cdbf61c8afa7dbf0603f46ed886292a8591147eb17b7d23ce806a74eea1",
        "pt-BR" to "24080ccaa4895f8fb83767a3751a34bd953ab01703276ad1b047646b31ba2295",
        "ru" to "8ae76bf6e566b48a2d0d9759e85dd099ad9297f991ec2234d5fad94ed7c7e65e",
    )
    private val v2 = mapOf(
        "zh-Hant" to "6aa74e3b5ad87edb6a1279238fa2516b575db4170804bdea1e05bdc213dee039",
        "it" to "1ddc527d35c429ff3bb0a0eaf834491a5bc06df8cb09be54b40ab5705b2aebff",
        "fr" to "4d30be85bdb16c1d6475c073054bf48a7301c68d5ae1e731012a51bf9a66d02c",
        "de" to "68ad0fc567f34a8dae0fb2589a9347f2a093141e16bcfa2ede2c78d6edfb36c8",
        "pt-BR" to "9b9b135873a42c854c730f4f4ba15d887e2e22f115fc3f4b5a665fe15094f5e1",
        "ru" to "2ca3f2439d3c63978556d6529de3b6a260280febc16b260b56aef8a02c849a06",
    )
    private val v3 = mapOf(
        "zh-Hant" to "eed39c80146fde93ae16047fa468b2be6b2189054a06c348ca3b9b25f88ee5c8",
        "it" to "8ff461f6d8265c31e3b65255ebb595814537b462f801e2ba8aef4a5d6a74f2ad",
        "fr" to "1da59260af617d01b6d406487326cf686b455ee53492f26e3fd34b1b25b08559",
        "de" to "f830f65481aee837929acc7422e74c39e79e9d9b1051f57021fd7317d1b3f394",
        "pt-BR" to "854edfd19a8b6b890184e45279fa62139888c5e11ab9b44b3984ee6b69424731",
        "ru" to "e2bcd2b1e95ec97cf228ed8b351737e3f0ad928fd646760d161a490e773f92c4",
    )
    private val v4 = mapOf(
        "zh-Hant" to "c1cef86d8c2950e169be115f44f0bfaf836ab942b68e459ff1e1413f845fa53e",
        "it" to "c0d6db422486d23bdec70dc20a7be0405a5db797e1e2f9a491bc6aafb475f21c",
        "fr" to "9e6c895fd82b6b7742eceb1d058b1333e51b29e81733cc19a9e32aa2bbdea3c1",
        "de" to "0c39c4e90da0477ba6b9fd699d77974e3a7df6780e4558cffd1718577334e819",
        "pt-BR" to "d219fdf1c2e58a0934de05a388e9b963c96e59066defbdc3ed498dbbd6856fb5",
        "ru" to "62de087d4c0ad85a7b4c9f560146122f319158a073628ed5249f97be0550da96",
    )
    private val hosts = setOf("github.com", "release-assets.githubusercontent.com",
        "objects.githubusercontent.com", "github-releases.githubusercontent.com")

    fun systemTag(locale: Locale): String {
        if (locale.language == "pt") return "pt-BR"
        if (locale.language == "zh") {
            val traditional = locale.script == "Hant" ||
                (locale.script.isEmpty() && locale.country in setOf("HK", "MO", "TW"))
            return if (traditional) "zh-Hant" else BUILTIN
        }
        return listOf(locale.toLanguageTag(), locale.language + "-" + locale.script, locale.language)
            .firstOrNull { it in LanguageIndex.packs } ?: ENGLISH
    }

    fun version(tag: String, hash: String?): Int? = when {
        hash == null -> null
        hash == LanguageIndex.packs[tag] -> LATEST
        hash == v4[tag] -> 4
        hash == v3[tag] -> 3
        hash == v2[tag] -> 2
        hash == v1[tag] -> 1
        else -> null
    }

    class Pack(val tag: String, val hash: String, val bytes: ByteArray)

    fun verify(bytes: ByteArray, expected: String? = null): Pack {
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
        val tag = expected ?: LanguageIndex.packs.keys.first { version(it, sha) != null }
        require(version(tag, sha) != null)
        return Pack(tag, sha, bytes)
    }

    fun read(stream: InputStream): ByteArray = stream.use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val size = input.read(buffer)
            if (size < 0) break
            require(out.size() + size <= LIMIT)
            out.write(buffer, 0, size)
        }
        out.toByteArray()
    }

    fun fetch(tag: String, allowLegacy: Boolean = true,
              connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpsURLConnection }): Pack {
        require(tag in LanguageIndex.packs)
        // A missing new release may fall back on first install only. Never
        // downgrade an installed pack or retry failed integrity checks as v1.
        request(tag, LATEST, connect)?.let { return it }
        if (allowLegacy) for (older in LATEST - 1 downTo 1) {
            request(tag, older, connect)?.let { return it }
        }
        error("Unavailable language pack")
    }

    private fun request(tag: String, release: Int, connect: (URL) -> HttpURLConnection): Pack? {
        var url = URL("$RELEASES/languages-v$release/metro-$tag.json")
        repeat(4) {
            require(url.protocol == "https" && url.host in hosts && url.userInfo == null &&
                (url.port == -1 || url.port == 443))
            val conn = connect(url)
            try {
                conn.instanceFollowRedirects = false
                conn.useCaches = false
                conn.connectTimeout = 8000
                conn.readTimeout = 12000
                conn.setRequestProperty("Accept-Encoding", "identity")
                when (conn.responseCode) {
                    301, 302, 303, 307, 308 -> url = URL(url, requireNotNull(conn.getHeaderField("Location")))
                    200 -> {
                        require(conn.contentLengthLong <= LIMIT)
                        val pack = verify(read(conn.inputStream), tag)
                        require(version(tag, pack.hash) == release)
                        return pack
                    }
                    404, 410 -> return null
                    else -> error("Unavailable language pack")
                }
            } finally {
                conn.disconnect()
            }
        }
        error("Too many redirects")
    }
}

/** All work is tied to the active, already installed catalog. Re-evaluate the
 * ticket at commit time: a language change or deletion cancels a late response. */
internal data class PackUpdate(val tag: String, val from: Int, val revision: Any) {
    companion object {
        const val RETRY_MS = 30 * 60 * 1000L

        fun current(tag: String, version: Int?, enabled: Boolean, revision: Any): PackUpdate? {
            if (!enabled || tag !in LanguageIndex.packs || version == null ||
                version !in 1 until PackSource.LATEST) return null
            return PackUpdate(tag, version, revision)
        }
    }

    fun applyIfCurrent(pack: PackSource.Pack, current: PackUpdate?, save: (PackSource.Pack) -> Unit): Boolean {
        if (current != this || tag != pack.tag || PackSource.version(tag, pack.hash) != PackSource.LATEST)
            return false
        save(pack)
        return true
    }
}
