package com.metrostart.launcher

/** A vendor may grant the role while still resolving HOME to its own launcher. */
internal enum class HomeTarget { METRO, OTHER, UNRESOLVED, UNKNOWN }

internal data class HomeStatus(val roleHeld: Boolean?, val target: HomeTarget) {
    val selected get() = target == HomeTarget.METRO && roleHeld != false
    val canRequest get() = roleHeld == false
    val summary get() = when {
        selected -> "当前默认桌面为 Metro"
        roleHeld == true && target == HomeTarget.OTHER -> "系统仍在使用其他桌面"
        roleHeld == true || target == HomeTarget.UNKNOWN || target == HomeTarget.METRO -> "请在系统设置中确认默认桌面"
        else -> "尚未设置 Metro"
    }
}
