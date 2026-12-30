package com.metrostart.launcher

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

private class Response(url: URL, val status: Int, val to: String? = null,
                       val body: ByteArray = byteArrayOf()) : HttpURLConnection(url) {
    override fun getResponseCode() = status
    override fun getHeaderField(name: String?) = if (name == "Location") to else null
    override fun getContentLengthLong() = -1L
    override fun getInputStream() = body.inputStream()
    override fun connect() {}
    override fun usingProxy() = false
    override fun disconnect() {}
}

fun main() {
    val system = mapOf("en-IN" to "en", "pt-PT" to "pt-BR", "fr-CA" to "fr", "zh-TW" to "zh-Hant",
        "zh-HK" to "zh-Hant", "zh-MO" to "zh-Hant", "zh-Hans-HK" to "zh-Hans", "zh-Hant" to "zh-Hant",
        "de-AT" to "de", "it-IT" to "it", "ru-RU" to "ru", "ja-JP" to "en", "zh-CN" to "zh-Hans", "en-GB" to "en")
    system.forEach { (locale, tag) -> check(PackSource.systemTag(Locale.forLanguageTag(locale)) == tag) }
    LanguageIndex.packs.keys.forEach { tag ->
        val bytes = File("language-packs/metro-$tag.json").readBytes()
        val result = PackSource.fetch(tag) { url ->
            check(url.protocol == "https")
            if (url.host == "github.com") {
                check(url.path.endsWith("/languages-v11/metro-$tag.json"))
                Response(url, 302, "https://release-assets.githubusercontent.com/download")
            } else Response(url, 200, body = bytes)
        }
        check(result.tag == tag && result.bytes.contentEquals(bytes))
        check(result.hash == LanguageIndex.packs[tag] && PackSource.version(tag, result.hash) == 11)
        check(PackSource.verify(bytes).tag == tag)
        check(runCatching { PackSource.verify(bytes, "other") }.isFailure)
        check(runCatching { PackSource.verify(bytes + 0, tag) }.isFailure)
    }
    check(PackSource.version("fr", "e75ac274ce89b5012d714cc69b110e16a0e3fa890578788cbb53aae9554b48da") == 7)
    check(PackSource.version("fr", "e1ebcb8e8538b89d446f7f0765a2704ff508d41d76841e794d423fe16e2c5056") == 8)
    check(PackSource.version("fr", "8f3992d7351044cc228d6ecfe73da8f6e51b694da7f15956ebf27cc342fb5154") == 9)
    check(PackSource.version("fr", "0f6ba672b6857b8b3f02981c58f5373c4fa9fd9614f3e5aebf39e00c3e015ea2") == 10)
    val v1 = "1f9a208f023f4db60448b385a77695f0ce45ccb7c6a1dd1fa6a884faeecd7ce4"
    val v2 = "4d30be85bdb16c1d6475c073054bf48a7301c68d5ae1e731012a51bf9a66d02c"
    val v3 = "1da59260af617d01b6d406487326cf686b455ee53492f26e3fd34b1b25b08559"
    val v4 = "9e6c895fd82b6b7742eceb1d058b1333e51b29e81733cc19a9e32aa2bbdea3c1"
    check(PackSource.version("fr", "b281aec8a1874053c58ccb14254eae9919bb71cb54c2d4ebbaeb831197ad4799") == 6)
    check(PackSource.version("fr", "7ed658d0444b5ca705e4498b84c771ffbc5ecb1ef60ac513a54231fa7b336832") == 5)
    check(PackSource.version("fr", v4) == 4)
    check(PackSource.version("fr", v3) == 3)
    check(PackSource.version("fr", v1) == 1 && PackSource.version("fr", v2) == 2)
    check(PackSource.version("it", v1) == null && PackSource.version("fr", null) == null)
    check(LanguageIndex.packs.keys == setOf("zh-Hant", "fr", "de", "it", "pt-BR", "ru"))
    val requests = mutableListOf<String>()
    fun unavailable(url: URL): Response {
        requests.add(url.path.substringAfter("/download/"))
        return Response(url, 404)
    }
    for (tag in listOf("en", "zh-Hans", "unknown")) {
        check(runCatching { PackSource.fetch(tag, connect = ::unavailable) }.isFailure)
    }
    check(requests.isEmpty())
    check(runCatching { PackSource.fetch("fr", connect = ::unavailable) }.isFailure)
    check(requests == (11 downTo 1).map { "languages-v$it/metro-fr.json" })
    requests.clear()
    check(runCatching { PackSource.fetch("fr", allowLegacy = false, connect = ::unavailable) }.isFailure)
    check(requests == listOf("languages-v11/metro-fr.json"))
    val english = File("app/src/main/assets/metro-en.json").readBytes()
    check(runCatching { PackSource.verify(english) }.isFailure)
    val french = File("language-packs/metro-fr.json").readBytes()
    check(runCatching { PackSource.fetch("fr") { url ->
        if ("languages-v11" in url.path) Response(url, 404) else Response(url, 200, body = french)
    } }.isFailure) // A v10 URL must not serve a v11 file.
    var attempts = 0
    check(runCatching { PackSource.fetch("de") { url ->
        attempts++
        Response(url, 200, body = english)
    } }.isFailure && attempts == 1)
    for (target in listOf("http://github.com/a","https://example.com/b","https://github.com:9000/",
            "https://guest@github.com/","/loop")) {
        check(runCatching { PackSource.fetch("fr") { url ->
            if (url.path.endsWith(".json") || target == "/loop") Response(url, 307, target)
            else Response(url, 200)
        } }.isFailure)
    }
    check(runCatching { PackSource.fetch("fr") { Response(it, 404) } }.isFailure)
    check(runCatching { PackSource.fetch("fr") { Response(it, 200, body = ByteArray(1024*1024+1)) } }.isFailure)
    println("PASS: built-in and downloaded languages, v1-v11 integrity, fallback, redirects, limits and offline import.")
}
