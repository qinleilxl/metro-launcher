package com.metrostart.launcher

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

/** The weather API takes latitude first. Never store a point from the device. */
internal class WeatherPoint(val latitude: Double, val longitude: Double) {
    init {
        require(latitude in -90.0..90.0 && longitude in -180.0..180.0)
    }
    fun path() = String.format(Locale.US, "%.2f/%.2f", latitude, longitude)
}

internal data class WeatherPlace(
    val name: String, val region: String, val id: String,
    val latitude: Double, val longitude: Double, val zone: ZoneId
) {
    init {
        require(name.isNotBlank() && name.length <= 64 && id.isNotBlank())
        require(latitude in -90.0..90.0 && longitude in -180.0..180.0)
    }
    val caption get() = listOf(name, region).filter { it.isNotBlank() }.joinToString(" · ")
}

internal data class WeatherConfig(
    val city: String, val host: String,
    val place: WeatherPlace? = null, val air: Boolean = false, val minutes: Int = 30,
    val automatic: Boolean = false
) {
    // Automatic mode only retains the label and time zone, never a device fix.
    val hasRegion get() = place != null || (automatic && city.isNotBlank())
}

internal data class WeatherDay(val date: LocalDate, val text: String, val code: Int, val high: Int, val low: Int) {
    init {
        require(text.isNotBlank() && text.length <= 24 && code in 0..99)
        require(high in -100..70 && low in -100..high)
    }
}

internal data class WeatherReading(
    val city: String, val temperature: Int, val text: String, val code: Int,
    val updatedAt: Long, val receivedAt: Long, val days: List<WeatherDay>,
    val zone: ZoneId = ZoneOffset.ofHours(8),
    val feelsLike: Int? = null, val humidity: Int? = null, val windScale: Int? = null,
    val aqi: Int? = null, val aqiName: String? = null, val credits: List<String> = emptyList()
) {
    init {
        require(city.isNotBlank() && city.length <= 64 && text.isNotBlank() && text.length <= 24)
        require(temperature in -100..70 && code in 0..99 && receivedAt > 0 && updatedAt > 0)
    }
    fun age(now: Long) = now - minOf(receivedAt, updatedAt)
    fun usable(now: Long) = age(now) in -300_000L until 6 * WeatherPolicy.HOUR &&
        maxOf(receivedAt, updatedAt) <= now + 300_000L
    fun stale(now: Long) = age(now) >= WeatherPolicy.HOUR
}

internal object WeatherPolicy {
    const val HOUR = 3_600_000L
    val intervals = listOf(30, 60, 120)
    fun date(ms: Long, zone: ZoneId = ZoneOffset.ofHours(8)): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    fun due(now: Long, lastSuccess: Long, lastFailure: Long, minutes: Int = 30,
            zone: ZoneId = ZoneOffset.ofHours(8)): Boolean {
        if (lastFailure > 0 && now - lastFailure in 0 until HOUR / 6) return false
        return lastSuccess <= 0 || now - lastSuccess !in 0 until minutes * 60_000L ||
            date(now, zone) != date(lastSuccess, zone)
    }

    fun validCity(city: String) = city.length in 1..64 && !city.equals("ip", true) &&
        (city.matches(Regex("[\\p{L}0-9 .'’-]+")) && city.any { it.isLetter() } ||
            city.matches(Regex("[0-9]{6,15}")))
}

internal object QWeatherPolicy {
    // Neither arbitrary domains, redirects nor the deprecated public API host can receive the key.
    private val officialHost = Regex("""(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+qweatherapi\.com""")
    fun host(input: String): String? {
        if (input.any { it.code !in 33..126 }) return null
        val domain = input.lowercase(java.util.Locale.ROOT).removePrefix("https://").removeSuffix("/")
        return domain.takeIf { it.length <= 253 && officialHost.matches(it) }
    }
    fun key(value: String) = value.length in 1..160 && value.all { it.code in 33..126 }
    fun error(status: Int, problem: String = "", geo: Boolean = false): String {
        val type = problem.substringAfterLast('#').trim().lowercase(Locale.ROOT).replace(' ', '-')
        if (status == 403) return when (type) {
            "security-restriction", "forbidden" -> if (geo)
                tr("和风城市搜索受限（403）。请开启「跟随当前位置」、输入本地城市名，或为凭据允许 GeoAPI 城市搜索。")
                else if (type == "security-restriction")
                    tr("和风实况请求受限（403）。请检查凭据的 API 和应用限制，确认手机能访问天气实况。")
                else tr("和风实况未获授权（403），请检查项目的天气实况权限。")
            "invalid-host" -> tr("API Host 不匹配（403），请从和风控制台「设置」复制该账号的专属域名。")
            "no-credit" -> tr("和风可用额度不足（403），请查看账户额度。")
            "overdue" -> tr("和风账户有逾期账单（403），请查看控制台。")
            "account-suspension" -> tr("和风账户已被冻结（403），请检查账户状态。")
            "deprecated" -> tr("该和风接口已停用（403），请更新 Metro。")
            else -> (if (geo) tr("和风城市搜索") else tr("和风天气")) +
                tr("请求被拒绝（403），请检查 API Host、凭据限制和账户额度。")
        }
        if (status == 400 && type == "no-such-location") return error(204)
        if (status == 429 && type == "over-monthly-limit") return tr("和风本月请求额度已用完（429）")
        return when (status) {
            204 -> tr("找不到该地区，请输入城市、区县名或和风城市 ID")
            400 -> tr("请求参数有误，请核对查询地区")
            401 -> tr("认证失败，请检查 API Key 和 API Host 是否属于同一账号")
            402 -> tr("天气服务额度或账户余额不足，请查看和风控制台")
            404 -> tr("未找到地区或服务，请检查 API Host 和城市")
            410 -> tr("天气接口已停用，请更新 Metro")
            429 -> tr("请求频率或额度超限，请稍后再试")
            in 300..399 -> tr("天气服务地址异常，已阻止跳转，请检查 API Host")
            else -> tr("和风天气暂时不可用，请稍后再试")
        }
    }

    // Map condition codes to our existing Metro glyphs, independent of API icon artwork.
    fun glyph(code: Int, night: Boolean = false) = when (code) {
        100 -> if (night) 1 else 0
        150 -> 1
        101 -> 4
        102, 103 -> if (night) 6 else 5
        151, 152, 153 -> 6
        104 -> 9
        302, 303, 304 -> 11
        in 300..399 -> 13
        404, 405, 406 -> 20
        in 400..499 -> 22
        in 500..599 -> 30
        900 -> 38
        901 -> 37
        else -> 99
    }
}
