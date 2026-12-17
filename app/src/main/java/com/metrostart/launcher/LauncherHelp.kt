package com.metrostart.launcher

import android.app.AlertDialog

internal fun HomeActivity.helpButton(subject: String, show: () -> Unit) =
    symbol(R.drawable.g_help, "${subject}帮助").apply {
        setColorFilter(accentInk)
        pad(13, 13)
        press(show)
    }

internal fun HomeActivity.settingsHeading(subject: String, show: () -> Unit) = row().apply {
    weight(label(subject, 27))
    addView(helpButton(subject, show), dp(48), dp(48))
}

private fun HomeActivity.showHelp(title: String, content: String) {
    showGestureDialog(AlertDialog.Builder(this).setTitle(title).setMessage(content)
        .setPositiveButton("知道了", null).create())
}

internal fun HomeActivity.homeHelp() {
    val family = deviceFamily
    val body = when (family) {
        DeviceFamily.VIVO -> """
            1. 在「默认桌面」点「打开安全设置」，进入「更多安全设置 → 更换系统桌面」。也可以在系统设置中搜索「更换系统桌面」。

            2. 打开「允许更换桌面」，关闭「点击主屏键锁定系统桌面」。部分系统叫「锁屏键锁定系统桌面」。

            3. 在「默认应用 → 桌面」选择 Metro Launcher。如果找不到上面的开关，直接尝试这一步。
        """.trimIndent()
        DeviceFamily.XIAOMI -> """
            先选择 Metro Launcher 作为默认桌面，再点「设置系统手势」尝试全面屏手势。

            如果系统提示换回小米桌面，请取消并保留经典导航键。已经切回时，先选回经典导航键，再重新选择 Metro Launcher。

            若系统手势无法返回 Metro，可在「手势导航」中选择兼容手势。
        """.trimIndent()
        DeviceFamily.OPPO, DeviceFamily.ONEPLUS, DeviceFamily.REALME -> """
            打开「设置 → 应用 → 默认应用」，在「桌面」或「主屏幕应用」中选择 Metro Launcher。

            如果上滑仍回到原桌面，重新打开列表确认选择。部分系统只列出自带桌面，这时可从应用图标打开 Metro。兼容手势无法更改默认桌面。
        """.trimIndent()
        DeviceFamily.HONOR, DeviceFamily.HUAWEI ->
            "在系统设置中搜索「默认应用」，打开「桌面」，点选 Metro Launcher 并确认。\n\n部分版本限制更换桌面。如果列表只有系统桌面，可从应用图标打开 Metro。"
        DeviceFamily.SAMSUNG ->
            "在「设置 → 应用程序 → 选择默认应用程序 → 主屏幕应用程序」选择 Metro Launcher。"
        DeviceFamily.GOOGLE, DeviceFamily.OTHER ->
            "在「设置 → 应用 → 默认应用 → 主屏幕应用」选择 Metro Launcher。部分系统将这一项称为「桌面」。"
    }
    val name = if (family == DeviceFamily.VIVO) "vivo / iQOO" else family.title
    showHelp("$name 默认桌面", body)
}

internal fun HomeActivity.gestureHelp() {
    val intro = if (compatibleOS)
        "先尝试「设置系统手势」。若系统要求换回小米桌面，请保留经典导航键，再开启边缘手势。保留三键无需 Shizuku。"
    else "系统导航可用时可以保持关闭。需要兼容手势时，开启「启用边缘手势」，再在无障碍设置中允许「Metro 手势」。"
    val xiaomi = if (compatibleOS)
        "\n\n隐藏三键前，先确认手势可用并添加恢复开关。隐藏需要额外授权，15 秒内未确认会尝试恢复。强停、更新或卸载前请先恢复三键。"
    else ""
    showHelp("手势兼容模式", """
        $intro

        两侧向内滑返回，底部中央上滑回桌面。上滑停住，振动后松手查看最近任务。有三键时从按键上方起滑。

        如果边缘按钮不好点，可调小触控宽度。

        紧急恢复时，按住底部中央 3 秒，或点控制中心的「恢复导航栏」。手动更改的导航方式需到系统设置恢复。
    """.trimIndent() + xiaomi)
}
