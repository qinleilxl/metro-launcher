package com.metrostart.launcher

import android.Manifest
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.Switch
import rikka.shizuku.Shizuku

private const val NOTIFICATION_PERMISSION = 749
private const val SHIZUKU_PERMISSION = 750

private fun View.visible(show: Boolean) {
    visibility = if (show) View.VISIBLE else View.GONE
}

private fun HomeActivity.activationButton(name: String, primary: Boolean = false, action: () -> Unit) =
    label(name, 17, if (primary) accentText else accentInk).apply {
        minimumHeight = dp(48)
        if (primary) {
            setBackgroundColor(accent)
            gravity = Gravity.CENTER
        }
        pad(if (primary) 10 else 0, 9)
        press(action)
    }

private fun HomeActivity.openDeveloperOptions() {
    hideKeyboard()
    val target = systemPanel(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
    if (target != null && runCatching { startActivity(target) }.isSuccess) return
    toast(tr("请在系统设置中搜索「开发者选项」"))
    external(Intent(Settings.ACTION_SETTINGS))
}

private fun HomeActivity.openBackup() {
    when (shizukuState()) {
        ShizukuState.READY -> runCatching {
            if (Shizuku.shouldShowRequestPermissionRationale()) {
                toast(tr("请在 Shizuku 的「已授权的应用」中允许 Metro Launcher 后重试。"))
                packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)?.let { external(it) }
            } else Shizuku.requestPermission(SHIZUKU_PERMISSION)
        }.onFailure { toast(tr("无法申请授权，请检查 Shizuku 是否正在运行。")) }
        ShizukuState.OLD, ShizukuState.ABSENT ->
            external(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")))
        else -> packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)?.let { external(it) }
    }
}

internal fun HomeActivity.activationPage() = showPage(activationPanel())

internal fun HomeActivity.activationPanel(): MetroPanel {
    val panel = MetroPanel(this, tr("增强服务"))
    val wireless = Build.VERSION.SDK_INT >= 30
    panel.info(tr("激活后，Metro 可使用系统调试权限管理分屏、小窗和默认桌面。"))
    val guide = if (wireless) WirelessGuide(this, panel) else null
    if (!wireless) panel.info(tr("内置无线 ADB 需要 Android 11 或更新版本。"))
    panel.heading(if (wireless) tr("备用方式") else "Shizuku")
    val backupState = label("", 20)
    val backup = activationButton("") { openBackup() }
    panel.body.addView(backupState)
    panel.body.addView(backup, FILL, AUTO)
    panel.status = {
        val state = shizukuState()
        backupState.text = state.caption
        backup.text = when (state) {
            ShizukuState.ABSENT, ShizukuState.OLD -> tr("打开官网")
            ShizukuState.READY -> tr("前往授权")
            else -> tr("打开 Shizuku")
        } + "  ›"
        guide?.refresh()
    }
    panel.refresh = panel.status
    // Shizuku can start or stop from a PC without a focus change in this activity.
    panel.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        private val main = Handler(Looper.getMainLooper())
        private val available = Shizuku.OnBinderReceivedListener { panel.status?.invoke() }
        private val lost = Shizuku.OnBinderDeadListener { panel.status?.invoke() }
        override fun onViewAttachedToWindow(v: View) {
            Shizuku.addBinderReceivedListener(available, main)
            Shizuku.addBinderDeadListener(lost, main)
        }
        override fun onViewDetachedFromWindow(v: View) {
            Shizuku.removeBinderReceivedListener(available)
            Shizuku.removeBinderDeadListener(lost)
        }
    })
    return panel
}

/** Keep the controls attached while the connection changes. Rebuilding the page would
 * discard partially typed codes and move the keyboard as Android returns from Settings. */
private class WirelessGuide(private val home: HomeActivity, private val panel: MetroPanel) :
    View.OnAttachStateChangeListener, Runnable {
    private val service = MetroActivation
    private val statusTitle = home.label("", 26, home.accentInk).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val detail = home.label("", 15, home.palette.muted).apply { pad(0, 8) }
    private val steps = home.column()
    private val start = home.activationButton(tr("开始配对"), true) { begin() }
    private val connect = home.activationButton(tr("重新连接"), true) { submit() }
    private val developer = home.activationButton(tr("打开开发者选项") + "  ›") { home.openDeveloperOptions() }
    private val cancel = home.activationButton(tr("取消")) {
        clearFields()
        service.cancel(home)
        refresh()
    }
    private val fields = home.column()
    private val manual = home.activationButton("") {
        if (fields.visibility == View.VISIBLE) clearFields() else fields.visible(true)
        refresh()
    }
    private val notifications = home.activationButton(tr("开启配对通知") + "  ›") {
        home.external(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, home.packageName))
    }
    private val code = numberField(6, true).apply { hint = tr("6 位配对码") }
    private val port = numberField(5, false)
    private val note = home.label("", 14, home.palette.muted).apply { pad(0, 8) }
    private val submit = home.activationButton(tr("确定"), true) { submit() }
    private val forget = home.activationButton(tr("忘记配对") + "  ›") { confirmForget() }
    private var showNotifications = false
    private var lastStatus: ActivationState? = null
    private var paired = false
    private var connected = false

    init {
        with(home) {
            panel.heading(tr("内置无线 ADB"))
            panel.body.addView(statusTitle)
            panel.body.addView(detail)
            step("1", tr("连接可信的 Wi-Fi，点「开始配对」并允许通知。在开发者选项中打开「无线调试」。"))
            step("2", tr("点「使用配对码配对设备」。保持弹窗打开，下拉通知栏，向 Metro 回复 6 位配对码。"))
            steps.setPadding(0, 0, 0, dp(12))
            fields.addView(note)
            fields.addView(code, FILL, AUTO)
            fields.addView(port, LinearLayout.LayoutParams(FILL, AUTO).apply { setMargins(0, dp(8), 0, dp(12)) })
            fields.addView(submit, FILL, AUTO)
            fields.visible(false)
            for (view in listOf(steps, start, connect, cancel, developer, notifications, manual, fields))
                panel.body.addView(view, FILL, AUTO)
            panel.body.addView(Switch(home).apply {
                text = tr("重启后自动重连")
                textSize = 18f
                setTextColor(palette.foreground)
                minimumHeight = dp(52)
                switchPadding = dp(12)
                isChecked = service.auto(home)
                setOnCheckedChangeListener { _, on -> service.setAuto(home, on) }
            }, FILL, AUTO)
            panel.info(tr("仅连接已配对的本机。若系统在重启后关闭无线调试，请手动重新打开。"))
            panel.body.addView(forget, FILL, AUTO)
        }
        panel.permissionResult = { request ->
            if (request == NOTIFICATION_PERMISSION) postAndOpen()
        }
        panel.addOnAttachStateChangeListener(this)
    }

    private fun step(index: String, description: String) = with(home) {
        steps.addView(row().apply {
            gravity = Gravity.TOP
            isBaselineAligned = false
            pad(0, 6)
            addView(label(index, 26, accentInk), dp(35), AUTO)
            weight(label(description, 16).apply { setPadding(0, dp(5), 0, 0) })
        }, FILL, AUTO)
    }

    private fun numberField(limit: Int, secret: Boolean) = with(home) {
        searchField("").apply {
            inputType = InputType.TYPE_CLASS_NUMBER or if (secret) InputType.TYPE_NUMBER_VARIATION_PASSWORD else 0
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_ACTION_DONE
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            filters = arrayOf(InputFilter.LengthFilter(limit))
            setBackgroundColor(palette.field)
            minimumHeight = dp(48)
            pad(12, 8)
            setOnEditorActionListener { _, _, _ -> submit(); true }
        }
    }

    private fun begin() {
        if (Build.VERSION.SDK_INT >= 33 &&
            home.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            home.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION_PERMISSION)
        } else {
            postAndOpen()
            refresh()
        }
    }

    private fun postAndOpen() {
        if (home.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true) {
            service.beginPairing(home)
            if (service.status == ActivationState.WAITING) {
                showNotifications = false
                clearFields()
                home.openDeveloperOptions()
                return
            }
        }
        showNotifications = true
        fields.visible(true)
    }

    private fun clearFields() {
        if (fields.hasFocus()) home.hideKeyboard()
        code.text.clear()
        port.text.clear()
        fields.visible(false)
    }

    private fun submit() {
        val portText = if (fields.visibility == View.VISIBLE) port.text.toString() else ""
        val number = portText.toIntOrNull()
        if (portText.isNotEmpty() && (number == null || number !in 1..65535)) {
            port.error = tr("端口范围为 1 至 65535")
            port.requestFocus()
            return
        }
        if (!paired) {
            val digits = code.text.toString()
            if (!ActivationPolicy.validCode(digits)) {
                code.error = tr("6 位配对码")
                code.requestFocus()
                return
            }
            code.text.clear()
            service.pair(home, digits, number)
        } else service.reconnect(home, number)
        port.text.clear()
        home.hideKeyboard()
        refresh()
    }

    private fun confirmForget() {
        home.showGestureDialog(AlertDialog.Builder(home).setTitle(tr("忘记配对"))
            .setMessage(tr("将停止本机增强服务并清除配对密钥。也可在系统「无线调试」中移除 Metro。"))
            .setNegativeButton(tr("取消"), null)
            .setPositiveButton(tr("关闭并清除")) { _, _ -> service.forget(home); refresh() }.create())
    }

    fun refresh() {
        val state = service.status
        paired = service.paired(home)
        connected = service.connected
        if (state == ActivationState.EXPIRED && state != lastStatus) clearFields()
        lastStatus = state
        val waiting = state == ActivationState.WAITING
        val busy = state == ActivationState.PAIRING || state == ActivationState.CONNECTING
        val editable = !connected && !busy
        statusTitle.text = when {
            connected -> tr("已激活")
            waiting -> tr("等待配对码")
            state == ActivationState.PAIRING -> tr("正在配对…")
            state == ActivationState.CONNECTING -> tr("正在连接…")
            state == ActivationState.PAIR_FAILED -> tr("配对失败")
            state == ActivationState.EXPIRED -> tr("配对已超时")
            state == ActivationState.FAILED || state == ActivationState.NEED_DEBUGGING -> tr("连接失败")
            paired -> tr("已配对")
            else -> tr("未激活")
        }
        detail.text = when {
            connected -> tr("长按应用磁贴，选择分屏或小窗。")
            busy -> ""
            state == ActivationState.FAILED -> tr("请重试。若系统已移除 Metro，请忘记配对后重新配对。")
            state == ActivationState.NEED_DEBUGGING || paired -> tr("请确认已开启无线调试。若无法自动连接，可手动输入连接端口。")
            state == ActivationState.PAIR_FAILED || state == ActivationState.EXPIRED ->
                tr("请重新获取配对码，确认使用配对弹窗中的端口。")
            else -> ""
        }
        detail.visible(detail.text.isNotEmpty())
        steps.visible(editable && !paired)
        start.visible(editable && !waiting && !paired)
        connect.visible(editable && paired)
        developer.visible(editable && (paired || waiting || fields.visibility == View.VISIBLE))
        notifications.visible(editable && !paired && showNotifications)
        cancel.visible(busy || waiting)
        manual.visible(editable)
        forget.visible(paired && !busy && !waiting)
        if (!editable && fields.visibility == View.VISIBLE) clearFields()
        manual.text = (if (paired) tr("手动输入连接端口") else tr("手动输入配对码")) +
            if (fields.visibility == View.VISIBLE) "  −" else "  ＋"
        code.visible(!paired)
        port.hint = if (paired) tr("连接端口") else tr("配对端口（可选）")
        note.text = if (paired) tr("填写「无线调试」主页上 IP 地址后的端口。")
            else tr("用分屏保持配对弹窗打开。通知不可用时，在这里输入弹窗中的配对码和端口。")
    }

    override fun onViewAttachedToWindow(view: View) { panel.post(this) }
    override fun onViewDetachedFromWindow(view: View) {
        panel.removeCallbacks(this)
        code.text.clear()
    }
    override fun run() {
        if (!panel.isAttachedToWindow) return
        if (panel.hasWindowFocus() && (service.status != lastStatus || service.connected != connected ||
                service.paired(home) != paired)) refresh()
        panel.postDelayed(this, 500)
    }
}
