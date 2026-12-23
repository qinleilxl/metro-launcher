package com.metrostart.launcher

import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.roundToInt

internal fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }
internal fun JSONArray.strings() = (0 until length()).mapNotNull { opt(it) as? String }.filter { it.isNotBlank() }

internal object QWeather {
    private val language get() = if (I18n.locale.script == "Hant") "zh-hant" else I18n.locale.language
    private fun get(config: WeatherConfig, key: String, path: String): JSONObject {
        val host = QWeatherPolicy.host(config.host) ?: throw WeatherError(tr("请检查和风天气 API Host"))
        return WeatherHttp.request(URL("https://" + host + path), key)
    }

    fun lookup(config: WeatherConfig, key: String): List<WeatherPlace> {
        val response = get(config, key, "/geo/v2/city/lookup?lang=$language&number=10&location=" + parameter(config.city))
        val places = response.optJSONArray("location")?.objects().orEmpty().mapNotNull { item ->
            runCatching {
                val name = item.requiredText("name")
                val region = listOf("adm2", "adm1", "country").mapNotNull { item.opt(it) as? String }
                    .filter { it.isNotBlank() && it != name }.distinct().joinToString(" ")
                val zone = runCatching { ZoneId.of(item.requiredText("tz")) }
                    .getOrElse { ZoneOffset.of(item.requiredText("utcOffset")) }
                WeatherPlace(name, region, item.requiredText("id"), item.getDouble("lat"), item.getDouble("lon"), zone)
            }.getOrNull()
        }.distinctBy { it.id }
        if (places.isEmpty()) throw WeatherError(QWeatherPolicy.error(204))
        return places
    }

    private fun JSONObject.celsius(name: String): Int {
        val temp = getJSONObject(name)
        require(temp.optString("unit") in listOf("°C", "℃", "C"))
        val value = temp.getDouble("value")
        require(value in -100.0..70.0)
        return value.roundToInt()
    }

    private fun JSONObject.credits() = optJSONObject("metadata")?.optJSONArray("attributions")?.strings().orEmpty()

    private fun forecast(response: JSONObject, zone: ZoneId, received: Long): List<WeatherDay> {
        val today = WeatherPolicy.date(received, zone)
        return response.getJSONArray("days").objects().mapNotNull { item ->
            runCatching {
                val date = OffsetDateTime.parse(item.requiredText("forecastStartTime"))
                    .atZoneSameInstant(zone).toLocalDate()
                require(date >= today && date <= today.plusDays(6))
                val condition = item.getJSONObject("daytime").getJSONObject("condition")
                WeatherDay(date, condition.requiredText("text"), QWeatherPolicy.glyph(condition.optInt("code", -1)),
                    item.celsius("temperatureMax"), item.celsius("temperatureMin"))
            }.getOrNull()
        }.distinctBy { it.date }.sortedBy { it.date }
    }

    // The first index isn't always the Chinese AQI. Prefer the local Chinese standard when supplied.
    private fun airIndex(response: JSONObject): Pair<Int, String>? {
        val indexes = response.getJSONArray("indexes").objects().filter { it.optDouble("aqi") in 0.0..1000.0 }
        val index = indexes.firstOrNull { it.optString("code") == "cn-mee" }
            ?: indexes.firstOrNull { it.optString("code") != "qaqi" } ?: indexes.firstOrNull() ?: return null
        return index.getDouble("aqi").roundToInt() to index.requiredText("name")
    }

    private inline fun <T> optional(fetch: () -> T): T? = try {
        fetch()
    } catch (e: InterruptedException) {
        throw e
    } catch (_: Exception) {
        // Current conditions still work when an optional product is unavailable.
        null
    }

    private fun current(config: WeatherConfig, key: String, coords: String): JSONObject =
        get(config, key, "/weather/v1/current/$coords?lang=$language&localTime=true")

    fun verify(config: WeatherConfig, key: String) {
        // Check the required product only. This public point never becomes a saved location.
        val response = current(config, key, "39.91/116.40")
        response.celsius("temperature")
        response.getJSONObject("condition").requiredText("text")
        OffsetDateTime.parse(response.requiredText("validTime"))
    }

    fun load(config: WeatherConfig, key: String, point: WeatherPoint? = null): WeatherReading {
        val place = config.place
        val coords = if (config.automatic) requireNotNull(point).path()
            else WeatherPoint(requireNotNull(place).latitude, place.longitude).path()
        val zone = place?.zone ?: ZoneId.systemDefault()
        val current = current(config, key, coords)
        val received = System.currentTimeMillis()
        val condition = current.getJSONObject("condition")
        val time = OffsetDateTime.parse(current.requiredText("validTime")).atZoneSameInstant(zone)
        val reading = WeatherReading(
            place?.name ?: config.city, current.celsius("temperature"), condition.requiredText("text"),
            QWeatherPolicy.glyph(condition.optInt("code", -1), time.hour !in 6..18),
            time.toInstant().toEpochMilli(), received, emptyList(), zone,
            feelsLike = optional { current.celsius("feelsLike") },
            humidity = current.optDouble("humidity").takeIf { it in 0.0..1.0 }?.let { (it * 100).roundToInt() },
            windScale = current.optJSONObject("wind")?.optInt("scale", -1)?.takeIf { it in 0..17 }
        )
        if (!reading.usable(received)) throw WeatherError(tr("实况时间异常或已过期，请检查手机时间或稍后重试"))
        val credits = current.credits().toMutableSet()
        val days = optional {
            val daily = get(config, key, "/weather/v1/daily/$coords?days=7&lang=$language&localTime=true")
            forecast(daily, zone, received).also { if (it.isNotEmpty()) credits.addAll(daily.credits()) }
        }
        val air = if (config.air) optional {
            val airData = get(config, key, "/airquality/v1/current/$coords?lang=$language")
            airIndex(airData)?.also { credits.addAll(airData.credits()) }
        } else null
        return reading.copy(days = days.orEmpty(), aqi = air?.first, aqiName = air?.second, credits = credits.toList())
    }
}
