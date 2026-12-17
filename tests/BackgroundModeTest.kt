package com.metrostart.launcher

fun main() {
    val system = BackgroundMode.SYSTEM
    val light = BackgroundMode.LIGHT
    val dark = BackgroundMode.DARK
    check(BackgroundMode.read(null, upgrading = false) == system)
    check(BackgroundMode.read(null, upgrading = true) == dark)
    check(BackgroundMode.read("invalid", upgrading = true) == dark)
    for (mode in BackgroundMode.entries) {
        for (upgrade in listOf(false, true)) check(BackgroundMode.read(mode.name, upgrade) == mode)
    }
    for (night in listOf(false, true, false)) {
        check(system.isLight(night) == !night)
        check(light.isLight(night))
        check(!dark.isLight(night))
    }
    println("Background defaults, upgrades, persistence and night mode changes passed")
}
