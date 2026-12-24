package com.metrostart.launcher

fun main() {
    var tested = 0
    for (role in listOf(true, false, null)) for (target in HomeTarget.entries) {
        val status = HomeStatus(role, target)
        check(status.canRequest == (role == false))
        check(status.selected == (role != false && target == HomeTarget.METRO))
        check(status.summary.contains("当前默认桌面为 Metro") == status.selected)
        if (role == true && target == HomeTarget.OTHER) check("仍在使用其他桌面" in status.summary)
        for (family in DeviceFamily.entries) for (service in ShizukuState.entries) {
            val offered = status.offerShizuku(family, false, service)
            val zte = family in setOf(DeviceFamily.NUBIA, DeviceFamily.ZTE, DeviceFamily.REDMAGIC)
            val live = service == ShizukuState.READY || service == ShizukuState.ALLOWED
            check(offered == (!status.selected && (zte || live || role == true)))
            check(status.offerShizuku(family, true, service) == !status.selected)
        }
        tested++
    }
    println("PASS: $tested HOME role and resolution combinations")
}
