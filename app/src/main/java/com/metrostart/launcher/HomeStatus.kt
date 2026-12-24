package com.metrostart.launcher

/** A vendor may grant the role while still resolving HOME to its own launcher. */
internal enum class HomeTarget { METRO, OTHER, UNRESOLVED, UNKNOWN }

internal data class HomeStatus(val roleHeld: Boolean?, val target: HomeTarget) {
    val selected get() = target == HomeTarget.METRO && roleHeld != false
    val canRequest get() = roleHeld == false
    fun offerShizuku(family: DeviceFamily, triedSystem: Boolean, service: ShizukuState) =
        !selected && (family.zteFamily || triedSystem || roleHeld == true ||
            service == ShizukuState.READY || service == ShizukuState.ALLOWED)
    val summary get() = when {
        selected -> tr("当前默认桌面为 Metro")
        roleHeld == true && target == HomeTarget.OTHER -> tr("系统仍在使用其他桌面")
        roleHeld == true || target == HomeTarget.UNKNOWN || target == HomeTarget.METRO -> tr("请在系统设置中确认默认桌面")
        else -> tr("尚未设置 Metro")
    }
}
