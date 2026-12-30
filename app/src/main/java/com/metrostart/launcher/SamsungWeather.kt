package com.metrostart.launcher

/** One UI can expose the Weather widget independently of the app icon. */
internal object SamsungWeather {
    const val PACKAGE = "com.sec.android.daemonapp"

    fun needsLookup(family: DeviceFamily, personalPackages: Set<String>) =
        family == DeviceFamily.SAMSUNG && PACKAGE !in personalPackages

    fun matches(query: String): Boolean {
        if (query.isBlank()) return false
        val key = query.filterNot(Char::isWhitespace)
        return key.equals("weather", true) || key.equals("SamsungWeather", true) ||
            key.equals("tianqi", true) || key == "天气" || key == "天氣" ||
            key == "三星天气" || key == "三星天氣" ||
            key.equals(tr("天气").filterNot(Char::isWhitespace), true)
    }

    val widgetTitle get() = tr("三星") + (if (I18n.locale.language == "zh") "" else " ") +
        tr("天气") + " · " + tr("添加小组件")
}
