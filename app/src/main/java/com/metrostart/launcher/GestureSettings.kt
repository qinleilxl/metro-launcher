package com.metrostart.launcher

import android.app.AlertDialog
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.CountDownTimer
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch

internal fun HomeActivity.showGestureDialog(dialog: AlertDialog, onDismiss: () -> Unit = {}) {
    gestureDialogs.add(dialog)
    dialog.setOnDismissListener {
        gestureDialogs.remove(dialog)
        onDismiss()
    }
    dialog.show()
}

internal fun HomeActivity.gestureStatus(): String {
    val bar = NavigationBar(this)
    return when {
        bar.pending() -> if (bar.checkHidden())
            tr("已开启 · 正在管理三键导航") else tr("请先恢复三键导航")
        compatibleOS && !useGestures -> tr("系统导航与兼容手势")
        !useGestures -> tr("已关闭 · 使用系统导航")
        !MetroGestures.connected -> tr("等待开启「Metro 手势」无障碍服务")
        !MetroGestures.running -> tr("边缘手势未就绪 · 请保留三键")
        else -> tr("已开启 · 边缘滑动")
    }
}

private fun HomeActivity.addRestoreTile() {
    fun manual() = toast(tr("下拉控制中心，编辑快捷开关，添加「恢复导航栏」"))
    if (Build.VERSION.SDK_INT < 33) return manual()
    runCatching {
        getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(this, RestoreNavigationTile::class.java), tr(getString(R.string.restore_nav)),
            Icon.createWithResource(this, R.drawable.g_reset), mainExecutor
        ) {
            when (it) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED,
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> toast(tr("「恢复导航栏」已添加"))
                else -> manual()
            }
        }
    }.onFailure { manual() }
}

internal fun HomeActivity.gestureSettings() {
    MetroGestures.ensureRunning()
    val bar = NavigationBar(applicationContext)
    val panel = column().apply { setBackgroundColor(palette.panel); pad(20, 10) }
    val scroll = ScrollView(this).apply { addView(panel) }
    val dialog = AlertDialog.Builder(this).setView(scroll).setNegativeButton(tr("完成"), null).create()
    fun note(s: String) = label(s, 15, palette.muted).apply {
        setLineSpacing(dp(3).toFloat(), 1f)
        pad(0, 6)
        panel.addView(this, FILL, AUTO)
    }
    fun button(s: String, primary: Boolean = false, action: () -> Unit) =
        label(s, 17, if (primary) Color.WHITE else palette.link).apply {
            gravity = if (primary) Gravity.CENTER else Gravity.CENTER_VERTICAL
            if (primary) setBackgroundColor(accent)
            minimumHeight = dp(48)
            pad(0, 7)
            press(action)
            panel.addView(this, FILL, AUTO)
        }

    panel.addView(settingsHeading(tr("手势兼容模式"), ::gestureHelp), FILL, AUTO)
    val enabled = Switch(this).apply {
        text = tr("启用边缘手势")
        textSize = 19f
        setTextColor(palette.foreground)
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        thumbTintList = ColorStateList(states, intArrayOf(accentInk, palette.muted))
        trackTintList = ColorStateList(states, intArrayOf(accentInk, palette.muted)).withAlpha(85)
    }
    panel.addView(enabled, FILL, dp(48))
    val status = note("").apply { setTextColor(accentInk) }
    val authorize = button(tr("开启「Metro 手势」无障碍服务  ›")) {
        external(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }
    val rescue = button(tr("紧急恢复导航栏"), true) {
        if (!emergencyRestore()) external(navigationSettings())
    }
    val addTile = button(tr("添加恢复开关到控制中心  ›")) { addRestoreTile() }
    val systemMode = button(tr("打开系统导航方式  ›")) {
        when {
            bar.pending() -> toast(tr("请先恢复三键导航"))
            compatibleOS && homeStatus().selected && !NavigationAccess.busy -> {
                dialog.dismiss()
                openSystemGestures()
            }
            else -> external(navigationSettings())
        }
    }
    var access: NavigationAccess? = null
    var refreshNavigation: () -> Unit = {}
    if (compatibleOS) {
        val navStatus = note("").apply { setTextColor(accentInk) }
        val explanation = note("")
        fun focused() = dialog.isShowing && panel.hasWindowFocus() && !isFinishing && !isDestroyed
        fun request(grant: Boolean) {
            if (NavigationAccess.busy) return
            val state = shizukuState()
            if (state != ShizukuState.READY && state != ShizukuState.ALLOWED) {
                shizukuHelp(state)
                return
            }
            val action = if (grant) NavigationAccess.Action.GRANT_NAVIGATION else NavigationAccess.Action.REVOKE_NAVIGATION
            access = NavigationAccess(applicationContext, action, ::focused, {
                if (grant) readyToHide(bar) && !hasNavGrant
                else hasNavGrant && bar.readyToRevoke()
            }) { failure ->
                if (dialog.isShowing && !isFinishing && !isDestroyed) {
                    refreshNavigation()
                    when {
                        !focused() -> toast(failure ?: tr("权限已更新，请返回手势设置查看"))
                        failure != null -> shizukuHelp(shizukuState(), failure)
                        grant -> startNavigationTrial(bar)
                        else -> toast(tr("已撤销修改安全设置权限，基础手势仍可使用"))
                    }
                }
            }.also { it.start() }
            refreshNavigation()
        }
        var displayed = NavigationOption.WAIT
        val hide = button("") {
            val state = shizukuState()
            val option = NavigationOption.select(state, hasNavGrant, bar.pending(), NavigationAccess.busy)
            when {
                // A tap on "打开 Shizuku" must never turn into a grant if the service just connected.
                option != displayed -> toast(tr("导航状态已更新，请重新选择"))
                option == NavigationOption.WAIT -> toast(tr("正在处理授权，请稍候"))
                option == NavigationOption.RESTORE -> if (bar.restore()) toast(tr("已恢复三键导航")) else external(navigationSettings())
                option != NavigationOption.TRIAL && option != NavigationOption.GRANT -> shizukuHelp(state)
                !MetroGestures.running -> toast(tr("请先开启边缘手势"))
                !homeStatus().selected -> toast(tr("请先将 Metro 设为默认桌面"))
                bar.read() != BarTransaction.BUTTONS -> {
                    toast(tr("请先在系统设置选择三键导航"))
                    external(navigationSettings())
                }
                option == NavigationOption.TRIAL -> hideNavigation(bar)
                else -> request(true)
            }
            refreshNavigation()
        }
        val revoke = button(tr("撤销导航授权  ›")) {
            if (NavigationAccess.busy) return@button
            showGestureDialog(AlertDialog.Builder(this).setTitle(tr("撤销导航授权？"))
                .setMessage(tr("先恢复三键，再通过 Shizuku 撤销 Metro 的「修改安全设置」权限。基础手势可以继续使用。\n\n如需同时取消 Shizuku 访问，请在撤销成功后到 Shizuku 的「已授权的应用」中关闭 Metro Launcher。"))
                .setNegativeButton(tr("取消"), null)
                .setPositiveButton(tr("恢复并撤销")) { _, _ ->
                    if (bar.restore() && bar.readyToRevoke()) request(false)
                    else toast(tr("未确认三键已恢复，已保留权限。请先在系统设置中选择三键导航"))
                }.create())
        }
        refreshNavigation = refreshPanel@ {
            val granted = hasNavGrant
            // Revocation and emergency recovery must remain available even while disabled.
            val busy = NavigationAccess.busy
            revoke.visibility = if (granted && !busy) View.VISIBLE else View.GONE
            val showAccess = useGestures && MetroGestures.running &&
                (granted || bar.pending() || bar.read() == BarTransaction.BUTTONS)
            val visible = if (showAccess) View.VISIBLE else View.GONE
            navStatus.visibility = visible
            explanation.visibility = visible
            hide.visibility = visible
            if (!showAccess) return@refreshPanel
            val state = shizukuState()
            navStatus.text = when {
                granted -> tr("已获导航授权 · {0}", state.caption)
                state == ShizukuState.ALLOWED -> tr("未获导航授权 · {0}", state.caption)
                else -> state.caption
            }
            explanation.text = when {
                granted -> tr("隐藏和恢复无需保持 Shizuku 运行。强停 Metro 前请先恢复三键。")
                state == ShizukuState.ABSENT -> tr("保留三键也可以使用边缘手势，无需 Shizuku。")
                state == ShizukuState.STOPPED -> tr("请在 Shizuku 中通过无线调试启动服务，再回到这里授权。")
                state == ShizukuState.OLD -> tr("需要 Shizuku 13 或更新版本。")
                else -> tr("隐藏三键需授予「修改安全设置」权限。权限范围较大，Metro 仅用于导航。先确认手势可用并添加恢复开关。15 秒内未确认将恢复三键。")
            }
            displayed = NavigationOption.select(state, granted, bar.pending(), busy)
            hide.text = displayed.label
        }
    }
    val tuning = column()
    val expand = button(tr("调整触控范围和灵敏度  ﹢")) {}
    fun setExpanded(open: Boolean) {
        tuning.visibility = if (open) View.VISIBLE else View.GONE
        expand.text = if (open) tr("收起手势调整  −") else tr("调整触控范围和灵敏度  ﹢")
        if (open) scroll.post {
            if (tuning.visibility == View.VISIBLE) scroll.smoothScrollTo(0, panel.height)
        }
    }
    expand.setOnClickListener { setExpanded(tuning.visibility != View.VISIBLE) }
    tuning.visibility = View.GONE
    panel.addView(tuning)
    fun slider(title: String, key: String, min: Int, max: Int, default: Int, unit: String, step: Int = 1) {
        val text = label("", 16)
        tuning.addView(text)
        val barView = SeekBar(this).apply {
            contentDescription = title
            this.max = (max - min) / step
            progress = (gesturePrefs.getInt(key, default) - min) / step
            thumbTintList = ColorStateList.valueOf(accent)
            progressTintList = ColorStateList.valueOf(accent)
        }
        fun caption(value: Int) { text.text = "$title  ${min + value * step} $unit" }
        caption(barView.progress)
        barView.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onProgressChanged(bar: SeekBar, value: Int, user: Boolean) {
                caption(value)
                if (user) gesturePrefs.edit().putInt(key, min + value * step).apply()
            }
            override fun onStopTrackingTouch(bar: SeekBar) { MetroGestures.refresh() }
        })
        tuning.addView(barView, FILL, dp(46))
    }
    slider(tr("边缘宽度"), "edge", 5, 20, 10, "dp")
    slider(tr("触发距离"), "distance", 28, 92, 48, "dp")
    slider(tr("上滑停留时间"), "hold", 200, 750, 350, tr("毫秒"), 50)

    fun refresh() {
        val on = useGestures
        val pending = bar.pending()
        enabled.isChecked = on
        status.text = if (!on && !pending) tr("已关闭 · 使用系统导航") else gestureStatus()
        rescue.visibility = if (on || pending) View.VISIBLE else View.GONE
        addTile.visibility = if (on) View.VISIBLE else View.GONE
        systemMode.visibility = if (on && !pending && !NavigationAccess.busy) View.VISIBLE else View.GONE
        authorize.visibility = if (on && !MetroGestures.connected) View.VISIBLE else View.GONE
        expand.visibility = if (on) View.VISIBLE else View.GONE
        if (!on && tuning.visibility == View.VISIBLE) setExpanded(false)
        refreshNavigation()
        refreshGestureStatus()
    }
    enabled.setOnClickListener {
        if (enabled.isChecked) {
            gesturePrefs.edit().putBoolean("enabled", true).apply()
            MetroGestures.refresh()
            if (!MetroGestures.connected) {
                showGestureDialog(AlertDialog.Builder(this).setTitle(tr("允许跨应用使用手势？"))
                    .setMessage(tr("请在系统无障碍设置中开启「Metro 手势」。它只接收屏幕边缘的滑动，调用返回、主页和最近任务。不会读取页面、截屏、模拟点击或上传手势。触控区可能影响边缘按钮，可调整宽度或随时关闭。"))
                    .setPositiveButton(tr("前往设置")) { _, _ -> external(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    .setNegativeButton(tr("暂不开启")) { _, _ -> MetroGestures.stop(this); refresh() }
                    .setOnCancelListener { MetroGestures.stop(this); refresh() }.create())
            }
        } else {
            if (restoreBeforeStopping()) MetroGestures.stop(this) else {
                toast(tr("请先在系统设置恢复三键，再关闭手势"))
                external(navigationSettings())
            }
        }
        refresh()
    }
    // Service connection and quick-settings actions can complete while the dialog is open.
    val observer = object : Runnable {
        override fun run() {
            if (!dialog.isShowing) return
            if (panel.hasWindowFocus()) refresh()
            panel.postDelayed(this, 750)
        }
    }
    refresh()
    showGestureDialog(dialog) {
        panel.removeCallbacks(observer)
        access?.close()
        refreshGestureStatus()
    }
    panel.postDelayed(observer, 500)
}

private fun HomeActivity.readyToHide(bar: NavigationBar) =
    compatibleOS && useGestures && MetroGestures.running && !bar.pending() &&
        homeStatus().selected && bar.read() == BarTransaction.BUTTONS

internal fun HomeActivity.shizukuHelp(state: ShizukuState, error: String? = null, home: Boolean = false) {
    val download = state == ShizukuState.ABSENT || state == ShizukuState.OLD
    val message = error ?: if (home) tr("请先安装并启动 Shizuku 13 或更新版本，再回来点「Shizuku 一键设为默认桌面」。")
        else if (download) tr("请从官网安装 Shizuku 13 或更新版本。安装后通过无线调试启动，回到这里点「Shizuku 一键授权并隐藏三键」。")
        else tr("请在 Shizuku 中选择「通过无线调试启动」，按提示配对并启动，显示正在运行后回到这里。小米若限制授权，请检查「USB 调试（安全设置）」。")
    showGestureDialog(AlertDialog.Builder(this).setTitle(if (error == null) state.caption else tr("未完成导航授权"))
        .setMessage(message)
        .setPositiveButton(if (download) tr("打开官网") else tr("打开 Shizuku")) { _, _ ->
            val target = if (download) null else packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
            external(target ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/zh-hans/download/")))
        }.setNegativeButton(tr("取消"), null).create())
}

private fun HomeActivity.hideNavigation(bar: NavigationBar) {
    showGestureDialog(AlertDialog.Builder(this).setTitle(tr("隐藏三键导航栏？"))
        .setMessage(tr("请先确认手势可用，并在控制中心添加「恢复导航栏」。15 秒内未确认将自动恢复。\n\n强行停止 Metro 可能导致无法导航，请先恢复三键。"))
        .setNegativeButton(tr("取消"), null)
        .setPositiveButton(tr("隐藏三键")) { _, _ -> startNavigationTrial(bar) }.create())
}

private fun HomeActivity.startNavigationTrial(bar: NavigationBar) {
    if (navigationTrial != null || NavigationAccess.busy || !hasNavGrant || !readyToHide(bar)) {
        toast(tr("未隐藏三键，请检查默认桌面、手势和导航授权"))
        return
    }
    if (bar.hide()) {
        val trial = NavigationTrial(bar)
        trial.attach(this)
        trial.start()
    } else if (bar.pending()) {
        toast(tr("未完全恢复，请手动选择三键导航"))
        external(navigationSettings())
    } else toast(tr("系统未接受隐藏请求，已保留三键"))
}

// The timer and application-scoped bar survive a configuration change. The
// activity and its prompt are detached before the next activity takes over.
internal class NavigationTrial(private val bar: NavigationBar) : CountDownTimer(15_000, 1000) {
    private val started = SystemClock.elapsedRealtime()
    private var host: HomeActivity? = null
    private var prompt: AlertDialog? = null
    private var finished = false
    private var countdown = tr("15 秒后自动恢复三键")

    fun attach(home: HomeActivity) {
        if (finished) return
        host = home
        home.navigationTrial = this
        val dialog = AlertDialog.Builder(home).setTitle(tr("手势可以正常使用吗？"))
            .setMessage(countdown)
            .setNegativeButton(tr("立即恢复")) { _, _ -> finish() }
            .setPositiveButton(tr("保留隐藏")) { _, _ ->
                val keep = SystemClock.elapsedRealtime() - started < 15_000 &&
                    bar.checkHidden() && home.homeStatus().selected
                if (!keep) home.toast(tr("未确认手势或默认桌面状态，将恢复三键"))
                finish(keep)
            }.create()
        prompt = dialog
        dialog.setOnDismissListener { if (prompt === dialog) finish() }
        home.refreshGestureStatus()
        dialog.show()
    }

    fun detach(changing: Boolean) {
        if (changing) closeDialog() else finish()
    }

    private fun closeDialog() {
        host?.navigationTrial = null
        host = null
        val old = prompt
        prompt = null
        old?.dismiss()
    }

    override fun onTick(ms: Long) {
        val retry = SystemClock.elapsedRealtime() - started <= 2000 &&
            prompt?.window?.decorView?.hasWindowFocus() == true && host?.homeStatus()?.selected == true
        if (!bar.checkHidden(retryPartial = retry)) {
            if (bar.pending()) host?.toast(tr("未确认手势或默认桌面状态，将恢复三键"))
            return finish()
        }
        countdown = tr("{0} 秒后自动恢复三键。确认手势可用后再保留隐藏。", (ms + 999) / 1000)
        prompt?.setMessage(countdown)
    }

    override fun onFinish() = finish()

    private fun finish(keep: Boolean = false) {
        if (finished) return
        finished = true
        cancel()
        val home = host
        closeDialog()
        if (!keep && !bar.restore() && home != null) {
            home.toast(tr("自动恢复未完成，请在系统设置选择三键导航"))
            if (!home.isFinishing && !home.isDestroyed) home.external(home.navigationSettings())
        }
        home?.refreshGestureStatus()
    }
}
