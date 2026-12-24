package com.metrostart.launcher

fun main() {
    val brands = mapOf("vivo" to DeviceFamily.VIVO, "iQOO" to DeviceFamily.VIVO,
        "Xiaomi" to DeviceFamily.XIAOMI, "POCO" to DeviceFamily.XIAOMI, "redmi" to DeviceFamily.XIAOMI,
        "OPPO" to DeviceFamily.OPPO, "onePlus" to DeviceFamily.ONEPLUS, "realme" to DeviceFamily.REALME,
        "ZTE" to DeviceFamily.ZTE, "zTe corporation" to DeviceFamily.ZTE,
        "nubia" to DeviceFamily.NUBIA, "Nubia Technology Co., Ltd." to DeviceFamily.NUBIA,
        "REDMAGIC" to DeviceFamily.REDMAGIC, "Red Magic" to DeviceFamily.REDMAGIC,
        "red_magic" to DeviceFamily.REDMAGIC, "red-magic" to DeviceFamily.REDMAGIC,
        "notzte" to DeviceFamily.OTHER, "nubiaphone" to DeviceFamily.OTHER,
        "huawei" to DeviceFamily.HUAWEI, "HONOR" to DeviceFamily.HONOR, "Samsung" to DeviceFamily.SAMSUNG,
        "google" to DeviceFamily.GOOGLE, "unlisted" to DeviceFamily.OTHER, "notxiaomi" to DeviceFamily.OTHER)
    for ((name, expected) in brands) {
        check(DeviceFamily.detect("generic", "  $name ") == expected)
        check(DeviceFamily.detect(name, "") == expected)
    }
    check(DeviceFamily.detect("Huawei", "HONOR") == DeviceFamily.HONOR)
    check(DeviceFamily.detect("Oppo", "oneplus") == DeviceFamily.ONEPLUS)
    check(DeviceFamily.detect("ZTE", "nubia") == DeviceFamily.NUBIA)
    check(DeviceFamily.detect("nubia", "REDMAGIC") == DeviceFamily.REDMAGIC)
    check(SystemNavigation.read(null) == SystemNavigation.UNKNOWN)
    check(SystemNavigation.read(1 to 0) == SystemNavigation.UNKNOWN)
    check(SystemNavigation.read(0 to 1) == SystemNavigation.UNKNOWN)
    check(SystemNavigation.read(0 to 2) == SystemNavigation.GESTURES)
    check(SystemNavigation.read(1 to 2) == SystemNavigation.GESTURES)
    check(SystemNavigation.read(0 to 0) == SystemNavigation.BUTTONS)
    var count = 0
    val flags = listOf(true, false)
    for (role in flags + null) for (target in HomeTarget.entries) for (mode in SystemNavigation.entries)
        for (attempted in flags) for (pending in flags) {
            val home = HomeStatus(role, target)
            val step = XiaomiStep.next(home, mode, attempted, pending)
            check((step == XiaomiStep.MANAGED) == pending)
            if (!pending && !home.selected) {
                check(step == if (attempted && mode != SystemNavigation.BUTTONS)
                    XiaomiStep.RESTORE_BUTTONS else XiaomiStep.SELECT_HOME)
            }
            if (!pending && home.selected) {
                if (mode == SystemNavigation.GESTURES) check(step == XiaomiStep.SYSTEM_SELECTED)
                else if (attempted) check(step == XiaomiStep.OFFER_COMPATIBILITY)
                else check(step == XiaomiStep.SYSTEM_SETTINGS)
            }
            count++
        }
    println("PASS: brand and sub-brand recognition, user navigation and $count Xiaomi setup routes")
}
