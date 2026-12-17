package com.metrostart.launcher

import org.json.JSONObject
import java.io.IOException
import java.net.URL
import java.net.URLEncoder
import java.util.zip.GZIPInputStream
import javax.net.ssl.HttpsURLConnection

internal class WeatherError(val hint: String, val status: Int? = null) : Exception(hint)
internal fun parameter(value: String): String = URLEncoder.encode(value, "UTF-8")
internal fun JSONObject.requiredText(key: String): String = (get(key) as String).trim().also {
    require(it.isNotBlank() && it.none(Char::isISOControl))
}

/** Keep the credential out of URLs, redirects and error messages. */
internal object WeatherHttp {
    fun request(url: URL, apiKey: String): JSONObject {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        require(url.protocol == "https" && url.userInfo == null && url.port == -1)
        require(QWeatherPolicy.host(url.host) == url.host && QWeatherPolicy.key(apiKey))
        val conn = url.openConnection() as HttpsURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.connectTimeout = 6000
            conn.readTimeout = 6000
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("Accept-Encoding", "gzip")
            conn.setRequestProperty("X-QW-Api-Key", apiKey)
            val status = conn.responseCode
            val stream = if (status == 200) conn.inputStream else conn.errorStream
            val json = stream?.use { raw ->
                val input = if (conn.contentEncoding.equals("gzip", true)) GZIPInputStream(raw) else raw
                input.bufferedReader(Charsets.UTF_8).use { reader ->
                    val buffer = CharArray(4096)
                    val out = StringBuilder()
                    while (true) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        val size = reader.read(buffer)
                        if (size < 0) break
                        if (out.length + size > 256 * 1024) throw IOException()
                        out.append(buffer, 0, size)
                    }
                    runCatching { JSONObject(out.toString()) }.getOrNull()
                }
            }
            val problem = json?.optJSONObject("error")
            val code = if (status != 200) status else problem?.optInt("status", 500)
                ?: json?.optInt("code", status) ?: status
            if (json == null || code != 200 || json.has("error")) {
                // Only match known error types. Never display a server message, URL or credential.
                val type = problem?.optString("type")?.takeIf { it.isNotBlank() } ?: problem?.optString("title").orEmpty()
                throw WeatherError(QWeatherPolicy.error(code, type, url.path.startsWith("/geo/")), code)
            }
            return json
        } finally {
            conn.disconnect()
        }
    }
}
