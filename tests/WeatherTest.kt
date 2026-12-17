package com.metrostart.launcher

import java.time.Instant

fun main() {
    val now = Instant.parse("2026-11-17T07:00:00Z").toEpochMilli()
    val hour = WeatherPolicy.HOUR
    val midnight = Instant.parse("2026-11-17T16:00:00Z").toEpochMilli()
    check(WeatherPolicy.due(now, 0, 0))
    check(!WeatherPolicy.due(now, now - hour / 2 + 1, 0))
    check(WeatherPolicy.due(now, now - hour / 2, 0))
    check(!WeatherPolicy.due(now, 0, now - hour / 6 + 1))
    check(WeatherPolicy.due(now, 0, now - hour / 6))
    check(WeatherPolicy.due(midnight, midnight - 15_000, 0))
    check(!WeatherPolicy.due(midnight, midnight - 15_000, midnight - 10_000))
    check(WeatherPolicy.due(now, now + 5_000, 0))
    val data = WeatherReading("城市", -6, "雪", 22, now - 60_000, now, emptyList())
    check(data.usable(now) && !data.stale(now))
    check(data.stale(now + hour - 60_000))
    check(data.usable(now + 6 * hour - 60_001))
    check(!data.usable(now + 6 * hour - 60_000))
    check(!data.copy(receivedAt = now + 300_001).usable(now))
    check(!data.copy(updatedAt = now + 300_001).usable(now))
    check(!data.copy(receivedAt = now - 7 * hour).usable(now))
    check(runCatching { data.copy(temperature = 90) }.isFailure)
    check(runCatching { data.copy(code = -1) }.isFailure)
    check(runCatching { data.copy(city = "") }.isFailure)
    val day = WeatherDay(WeatherPolicy.date(now), "雪", 22, -3, -20)
    check(runCatching { day.copy(low = -1) }.isFailure)
    check(runCatching { day.copy(high = 90) }.isFailure)
    check(runCatching { day.copy(text = " ") }.isFailure)
    listOf("西安", "xi'an", "Hong Kong", "WX4FBXXFKE4F", "成都").forEach {
        check(WeatherPolicy.validCity(it))
    }
    listOf("", "IP", "ip", "127.0.0.1", "北京&key=", "a\nb", "a".repeat(65), "22:23").forEach {
        check(!WeatherPolicy.validCity(it))
    }
    check(WeatherPolicy.validCity("101010100"))
    check(!WeatherPolicy.due(now, now - hour, 0, 120))
    check(WeatherPolicy.due(now, now - hour, 0, 60))
    check(!WeatherPolicy.due(midnight, midnight - 15_000, 0, 30, java.time.ZoneOffset.UTC))
    check(QWeatherPolicy.host("https://user.XY.qweatherapi.com/") == "user.xy.qweatherapi.com")
    check(QWeatherPolicy.host("qtest.qweatherapi.com") == "qtest.qweatherapi.com")
    listOf("http://test.qweatherapi.com", "qweatherapi.com", "fakeqweatherapi.com", "x.qweatherapi.com.invalid",
        "user@demo.qweatherapi.com", "https://a.qweatherapi.com:8888", "x.qweatherapi.com/a", "q.qweatherapi.com?key=a",
        "q.qweatherapi.com#test", "api.qweather.com", "test..qweatherapi.com", "127.0.0.1",
        "foo\n.qweatherapi.com", "foo\\.qweatherapi.com", "foo.ｑweatherapi.com", "-d.qweatherapi.com")
        .forEach { check(QWeatherPolicy.host(it) == null) { it } }
    check(QWeatherPolicy.key("a-b_c"))
    listOf("", "a b", "\nb", "abc\r\nX-foo:bar", "c\u0000", "a".repeat(161)).forEach { check(!QWeatherPolicy.key(it)) }
    check("API Key" in QWeatherPolicy.error(401))
    val security = "https://dev.qweather.com/docs/resource/error-code/#security-restriction"
    check("城市搜索" in QWeatherPolicy.error(403, security, geo = true))
    check("实况" in QWeatherPolicy.error(403, security))
    check("应用限制" in QWeatherPolicy.error(403, "Security Restriction"))
    check("额度" in QWeatherPolicy.error(403, "no-credit"))
    check("Host" in QWeatherPolicy.error(403, "invalid-host"))
    check("没有接口权限" !in QWeatherPolicy.error(403))
    check("private-value" !in QWeatherPolicy.error(403, "private-value"))
    check("地区" in QWeatherPolicy.error(400, "#no-such-location"))
    check(WeatherPoint(31.234, 121.474).path() == "31.23/121.47")
    check(WeatherPoint(-12.349, -60.101).path() == "-12.35/-60.10")
    check(runCatching { WeatherPoint(121.47, 31.23) }.isFailure)
    check(WeatherConfig("当前位置", "", automatic = true).hasRegion)
    check(!WeatherConfig("", "", automatic = true).hasRegion)
    check(!WeatherConfig("北京", "").hasRegion)
    check("地区" in QWeatherPolicy.error(204))
    check("额度" in QWeatherPolicy.error(429))
    check("跳转" in QWeatherPolicy.error(301))
    check(QWeatherPolicy.glyph(100) == 0 && QWeatherPolicy.glyph(100, true) == 1)
    check(QWeatherPolicy.glyph(305) == 13 && QWeatherPolicy.glyph(402) == 22)
    check(QWeatherPolicy.glyph(302) == 11 && QWeatherPolicy.glyph(501) == 30)
    check(QWeatherPolicy.glyph(999) == 99)
    check(runCatching { WeatherPlace("x", "", "1", Double.NaN, 0.0, java.time.ZoneOffset.UTC) }.isFailure)
    println("PASS: QWeather hosts, credentials, status, clock, refresh, cache and coordinates.")
}
