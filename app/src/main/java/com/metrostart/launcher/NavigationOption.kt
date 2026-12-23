package com.metrostart.launcher

internal enum class ShizukuState(private val source: String) {
    ABSENT("未安装 Shizuku"), STOPPED("Shizuku 未连接"), OLD("请更新 Shizuku"),
    READY("Shizuku 已连接"), ALLOWED("Shizuku 已授权");
    val caption get() = tr(source)
}

internal enum class NavigationOption(private val source: String) {
    WAIT("正在处理授权…"), RESTORE("恢复三键并保留手势  ›"), TRIAL("隐藏三键导航栏  ›"),
    INSTALL("获取 Shizuku  ›"), START("打开 Shizuku  ›"), UPDATE("更新 Shizuku  ›"),
    GRANT("Shizuku 一键授权并隐藏三键  ›");
    val label get() = tr(source)

    companion object {
        fun select(state: ShizukuState, granted: Boolean, pending: Boolean, busy: Boolean) = when {
            busy -> WAIT
            pending -> RESTORE
            granted -> TRIAL
            state == ShizukuState.ABSENT -> INSTALL
            state == ShizukuState.STOPPED -> START
            state == ShizukuState.OLD -> UPDATE
            else -> GRANT
        }
    }
}

internal fun BarStore.readyToRevoke() = !pending() && read() == BarTransaction.BUTTONS
