package com.metrostart.launcher

import android.os.Bundle
import android.view.View

internal fun HomeActivity.helpButton(subject: String, show: () -> Unit) =
    symbol(R.drawable.g_help, tr("{0}帮助", subject)).apply {
        setColorFilter(accentInk)
        pad(13, 13)
        press(show)
    }

internal data class GuideTopic(val title: String, val text: String)

internal fun HomeActivity.guideNote(topic: GuideTopic) = column().apply {
    addView(label(tr("使用指南"), 16, accentInk).apply { pad(0, 12) })
    addView(guideText(topic.text))
}

private fun HomeActivity.guideText(body: String) = label(body, 16, palette.muted).apply {
    setLineSpacing(dp(4).toFloat(), 1f)
    breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED
    setPadding(0, 0, 0, dp(16))
}

internal fun HomeActivity.homeHelp(): GuideTopic {
    val family = deviceFamily
    val body = when (family) {
        DeviceFamily.NUBIA, DeviceFamily.ZTE, DeviceFamily.REDMAGIC ->
            tr("先在系统的默认应用中选择 Metro Launcher。若列表只有系统桌面，请激活增强服务，返回后点「一键设为默认桌面」。\n\n请按主页键或上滑验证。部分系统会拒绝更换或在重启后恢复系统桌面。")
        DeviceFamily.VIVO -> tr("1. 在「默认桌面」点「打开安全设置」，进入「更多安全设置 → 更换系统桌面」。也可以在系统设置中搜索「更换系统桌面」。\n\n2. 打开「允许更换桌面」，关闭「点击主屏键锁定系统桌面」。部分系统叫「锁屏键锁定系统桌面」。\n\n3. 在「默认应用 → 桌面」选择 Metro Launcher。如果找不到上面的开关，直接尝试这一步。")
        DeviceFamily.XIAOMI -> tr("先选择 Metro Launcher 作为默认桌面，再点「设置系统手势」尝试全面屏手势。\n\n如果系统提示换回小米桌面，请取消并保留经典导航键。已经切回时，先选回经典导航键，再重新选择 Metro Launcher。\n\n若系统手势无法返回 Metro，可在「手势导航」中选择兼容手势。")
        DeviceFamily.OPPO, DeviceFamily.ONEPLUS, DeviceFamily.REALME -> tr("打开「设置 → 应用 → 默认应用」，在「桌面」或「主屏幕应用」中选择 Metro Launcher。\n\n如果上滑仍回到原桌面，重新打开列表确认选择。部分系统只列出自带桌面，这时可从应用图标打开 Metro。兼容手势无法更改默认桌面。")
        DeviceFamily.HONOR, DeviceFamily.HUAWEI ->
            tr("在系统设置中搜索「默认应用」，打开「桌面」，点选 Metro Launcher 并确认。\n\n部分版本限制更换桌面。如果列表只有系统桌面，可从应用图标打开 Metro。")
        DeviceFamily.SAMSUNG ->
            tr("在「设置 → 应用程序 → 选择默认应用程序 → 主屏幕应用程序」选择 Metro Launcher。")
        DeviceFamily.GOOGLE, DeviceFamily.OTHER ->
            tr("在「设置 → 应用 → 默认应用 → 主屏幕应用」选择 Metro Launcher。部分系统将这一项称为「桌面」。")
    }
    val name = if (family == DeviceFamily.VIVO) "vivo / iQOO" else family.title
    return GuideTopic(tr("{0} 默认桌面", name), body)
}

internal fun HomeActivity.gestureHelp(): GuideTopic {
    val intro = if (compatibleOS)
        tr("先尝试「设置系统手势」。若系统要求换回小米桌面，请保留经典导航键，再开启边缘手势。保留三键无需增强服务。")
    else tr("系统导航可用时可以保持关闭。需要兼容手势时，开启「启用边缘手势」，再在无障碍设置中允许「Metro 手势」。")
    val xiaomi = if (compatibleOS)
        tr("\n\n隐藏三键前，先确认手势可用并添加恢复开关。隐藏需要额外授权，15 秒内未确认会尝试恢复。强停、更新或卸载前请先恢复三键。")
    else ""
    return GuideTopic(tr("手势兼容模式"), tr("{0}\n\n两侧向内滑返回，底部中央上滑回桌面。上滑停住，振动后松手查看最近任务。有三键时从按键上方起滑。\n\n如果边缘按钮不好点，可调小触控宽度。\n\n紧急恢复时，按住底部中央 3 秒，或点控制中心的「恢复导航栏」。手动更改的导航方式需到系统设置恢复。", intro) + xiaomi)
}

internal fun HomeActivity.instructions(start: SettingsSection): MetroPanel {
    val page = MetroPanel(this, tr("使用指南"))
    val intro=if(boardFormat.tablet)
        tr("竖屏上下滚动，横屏左右滚动。横屏时上滑显示「设置」和「所有应用」，也可在「横屏底部按钮」中选择常显。滚到最右端再左滑也能打开应用列表。固定的内容共用，位置和大小分开保存。")
    else tr("左滑打开应用列表，长按应用即可固定或多选。")
    val topics = listOf(
        homeHelp(), gestureHelp(),
        GuideTopic(tr("固定与整理磁贴"), tr("{0}\n\n长按磁贴进入编辑。按住其他磁贴片刻即可选中，直接滑动可滚动桌面。拖动右下角调整大小，拖到另一个应用中央并停留可创建文件夹。点空白处退出。", intro)),
        GuideTopic(tr("自动布局"), tr("长按桌面磁贴，点「自动布局」预览全部已固定的磁贴。点「换一换」试试其他排列，也可以点模板名自己选。返回不会保存。\n\n点「应用布局」后，可在桌面底部点「撤销」。提示消失后，长按磁贴也能撤销。")),
        GuideTopic(tr("调整壁纸位置"), tr("在「颜色与壁纸」选图，或点「调整壁纸位置」。单指拖动，用双指或滑杆缩放。关闭「预览磁贴」可单独查看壁纸。\n\n「重置取景」会将图片居中，缩放恢复到 100%。点「保存」生效，返回或取消会保留原设置。")),
        GuideTopic(tr("聚合磁贴"), tr("在桌面设置中新建聚合磁贴，最多放入 6 个应用。\n\n长按聚合磁贴，点「设置 → 设置应用与位置」。长按图标拖到另一面可互换，拖到空位可移动。点图标更换应用，右上角 × 移除，右下角齿轮单独设置。点「撤销」还原上一步，点「完成」保存布局。\n\n按住磁贴直到轻轻下沉，再滑动切换应用。手指不用抬起，可以先横滑再竖滑，也可以先竖滑再横滑。直接滑动可滚动桌面。")),
        GuideTopic(tr("应用分身"), tr("在手机系统中创建分身，再到「所有应用」搜索「分身」。带 Ⅱ 标识的应用可以单独固定。部分系统只在自带桌面显示分身。")),
    )
    val headers = mutableListOf<View>()
    val updateTopic = mutableListOf<(Boolean) -> Unit>()
    var expanded = -1
    fun expand(next: Int, scroll: Boolean = false) {
        expanded = next
        updateTopic.forEachIndexed { index, update -> update(index == next) }
        if (scroll && next >= 0) page.scroll.post {
            val header = headers[next]
            val rect = android.graphics.Rect()
            header.getDrawingRect(rect)
            page.body.offsetDescendantRectToMyCoords(header, rect)
            page.scroll.smoothScrollTo(0, rect.top)
        }
    }
    val system = page.heading(tr("系统"))
    var desktop: View? = null
    topics.forEachIndexed { index, topic ->
        if (index == 2) desktop = page.heading(tr("开始屏幕"))
        val title = label(topic.title, 19).apply { pad(0, 8) }
        val arrow = symbol(R.drawable.g_chev)
        val header = row().apply {
            minimumHeight = dp(54)
            weight(title)
            addView(arrow, dp(22), dp(18))
            press { expand(if (expanded == index) -1 else index, true) }
        }
        val text = guideText(topic.text)
        headers.add(header)
        updateTopic.add { open ->
            text.visibility = if (open) View.VISIBLE else View.GONE
            header.isSelected = open
            title.setTextColor(if (open) accentInk else palette.foreground)
            arrow.setColorFilter(if (open) accentInk else palette.muted)
            arrow.rotation = if (open) 90f else 0f
        }
        page.body.addView(header, FILL, AUTO)
        page.body.addView(text, FILL, AUTO)
    }
    page.columnsFrom(system, requireNotNull(desktop))
    expand(if (start == SettingsSection.GESTURE_HELP) 1 else 0)
    page.saveState = { Bundle().apply { putInt("expanded", expanded) } }
    page.restoreState = { expand(it.getInt("expanded")) }
    return page
}
