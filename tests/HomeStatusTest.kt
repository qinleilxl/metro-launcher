package com.metrostart.launcher

fun main() {
    val gate = HomeReturnGate()
    check(!gate.arrived(false, 0))
    check(gate.arrived(true, 100))
    check(!gate.arrived(true, 2000)) // More callbacks for the same stock task.
    check(!gate.arrived(false, 2100))
    check(gate.arrived(true, 2200))
    check(!gate.arrived(false, 2300))
    check(!gate.arrived(true, 2350)) // A ROM that immediately bounces back.
    check(!gate.arrived(true, 4000))
    check(!gate.arrived(false, 4100))
    check(gate.arrived(true, 4200))
    for ((time,expected) in listOf(4700L to true,5200L to true,5700L to false,6900L to true)) {
        check(!gate.arrived(false, time - 100))
        check(gate.arrived(true, time) == expected)
    }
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
