package com.metrostart.launcher

fun main() {
    val saved = "com.duolingo/.app.StreakSaverLauncher"
    val active = "com.duolingo/.app.BackgroundedLauncher"
    val copy = AppInstance.id(saved, 10L)
    val activeCopy = AppInstance.id(active, 10L)
    fun scan(vararg ids: String) = AppIndex(ids.toList()) { it }

    val changed = scan(active, activeCopy, "com.duolingo.other/.Launcher")
    check(changed.exact(saved) == null)
    check(changed.resolve(saved) == active)
    check(changed.resolve(copy) == activeCopy)
    check(changed.resolve(AppInstance.id(saved, 11L)) == null)
    check(scan(active).resolve(copy) == null)
    check(scan(activeCopy).resolve(saved) == null)
    check(scan().resolve(saved) == null)
    check(scan(saved).resolve(saved) == saved)
    check(changed.resolve("com.duolingo") == null)
    check(changed.resolve("phone") == null)

    val multiple = scan(saved, active, activeCopy)
    check(multiple.resolve(saved) == saved)
    check(multiple.resolve(active) == active)
    check(multiple.resolve("com.duolingo/.Missing") == null)
    check(multiple.resolve(copy) == activeCopy)
    println("PASS: launcher alias rotation, missing apps, ambiguous activities and profile isolation.")
}
