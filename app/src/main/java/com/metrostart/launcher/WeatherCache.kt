package com.metrostart.launcher

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

/** Store just the selected city and fields needed for the tile, never raw responses. */
internal object WeatherCache {
    fun encode(place: WeatherPlace): String = JSONObject()
        .put("name", place.name).put("region", place.region).put("id", place.id)
        .put("lat", place.latitude).put("lon", place.longitude).put("tz", place.zone.id).toString()

    fun place(raw: String?): WeatherPlace? = runCatching {
        val p = JSONObject(raw ?: return null)
        WeatherPlace(p.requiredText("name"), p.optString("region"), p.requiredText("id"),
            p.getDouble("lat"), p.getDouble("lon"), ZoneId.of(p.requiredText("tz")))
    }.getOrNull()

    fun encode(data: WeatherReading): String {
        val days = JSONArray()
        for (d in data.days) {
            days.put(JSONObject().put("date", d.date.toString()).put("text", d.text)
                .put("code", d.code).put("high", d.high).put("low", d.low))
        }
        return JSONObject().put("temperature", data.temperature)
            .put("text", data.text).put("code", data.code).put("updated", data.updatedAt)
            .put("received", data.receivedAt).put("daily", days).put("feels", data.feelsLike)
            .put("humidity", data.humidity).put("wind", data.windScale).put("tz", data.zone.id)
            .put("aqi", data.aqi).put("aqiName", data.aqiName)
            .put("credits", JSONArray(data.credits)).toString()
    }

    fun reading(raw: String?, config: WeatherConfig, now: Long): WeatherReading? = runCatching {
        if (!config.hasRegion || raw == null) return null
        val data = JSONObject(raw)
        val zone = config.place?.zone ?: ZoneId.of(data.requiredText("tz"))
        fun number(key: String) = if (data.isNull(key)) null else data.getInt(key)
        val today = WeatherPolicy.date(now, zone)
        val days = data.getJSONArray("daily").objects().mapNotNull { d ->
            val date = LocalDate.parse(d.getString("date"))
            if (date < today || date > today.plusDays(6)) null else
                WeatherDay(date, d.requiredText("text"), d.getInt("code"), d.getInt("high"), d.getInt("low"))
        }
        WeatherReading(config.place?.name ?: config.city, data.getInt("temperature"), data.requiredText("text"),
            data.getInt("code"), data.getLong("updated"), data.getLong("received"), days, zone,
            number("feels"), number("humidity"), number("wind"), number("aqi"), data.opt("aqiName") as? String,
            data.getJSONArray("credits").strings()).takeIf { it.usable(now) }
    }.getOrNull()
}
