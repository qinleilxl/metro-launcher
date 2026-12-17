package com.metrostart.launcher

fun main() {
    data class Provider(val pkg: String, val title: String, val id: Int)
    val apps = mapOf("a" to "时钟", "b" to "时钟", "c" to "My Calendar")
    val providers = listOf(Provider("b","数字时钟",1), Provider("a","模拟",2),
        Provider("a","闹钟",3), Provider("a","闹钟",4), Provider("c","Month view",5),
        Provider("c","Schedule",6), Provider("d","",7))
    val index = WidgetIndex(providers, { it.pkg }, { apps[it].orEmpty() }, { it.title })
    val all = index.find("")
    check(all.size == 4 && all.sumOf { it.items.size } == providers.size)
    check(index.find(" 时钟 ").map { it.pkg } == listOf("a", "b"))
    check(index.find("时钟").first().items.size == 3)
    check(index.find("时钟 模拟").single().items.single().provider === providers[1])
    val alarms = index.find("闹").single().items
    check(alarms.map { it.provider.id } == listOf(3,4))
    check(index.find("ＭＹcalendar").single().items.size == 2)
    check(index.find("MONTHview").single().items.single().provider === providers[4])
    check(all.single { it.pkg == "d" }.items.single().title == "d")
    check(index.find("没有匹配项").isEmpty() && index.find("  ") == all)
    check(WidgetIndex(emptyList<String>(), { it }, { it }, { it }).find("").isEmpty())
    println("WidgetIndex: OK")
}
