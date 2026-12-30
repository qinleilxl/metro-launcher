package com.metrostart.launcher

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Switch

internal const val REQUEST_DEFAULT_HOME = 730
private const val GUIDE_VISIT = "homeGuideVisit"
private const val GUIDE_NAVIGATION = "homeGuideNavigation"

internal fun Context.homeStatus(): HomeStatus {
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    val target = runCatching {
        when (intent.resolveActivity(packageManager)?.packageName) {
            null, "android" -> HomeTarget.UNRESOLVED
            packageName -> HomeTarget.METRO
            else -> HomeTarget.OTHER
        }
    }.getOrDefault(HomeTarget.UNKNOWN)
    return HomeStatus(homeRoleHeld(), target)
}

internal fun Context.homeRoleHeld() = if (Build.VERSION.SDK_INT >= 29) runCatching {
    val roles = getSystemService(RoleManager::class.java)
    if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME))
        roles.isRoleHeld(RoleManager.ROLE_HOME) else null
}.getOrNull() else null

internal fun HomeActivity.homeCaption(state: HomeStatus = homeStatus()) =
    if (state.roleHeld == true && LocalBridge.homeReturnActive)
        tr("OPPO 上滑返回 Metro") + " · " + tr("已开启")
    else state.summary

private fun HomeActivity.openHomeSettings() {
    val intent = systemPanel(Settings.ACTION_HOME_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
    if (intent != null && runCatching { startActivity(intent) }.isSuccess) return
    toast(tr("请在系统设置中搜索「默认应用」，选择桌面"))
    external(Intent(Settings.ACTION_SETTINGS))
}

private fun HomeActivity.requestHome() {
    if (Build.VERSION.SDK_INT >= 29 && homeStatus().canRequest && runCatching {
            val roles = requireNotNull(getSystemService(RoleManager::class.java))
            startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), REQUEST_DEFAULT_HOME)
        }.isSuccess) return
    openHomeSettings()
}

// Picking a default launcher can replace the entire task, including its Activity.
// Keep a one-use, short-lived continuation only for flows with another step.
internal enum class GuideReturn { NONE, HOME, NAVIGATION }

private fun HomeActivity.recordGuideVisit(navigation: Boolean) {
    if (!compatibleOS && deviceFamily != DeviceFamily.VIVO) return
    gesturePrefs.edit().putLong(GUIDE_VISIT, System.currentTimeMillis())
        .putBoolean(GUIDE_NAVIGATION, navigation).apply()
}

internal fun HomeActivity.consumeGuideVisit(): GuideReturn {
    val at = gesturePrefs.getLong(GUIDE_VISIT, 0)
    if (at == 0L) return GuideReturn.NONE
    val nav = gesturePrefs.getBoolean(GUIDE_NAVIGATION, false)
    gesturePrefs.edit().remove(GUIDE_VISIT).remove(GUIDE_NAVIGATION).apply()
    if ((System.currentTimeMillis() - at) !in 0..600_000L) return GuideReturn.NONE
    return if (nav && compatibleOS) GuideReturn.NAVIGATION else GuideReturn.HOME
}

internal fun HomeActivity.openSystemGestures() {
    if (!compatibleOS || NavigationBar(this).pending() || NavigationAccess.busy) return
    val intent = navigationPanel()
    if (intent == null) toast(tr("请在设置中搜索「系统导航方式」"))
    recordGuideVisit(true)
    if (intent != null && runCatching { startActivity(intent) }.isSuccess) return
    if (!external(Intent(Settings.ACTION_SETTINGS))) consumeGuideVisit()
}

internal fun HomeActivity.defaultHomePanel(navigationOnly: Boolean = false): MetroPanel {
    val family = deviceFamily
    val bar = NavigationBar(this)
    val page = MetroPanel(this, if (navigationOnly) tr("手势导航") else tr("默认桌面"))
    val panel = column()
    val help = if (navigationOnly) gestureHelp() else homeHelp()
    page.body.addView(SettingsPair(this, panel, guideNote(help)), FILL, AUTO)
    var attempted = false
    var showHomeList = false
    var access: NavigationAccess? = null
    var error: String? = null
    fun action(s: String, primary: Boolean = false, click: () -> Unit) {
        panel.addView(label(if (primary) s else "$s  ›", 17, if (primary) accentText else accentInk).apply {
            if (primary) { setBackgroundColor(accent); gravity = Gravity.CENTER }
            minimumHeight = dp(48)
            pad(0, 8)
            press(click)
        }, FILL, AUTO)
    }
    fun compatibility() {
        openSetting(SettingsSection.GESTURES, nested = true)
    }
    fun chooseHome() {
        // Changing HOME may relaunch our singleTask activity and dismiss this page.
        error = null
        recordGuideVisit(attempted)
        if (showHomeList) openHomeSettings() else requestHome()
        showHomeList = true
    }
    fun setHomeWithService() {
        if (NavigationAccess.busy) return toast(tr("正在处理授权，请稍候"))
        if (homeStatus().selected || bar.pending()) {
            page.refresh?.invoke()
            return
        }
        val service = enhancedState()
        if (service != ShizukuState.READY && service != ShizukuState.ALLOWED) {
            openSetting(SettingsSection.ACTIVATION, nested = true)
            return
        }
        error = null
        val request = NavigationAccess(applicationContext, NavigationAccess.Action.SET_HOME,
            { page.isAttachedToWindow && panel.hasWindowFocus() && !isFinishing && !isDestroyed },
            { !bar.pending() && !homeStatus().selected }) { failure ->
            access = null
            if (page.isAttachedToWindow && !isFinishing && !isDestroyed) {
                error = failure
                updateHomeStatus()
                page.refresh?.invoke()
                if (homeStatus().selected) toast(tr("当前默认桌面为 Metro"))
            }
        }
        access = request
        request.start()
        page.refresh?.invoke()
    }
    fun render() {
        val state = homeStatus()
        val mode = SystemNavigation.read(bar.read())
        val route = XiaomiStep.next(state, mode, attempted, bar.pending())
        panel.removeAllViews()
        val recover = family == DeviceFamily.XIAOMI && route == XiaomiStep.RESTORE_BUTTONS
        val summary = when {
            family != DeviceFamily.XIAOMI -> homeCaption(state)
            route == XiaomiStep.MANAGED -> tr("请先恢复三键再更改桌面或导航方式")
            recover -> tr("请先选回经典导航键，再选择 Metro")
            !state.selected -> state.summary
            mode == SystemNavigation.GESTURES -> tr("当前默认桌面为 Metro · 系统手势")
            mode == SystemNavigation.BUTTONS -> tr("当前默认桌面为 Metro · 经典导航键")
            else -> state.summary
        }
        panel.addView(label(summary, 16, accentInk).apply { pad(0, 9) })
        if (access != null) {
            panel.addView(label(tr("正在处理授权…"), 16))
            return
        }
        if (family == DeviceFamily.XIAOMI && route == XiaomiStep.MANAGED) {
            action(tr("管理手势与恢复"), true) { compatibility() }
            return
        }
        if (recover) {
            action(tr("选择经典导航键"), true) { openSystemGestures() }
            action(tr("选择默认桌面")) { chooseHome() }
            return
        }
        if (family == DeviceFamily.OPPO && Build.VERSION.SDK_INT >= 31 &&
            (state.roleHeld == true || MetroActivation.homeReturn(this))) {
            panel.addView(Switch(this).apply {
                text = tr("OPPO 上滑返回 Metro")
                textSize = 18f
                setTextColor(palette.foreground)
                switchPadding = dp(12)
                minimumHeight = dp(52)
                isChecked = MetroActivation.homeReturn(context)
                isEnabled = isChecked || (MetroActivation.connected && state.roleHeld == true)
                setOnCheckedChangeListener { _, on ->
                    isEnabled = false
                    MetroActivation.setHomeReturn(context, on) { ok ->
                        if (page.isAttachedToWindow && !isDestroyed && !isFinishing) {
                            if (!ok) toast(tr("请检查增强服务后重试。"))
                            updateHomeStatus()
                            page.refresh?.invoke()
                        }
                    }
                }
            }, FILL, AUTO)
            panel.addView(label(tr("需将 Metro 设为默认桌面并连接内置无线 ADB。系统打开原桌面时会自动切回 Metro。已有悬浮窗权限时会提前显示磁贴。要直接返回，可启用兼容手势，从系统手势条上方的中央上滑。"), 15, palette.muted).apply { pad(0, 8) })
            if (!MetroActivation.connected && (state.selected || shizukuState() in listOf(ShizukuState.READY, ShizukuState.ALLOWED)))
                action(tr("激活增强服务")) { openSetting(SettingsSection.ACTIVATION, nested = true) }
            if (state.roleHeld == true && (state.selected || LocalBridge.homeReturnActive)) {
                if (LocalBridge.homeReturnActive)
                    action(tr("设置兼容手势")) { compatibility() }
                action(tr("更改默认桌面")) { openHomeSettings() }
                return
            }
        }
        if (!state.selected) {
            val label = if (showHomeList || !state.canRequest) tr("选择默认桌面") else tr("设为默认桌面")
            action(label, true) { chooseHome() }
        }
        if (family == DeviceFamily.VIVO) {
            action(tr("打开安全设置")) {
                external(systemPanel(Settings.ACTION_SECURITY_SETTINGS) ?: Intent(Settings.ACTION_SETTINGS))
            }
        }
        if (!state.selected && !bar.pending()) {
            val service = enhancedState()
            if (error != null || state.offerShizuku(family, showHomeList, service)) {
                val hint = error ?: tr("列表只有系统桌面？可通过增强服务为当前用户设置 Metro。不会停用系统桌面或更改导航方式。")
                panel.addView(label(hint, 15, palette.muted).apply { pad(0, 10) })
                if (service == ShizukuState.READY || service == ShizukuState.ALLOWED)
                    action(tr("一键设为默认桌面")) { setHomeWithService() }
                else action(tr("激活增强服务")) { openSetting(SettingsSection.ACTIVATION, nested = true) }
            }
        }
        if (family == DeviceFamily.XIAOMI && state.selected) {
            when (route) {
                XiaomiStep.SYSTEM_SELECTED -> {
                    action(tr("更改系统导航方式")) { openSystemGestures() }
                    action(tr("设置兼容手势")) { compatibility() }
                }
                XiaomiStep.OFFER_COMPATIBILITY -> {
                    action(tr("设置兼容手势"), true) { compatibility() }
                    action(tr("更改系统导航方式")) { openSystemGestures() }
                }
                XiaomiStep.SYSTEM_SETTINGS -> {
                    action(tr("设置系统手势"), true) { openSystemGestures() }
                    action(tr("改用兼容手势")) { compatibility() }
                }
                else -> Unit
            }
        }
        if (state.selected && !navigationOnly)
            action(tr("更改默认桌面"), family != DeviceFamily.XIAOMI) { openHomeSettings() }
    }
    page.refresh = ::render
    page.guideReturn = { returned ->
        attempted = attempted || returned
        render()
    }
    page.saveState = {
        android.os.Bundle().apply {
            putBoolean("attempted", attempted)
            putBoolean("showHomeList", showHomeList)
        }
    }
    page.restoreState = {
        attempted = it.getBoolean("attempted")
        showHomeList = it.getBoolean("showHomeList")
        render()
    }
    page.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            access?.close()
            access = null
        }
    })
    return page
}
