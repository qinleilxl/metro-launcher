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
    const val LATEST = 11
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
    private val v5 = mapOf(
        "zh-Hant" to "d1c9b38b33139db26b56c5893ab07769099526c8f473128ec249fec173000d0d",
        "it" to "1ee38149e2cca92239c085316f06ad6d653244a2491391ee259fa3da071b9b8f",
        "fr" to "7ed658d0444b5ca705e4498b84c771ffbc5ecb1ef60ac513a54231fa7b336832",
        "de" to "3750d6d4f8942181e8fc2e4ffa6cad5db7fa20343ab4a0082d3a78b0dedd4a99",
        "pt-BR" to "5ac22029e839e4c4404a5ee197f8007ad931ceaf2fd03e5ec1d8aad504daabca",
        "ru" to "6d10e46216126037017e85fbf8b399cd301ca605e3158aa2c48740bed2b24209",
    )
    private val v6 = mapOf(
        "zh-Hant" to "e68084b0299e6efbc4e9dc3f86462dff5f1c9144885e2badcf1bacae8578fd27",
        "it" to "eeabee5ffe0da222c7a3d4b26b1eb46c6acdce0e4df6bb237ffd6ebc1f8f5c90",
        "fr" to "b281aec8a1874053c58ccb14254eae9919bb71cb54c2d4ebbaeb831197ad4799",
        "de" to "54c45ca8870c61804decb153d40cefa5e5c343192211a1185ddbe7f27d46db61",
        "pt-BR" to "5dc5b32ccb10a8e99a0d54573646179681f312016785577b30aa206e1cf435c1",
        "ru" to "e3aab826e9db23e33a0596fd3ed7f205304af32a3d7ef9136cbef2e5b4e20576",
    )
    private val v7 = mapOf(
        "zh-Hant" to "92b6a0e6753213caf4e5b391bf14f038058cb555ca6761a8bf3053b1ff76971e",
        "it" to "049fd4acad54856b2a5fd938dcd33256cdb6a2523e9467f78b2bf700ca1797ae",
        "fr" to "e75ac274ce89b5012d714cc69b110e16a0e3fa890578788cbb53aae9554b48da",
        "de" to "2b271b9cc31f8502943d9149a7c2bb204537c17b84eea4f797d7563b32e60817",
        "pt-BR" to "5dede5c44b6c448551028751babca6e2bff6c834098cafdad11ac7bfa767727e",
        "ru" to "1b0c57a2038e8045ef957bcf2b81a88a7cdaf6dd464a5d7831882a4e04f56f05",
    )
    private val v8 = mapOf(
        "zh-Hant" to "35bec99b06091d0591c7b393ba81a74f195c0ddf5b8910dfac2f28a5049838fb",
        "it" to "e873d69b6e381e2e71e3e60814e2c58faac529c3ff78d86e2269d7da91ce5137",
        "fr" to "e1ebcb8e8538b89d446f7f0765a2704ff508d41d76841e794d423fe16e2c5056",
        "de" to "b0c0399e6610d6510d13ce3856e3c62f8a440524b64b1b40925311a7710155b6",
        "pt-BR" to "e0e2b9e7abc0d0e92a2fbae80674eaeb8a5696a0d267df000d8d941761cb9f29",
        "ru" to "27863bcfbfc7cf9779fcfcd834ef005e4f0dfda8086f58c4bed3d1c4bc3ab05b",
    )
    private val v9 = mapOf(
        "zh-Hant" to "c45abdfc10da5642b60fc86103275dcca1c17983fcc1358be54bb9c3ad01fc70",
        "it" to "67d1840fb4fae64bca93d99db3df2d14c13b91ac5c4e40ccf0a3b7a56cf245a6",
        "fr" to "8f3992d7351044cc228d6ecfe73da8f6e51b694da7f15956ebf27cc342fb5154",
        "de" to "1722114624fa3b3dbc4bf1063fc9391a4608f52f4d0546759214185783c16120",
        "pt-BR" to "3e9140249fe4fae0daba8acd11125e018c76b7f7e3bde3da63c3c2cba6132f10",
        "ru" to "8007ca3aad9e3049f81c49a7eb7e80f37a5f57f66952cd0f96d580b768838089",
    )
    private val v10 = mapOf(
        "zh-Hant" to "39e666d8c70e1c1719e142c5300b39f9138978fa627e4397ed819b4f79893852",
        "it" to "de72e9a3b86e3db694c6a36d92afb98c0b6afc0cf25defcb9a2e58355f1bf70c",
        "fr" to "0f6ba672b6857b8b3f02981c58f5373c4fa9fd9614f3e5aebf39e00c3e015ea2",
        "de" to "6af3a10308249dce0079670c98363191b5ab862761fa8521976332b4ab595fed",
        "pt-BR" to "dd722c9b25cc2e45aa21eaba6de5a2282eea8ce7e1413470e5a1f7384538da2d",
        "ru" to "80c9d0f6c41d2de100ef2caa68ead07d18c96883739d97a06e328e0e84f7401f",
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
        hash == v10[tag] -> 10
        hash == v9[tag] -> 9
        hash == v8[tag] -> 8
        hash == v7[tag] -> 7
        hash == v6[tag] -> 6
        hash == v5[tag] -> 5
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
