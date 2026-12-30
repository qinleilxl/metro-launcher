package com.metrostart.launcher

fun main() {
    val pkg = "com.sec.android.daemonapp"
    check(SamsungWeather.PACKAGE == pkg)
    val otherApps = setOf("com.android.settings", "org.example.weather", "$pkg.other")
    check(SamsungWeather.needsLookup(DeviceFamily.SAMSUNG, otherApps))
    check(!SamsungWeather.needsLookup(DeviceFamily.SAMSUNG, otherApps + pkg))
    for (family in DeviceFamily.values().filterNot { it == DeviceFamily.SAMSUNG }) {
        check(!SamsungWeather.needsLookup(family, otherApps))
    }

    for (query in listOf("天气", "天氣", "三星天气", "三星 天氣", "Weather", "samsung weather", "TianQi")) {
        check(SamsungWeather.matches(query)) { query }
    }
    for (query in listOf("", " ", "三星", "天气预报", "QWeather", "weather app")) {
        check(!SamsungWeather.matches(query)) { query }
    }
    check(SamsungWeather.widgetTitle == "三星天气 · 添加小组件")
    I18n.install("de", mapOf("天气" to "Wetter", "三星" to "Samsung", "添加小组件" to "Widget hinzufügen"))
    check(SamsungWeather.matches("wetter"))
    check(SamsungWeather.widgetTitle == "Samsung Wetter · Widget hinzufügen")
    println("PASS: Samsung Weather lookup, localized searches and separate widget action.")
}
