package com.metrostart.launcher

fun main() {
    var tested = 0
    for (role in listOf(true, false, null)) for (target in HomeTarget.entries) {
        val status = HomeStatus(role, target)
        check(status.canRequest == (role == false))
        check(status.selected == (role != false && target == HomeTarget.METRO))
        check(status.summary.contains("当前默认桌面为 Metro") == status.selected)
        if (role == true && target == HomeTarget.OTHER) check("仍在使用其他桌面" in status.summary)
        tested++
    }
    println("PASS: $tested HOME role and resolution combinations")
}
