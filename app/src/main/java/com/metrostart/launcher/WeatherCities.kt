package com.metrostart.launcher

import java.io.InputStream
import java.text.Normalizer
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Read the small, population-ordered GeoNames subset on the weather worker. */
internal class WeatherCities(input: InputStream) {
    private val names = HashMap<String, MutableList<WeatherPlace>>()
    private val localNames = ArrayList<WeatherPlace>()

    init {
        input.bufferedReader(Charsets.UTF_8).useLines { lines ->
            val zones = mapOf("CN" to "Asia/Shanghai", "HK" to "Asia/Hong_Kong",
                "MO" to "Asia/Macau", "TW" to "Asia/Taipei").mapValues { ZoneId.of(it.value) }
            for (line in lines) {
                val fields = line.split('\t')
                val name = fields[5]
                val region = fields[4].takeUnless { it == name }.orEmpty()
                val place = WeatherPlace(name, region, "geonames:" + fields[0],
                    fields[1].toDouble(), fields[2].toDouble(), zones.getValue(fields[3]))
                for (alias in fields[6].split('|')) names.getOrPut(alias) { ArrayList(1) }.add(place)
                if (name.all { it in '\u3400'..'\u9fff' }) localNames.add(place)
            }
        }
    }

    fun search(query: String): List<WeatherPlace> {
        val key = Normalizer.normalize(query.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .filter(Char::isLetterOrDigit)
        // A numeric query belongs to QWeather, never treat a GeoNames ID as its own.
        if (key.none(Char::isLetter)) return emptyList()
        val found = names[key] ?: return emptyList()
        if (found.size == 1) return found.toList()
        val counts = found.groupingBy { it.caption }.eachCount()
        return found.map { place ->
            if (counts[place.caption] == 1) place else {
                // Name and province can both match. Show the public city centres to distinguish them.
                val centre = String.format(Locale.ROOT, "%.3f, %.3f", place.latitude, place.longitude)
                place.copy(region = listOf(place.region, centre).filter(String::isNotEmpty).joinToString(" · "))
            }
        }
    }

    /** The result is a nearby locality label, not an administrative boundary or a device fix. */
    fun nearby(latitude: Double, longitude: Double): WeatherPlace? {
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
        val latCos = cos(Math.toRadians(latitude))
        val radius = sin(25.0 / (2 * 6371.0))
        var best = radius * radius
        var nearest: WeatherPlace? = null
        for (city in localNames) {
            if (abs(city.latitude - latitude) > 0.23) continue
            // Compare the haversine of the great-circle distance against the 25 km limit.
            val dy = sin(Math.toRadians(city.latitude - latitude) / 2)
            val dx = sin(Math.toRadians(city.longitude - longitude) / 2)
            val distance = dy * dy + latCos * cos(Math.toRadians(city.latitude)) * dx * dx
            if (distance < best) {
                best = distance
                nearest = city
            }
        }
        return nearest
    }
}
