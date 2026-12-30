package com.metrostart.launcher

import android.app.AlertDialog
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean
import rikka.shizuku.Shizuku

internal const val WINDOW_APP = "window.component"

internal fun Context.splitIntent(app: String) = Intent(this, SplitActivity::class.java)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    .putExtra(WINDOW_APP, app)
    .putExtra("window.session", java.util.UUID.randomUUID().toString())

// Preserve the real launcher alias, including a manually bound built-in tile.
internal fun HomeActivity.windowApp(id: String): String? {
    if (!Tile(id).appTile) return null
    val entry = catalog.find(id) ?: return null
    if (entry.pkg == packageName) return null
    val name = AppInstance.component(entry.id)?.let(ComponentName::unflattenFromString) ?: return null
    if (entry.secondary) {
        val info = entry.activity ?: return null
        if (info.user == Process.myUserHandle() || info.componentName != name) return null
    }
    return entry.id.takeIf { name.packageName == entry.pkg }
}

internal fun HomeActivity.openWindow(id: String, split: Boolean) = windowLaunch.start(id, split)

/** A display may outlive the selected copy. Resolve its serial again, never
 * falling back to a personal Intent if the profile or launcher alias is gone. */
internal fun Context.launchWindowFullscreen(id: String) = launchInstance(id, null)

// LauncherApps uses the caller's real identity. In particular a shell context
// is not the HOME app, even if the command was issued on its behalf.
internal fun Context.windowStarter(id: String, valid: () -> Boolean) = object : IWindowStarter.Stub() {
    private val used = AtomicBoolean()
    override fun launch(displayId: Int): Boolean {
        val uid = Binder.getCallingUid()
        if ((uid != 2000 && uid != 0) || displayId <= 0 || !valid() || !used.compareAndSet(false, true))
            return false
        val token = Binder.clearCallingIdentity()
        try {
            return launchInstance(id, ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle())
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }
}

private fun Context.launchInstance(id: String, options: android.os.Bundle?): Boolean = runCatching {
    val name = AppInstance.component(id)?.let(ComponentName::unflattenFromString) ?: return false
    if (name.packageName == packageName) return false
    if (!AppInstance.secondary(id) && options == null) {
        startActivity(Intent.makeMainActivity(name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } else if (!AppInstance.secondary(id)) {
        val launcher = getSystemService(LauncherApps::class.java) ?: return false
        launcher.startMainActivity(name, Process.myUserHandle(), null, options)
    } else {
        val serial = AppInstance.serial(id) ?: return false
        val launcher = getSystemService(LauncherApps::class.java) ?: return false
        val users = getSystemService(UserManager::class.java) ?: return false
        val user = launcher.profiles.singleOrNull {
            it != Process.myUserHandle() && users.getSerialNumberForUser(it) == serial
        } ?: return false
        if (Build.VERSION.SDK_INT >= 35 &&
            launcher.getLauncherUserInfo(user)?.userType != UserManager.USER_TYPE_PROFILE_CLONE) return false
        val entry = launcher.getActivityList(name.packageName, user)
            .firstOrNull { it.user == user && it.componentName == name } ?: return false
        launcher.startMainActivity(entry.componentName, entry.user, null, options)
    }
    true
}.onFailure {
    Log.w("MetroWindows", "Launcher instance unavailable: ${it.javaClass.simpleName}")
}.getOrDefault(false)

/** Keep permission results tied to the same home, foreground gesture and app binding. */
internal class WindowLaunch(private val home: HomeActivity) {
    companion object {
        const val OVERLAY = 761
        private var nextCode = 7800
        private const val CONSENT = "windows.consent"
    }

    private class Request(val tile: String, val app: String, val split: Boolean, val workspace: StagePreset? = null)
    private var pending: Request? = null
    private val main = Handler(Looper.getMainLooper())
    private var code = 0
    private var overlay = false
    private var ready = false
    private val result = Shizuku.OnRequestPermissionResultListener { request, answer ->
        main.post {
            if (request == code && pending != null) {
                clearListener()
                if (answer == PackageManager.PERMISSION_GRANTED) resumeRequest()
                else deny()
            }
        }
    }

    fun start(id: String, split: Boolean) {
        if (pending != null || !home.hasWindowFocus() || home.isFinishing || home.isDestroyed) return
        val preset = if (split) home.board.tiles.find { it.id == id }?.workspace else null
        val component = preset?.apps?.first() ?: home.windowApp(id)
            ?: return home.toast(tr("应用已不可用，请编辑磁贴移除或更换"))
        // Some protected screens suppress overlays, including their own floating window.
        // Keep a way out from HOME even when the notification is not visible.
        val current = FloatingWindowService.activeApp
        if (current != null && !split) {
            val dialog = AlertDialog.Builder(home).setTitle(tr("关闭当前小窗？"))
                .setPositiveButton(tr("关闭")) { _, _ -> FloatingWindowService.dismiss() }
                .setNegativeButton(tr("取消"), null)
            if (current != component) dialog.setNeutralButton(tr("更换应用")) { _, _ ->
                begin(Request(id, component, false))
            }
            home.showGestureDialog(dialog.create())
            return
        }
        if (Build.VERSION.SDK_INT < 29 || !home.packageManager.hasSystemFeature(
                PackageManager.FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS)) {
            return home.toast(tr("需要 Android 10 或更高版本，并支持在副屏打开应用。"))
        }
        val state = home.enhancedState()
        if (state != ShizukuState.ALLOWED && state != ShizukuState.READY) {
            home.activationPage()
            return
        }
        val request = Request(id, component, split, preset)
        if (home.prefs.getBoolean(CONSENT, false)) {
            begin(request)
        } else {
            home.showGestureDialog(AlertDialog.Builder(home).setTitle(tr("启用分屏和小窗？"))
                .setMessage(tr("Metro 在虚拟屏幕中打开应用，并向对应窗口转发触控。受保护内容可能黑屏，请切回全屏操作。"))
                .setPositiveButton(tr("继续")) { _, _ ->
                    home.prefs.edit().putBoolean(CONSENT, true).apply()
                    begin(request)
                }.setNegativeButton(tr("取消"), null).create())
        }
    }

    private fun begin(request: Request) {
        pending = request
        main.postDelayed({
            cancel()
            home.toast(tr("请检查增强服务后重试。"))
        }, 90_000)
        when (home.enhancedState()) {
            ShizukuState.ALLOWED -> resumeRequest()
            ShizukuState.READY -> runCatching {
                if (Shizuku.shouldShowRequestPermissionRationale()) return deny()
                code = ++nextCode
                Shizuku.addRequestPermissionResultListener(result, main)
                Shizuku.requestPermission(code)
            }.onFailure { deny() }
            else -> deny()
        }
    }

    private fun deny() {
        cancel()
        home.toast(tr("请在 Shizuku 的「已授权的应用」中允许 Metro Launcher 后重试。"))
    }

    private fun resumeRequest() {
        ready = true
        main.post { onFocus() }
    }

    fun onFocus() {
        val request = pending ?: return
        if (!ready || !home.hasWindowFocus() || home.isDestroyed || home.isFinishing) return
        ready = false
        if (request.workspace != null) {
            if (home.board.tiles.none { it.id == request.tile && it.workspace == request.workspace }) return cancel()
        } else if (home.windowApp(request.tile) != request.app) return cancel()
        if (home.enhancedState() != ShizukuState.ALLOWED) {
            cancel()
            return home.toast(tr("请检查增强服务后重试。"))
        }
        if (!request.split && !Settings.canDrawOverlays(home)) {
            home.showGestureDialog(AlertDialog.Builder(home).setTitle(tr("小窗"))
                .setMessage(tr("请允许 Metro Launcher 显示在其他应用上层，然后返回。仅小窗需要这项权限。"))
                .setNegativeButton(tr("取消")) { _, _ -> cancel() }
                .setOnCancelListener { cancel() }
                .setPositiveButton(tr("打开设置")) { _, _ ->
                    if (pending !== request) return@setPositiveButton
                    overlay = true
                    runCatching {
                        home.startActivityForResult(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${home.packageName}")), OVERLAY)
                    }.onFailure {
                        cancel()
                        home.toast(tr("该设备没有提供此入口"))
                    }
                }.create())
            return
        }
        cancel()
        if (request.split) {
            val intent = home.splitIntent(request.app)
            request.workspace?.let {
                intent.putExtra(StagePins.EXTRA, StagePins.encode(it).toString())
                intent.putExtra(StagePins.TILE, request.tile)
                return home.openWorkspace(request.tile, intent)
            }
            if (FloatingWindowService.dismiss(intent)) home.launchedFromHome() else home.external(intent)
        } else {
            runCatching {
                home.startForegroundService(Intent(home, FloatingWindowService::class.java)
                    .putExtra(WINDOW_APP, request.app))
            }.onFailure { home.toast(tr("无法打开小窗，请检查悬浮窗权限。")) }
        }
    }

    fun overlayResult() {
        if (!overlay || pending == null) return
        overlay = false
        if (Settings.canDrawOverlays(home)) resumeRequest() else cancel()
    }

    private fun clearListener() {
        if (code != 0) Shizuku.removeRequestPermissionResultListener(result)
        code = 0
    }

    fun cancel() {
        clearListener()
        pending = null
        overlay = false
        ready = false
        main.removeCallbacksAndMessages(null)
    }
}
