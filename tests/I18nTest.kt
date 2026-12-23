package com.metrostart.launcher

fun main() {
    val name = "A {0} " + '$' + "1"
    check(tr("打开 {0}",name)=="打开 $name")
    check(BackgroundMode.SYSTEM.title=="跟随系统")
    val wechat = IconLibrary.find("wechat")!!
    check(wechat.name=="微信")
    I18n.install("en", mapOf("{0} 和 {1}" to "{1} and {0}", "跟随系统" to "System",
        "青蓝" to "Blue", "微信" to "WeChat", "社交" to "Social"))
    check(I18n.locale.language=="en")
    check(tr("{0} 和 {1}",name,42)=="42 and $name")
    check(tr("缺少翻译")=="缺少翻译")
    check(AccentColors.presets.values.first()=="Blue")
    check(BackgroundMode.SYSTEM.title=="System")
    check(wechat.name=="WeChat" && wechat.matches("微信"))
    check("Social" in IconLibrary.categories)
    // v1 and v2 have the same Locale, but labels can change between releases.
    I18n.install("en", mapOf("青蓝" to "Cyan", "社交" to "Social apps"))
    check(AccentColors.presets.values.first()=="Cyan")
    check("Social apps" in IconLibrary.categories && "Social" !in IconLibrary.categories)
    I18n.install("fr", mapOf("语言" to "Langue"), mapOf("语言" to "Language", "内置" to "Built-in"))
    check(tr("语言") == "Langue" && tr("内置") == "Built-in" && tr("未知") == "未知")
    I18n.install("zh-Hans",emptyMap())
    check(AccentColors.presets.values.first()=="青蓝")
    check(BackgroundMode.SYSTEM.title=="跟随系统")
    check("社交" in IconLibrary.categories && wechat.name=="微信")
    println("PASS: language changes, placeholders, raw names, fallback and cache refresh.")
}
