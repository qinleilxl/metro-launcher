package com.metrostart.launcher

import java.io.File

fun main() {
    val source = File("app/src/main/assets/weather-cities.tsv").inputStream()
    val cities = WeatherCities(source)
    check(!source.channel.isOpen)
    val shanghai = cities.search("上海").single()
    check(shanghai.name == "上海" && shanghai.id == "geonames:1796236")
    check(cities.search("上海市").single() == shanghai)
    check(cities.search("Shang Hai").single() == shanghai)
    check(cities.search(" Xi'An ").first().name == "西安")
    check(cities.search("Xī’ān").first().name == "西安")
    check(cities.search("西安市").first().name == "西安")
    check(cities.search("杭州").first().region == "浙江")
    check(cities.search("深圳市").single().name == "深圳")
    check(cities.search("江阴").first().name == "江阴")
    check(cities.search("香港").first().zone.id == "Asia/Hong_Kong")
    check(cities.search("澳门").first().zone.id == "Asia/Macau")
    check(cities.search("臺北市").first().zone.id == "Asia/Taipei")
    val suzhou = cities.search("suzhou")
    check(suzhou.take(2).map { it.caption } == listOf("苏州 · 江苏", "宿州 · 安徽"))
    val xinglong = cities.search("兴隆")
    check(xinglong.size > 1 && xinglong.distinctBy { it.caption }.size == xinglong.size)
    listOf("", " ", "unknownplace", "Shang", "1796236", "101010100").forEach {
        check(cities.search(it).isEmpty())
    }
    val beijing = cities.search("北京").single()
    check(cities.nearby(39.90, 116.40) === beijing)
    check(cities.nearby(0.0, 0.0) == null)
    check(cities.nearby(Double.NaN, 116.40) == null)
    check(cities.nearby(39.90, 181.0) == null)
    check(cities.nearby(91.0, 116.40) == null)
    val isolated = WeatherCities("1\t30\t100\tCN\t四川\t测试\t测试\n".byteInputStream())
    check(isolated.nearby(30.22, 100.0) != null)
    check(isolated.nearby(30.23, 100.0) == null)
    check(isolated.nearby(30.0, 100.27) == null)
    println("PASS: GeoNames aliases, regional labels, population order, 25 km nearest and invalid coordinates.")
}
