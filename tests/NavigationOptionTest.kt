package com.metrostart.launcher

fun main() {
    val flags = listOf(false, true)
    for (state in ShizukuState.entries) {
        for (granted in flags) for (pending in flags) for (busy in flags) {
            val action = NavigationOption.select(state, granted, pending, busy)
            check((action == NavigationOption.WAIT) == busy)
            check((action == NavigationOption.RESTORE) == (!busy && pending))
            check((action == NavigationOption.TRIAL) == (!busy && !pending && granted))
            val connected = state == ShizukuState.READY || state == ShizukuState.ALLOWED
            check((action == NavigationOption.GRANT) == (!busy && !pending && !granted && connected))
        }
    }
    check(NavigationOption.select(ShizukuState.ABSENT, false, false, false) == NavigationOption.INSTALL)
    check(NavigationOption.select(ShizukuState.STOPPED, false, false, false) == NavigationOption.START)
    check(NavigationOption.select(ShizukuState.OLD, false, false, false) == NavigationOption.UPDATE)
    println("PASS: 40 navigation choices with independent Shizuku, Android permission, busy and recovery states")
}
