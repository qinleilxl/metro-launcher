package com.metrostart.launcher

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuProvider
import kotlin.concurrent.thread

internal const val SHIZUKU_PACKAGE = ShizukuProvider.MANAGER_APPLICATION_ID

internal fun Context.shizukuState(): ShizukuState = runCatching {
    when {
        !Shizuku.pingBinder() -> if (packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) == null)
            ShizukuState.ABSENT else ShizukuState.STOPPED
        Shizuku.isPreV11() || Shizuku.getVersion() < 13 -> ShizukuState.OLD
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> ShizukuState.ALLOWED
        else -> ShizukuState.READY
    }
}.getOrDefault(ShizukuState.STOPPED)

/** One explicit tap, one fixed action. All callbacks run on main. */
internal class NavigationAccess(
    private val context: Context,
    private val action: Action,
    private val focused: () -> Boolean,
    private val safeToRun: () -> Boolean,
    private val completed: (failure: String?) -> Unit
) : ServiceConnection {
    enum class Action { SET_HOME, GRANT_NAVIGATION, REVOKE_NAVIGATION }

    companion object {
        private var nextCode = 3200
        private var current: NavigationAccess? = null
        val busy get() = current != null
    }

    private val main = Handler(Looper.getMainLooper())
    private val args = Shizuku.UserServiceArgs(ComponentName(context, NavigationGrantService::class.java))
        .tag("metro_nav_${Process.myUid()}").processNameSuffix("metro_nav").daemon(false).version(33)
    private var code = 0
    private var local = false
    private var bound = false
    private var executing = false
    private var closed = false
    private val timeout = Runnable {
        finish(if (local) tr("授权服务已断开，请重试。") else tr("请求超时，请确认 Shizuku 仍在运行后重试。"))
    }
    private val death = Shizuku.OnBinderDeadListener { finish(tr("Shizuku 连接已断开，请重新启动后再试。")) }
    private val result = Shizuku.OnRequestPermissionResultListener { request, answer ->
        if (request == code && current === this && !bound) {
            whenFocused {
                if (answer == PackageManager.PERMISSION_GRANTED) bind()
                else finish(tr("Shizuku 访问被拒绝。可以重试，或在 Shizuku 的「已授权的应用」中允许 Metro Launcher。"))
            }
        }
    }

    fun start() {
        if (busy || closed || (action != Action.SET_HOME && !context.compatibleOS)) return
        current = this
        code = ++nextCode
        main.postDelayed(timeout, 60_000)
        whenFocused { requestPermission() }
    }

    private fun requestPermission() {
        if (LocalBridge.available) {
            local = true
            bound = true
            main.removeCallbacks(timeout)
            main.postDelayed(timeout, 12_000)
            return execute(null)
        }
        runCatching {
            // Post callbacks so cleanup never changes SDK listener lists during iteration.
            Shizuku.addBinderDeadListener(death, main)
            Shizuku.addRequestPermissionResultListener(result, main)
            when {
                context.shizukuState() == ShizukuState.ALLOWED -> bind()
                Shizuku.shouldShowRequestPermissionRationale() -> finish(tr("请在 Shizuku 的「已授权的应用」中允许 Metro Launcher 后重试。"))
                else -> Shizuku.requestPermission(code)
            }
        }.onFailure { finish(tr("无法申请授权，请检查 Shizuku 是否正在运行。")) }
    }

    // The permission sheet can return its result before our dialog has regained focus.
    private fun whenFocused(until: Long = SystemClock.uptimeMillis() + 2000, block: () -> Unit) {
        if (current !== this || closed) return
        when {
            focused() -> block()
            SystemClock.uptimeMillis() >= until -> finish(tr("已离开设置，操作已取消。"))
            else -> main.postDelayed({ whenFocused(until, block) }, 75)
        }
    }

    private fun bind() {
        if (bound || current !== this) return
        if (!safeToRun()) return finish(tr("导航状态已改变，已取消操作。"))
        main.removeCallbacks(timeout)
        main.postDelayed(timeout, 12_000)
        runCatching {
            check(context.shizukuState() == ShizukuState.ALLOWED)
            bound = true
            Shizuku.bindUserService(args, this)
        }.onFailure { finish(tr("无法连接授权服务，请检查 Shizuku 版本和授权。")) }
    }

    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        whenFocused { execute(service) }
    }

    private fun execute(service: IBinder?) {
        if (current !== this || !bound || executing || closed) return
        if (!safeToRun()) return finish(tr("导航状态已改变，已取消操作。"))
        executing = true
        val request = code
        thread(name = "MetroNavigation") {
            val success = runCatching {
                val remote = if (local) LocalBridge.navigation() else INavigationGrant.Stub.asInterface(service)
                when (action) {
                    Action.SET_HOME -> remote.setDefaultHome()
                    Action.GRANT_NAVIGATION -> remote.setGranted(true)
                    Action.REVOKE_NAVIGATION -> remote.setGranted(false)
                }
            }.getOrDefault(false)
            main.post {
                if (current !== this || code != request) return@post
                executing = false
                if (closed) return@post finish(null)
                if (action == Action.SET_HOME) {
                    // Role and intent resolution can update on separate callbacks.
                    // A successful shell exit alone does not prove the switch.
                    return@post verifyHome()
                }
                val requested = action == Action.GRANT_NAVIGATION
                // Check Android's actual grant even if the service reported success.
                if (!success || context.hasNavGrant != requested) {
                    finish(if (local) tr("系统未确认权限变更。请检查开发者选项中的「USB 调试（安全设置）」。")
                        else tr("系统未确认权限变更。请检查开发者选项中的「USB 调试（安全设置）」及 Shizuku 授权。"))
                } else if (requested) whenFocused { finish(null) }
                else finish(null)
            }
        }
    }

    private fun verifyHome(attempt: Int = 0) {
        if (current !== this || closed) return
        if (attempt > 0 && context.homeStatus().selected) return finish(null)
        if (attempt >= 6) return finish(tr("系统未确认 Metro 为默认桌面。请检查系统的默认应用设置。"))
        main.postDelayed({ verifyHome(attempt + 1) }, 250)
    }

    override fun onServiceDisconnected(name: ComponentName) {
        if (bound && !executing) finish(tr("授权服务已断开，请重试。"))
    }

    fun close() {
        closed = true
        // Keep the single-operation lock while a submitted pm command finishes.
        if (!executing) finish(null)
    }

    private fun finish(failure: String?) {
        if (current !== this) return
        current = null
        main.removeCallbacksAndMessages(null)
        if (!local) {
            Shizuku.removeRequestPermissionResultListener(result)
            Shizuku.removeBinderDeadListener(death)
        }
        if (bound && !local) {
            bound = false
            // Shut down the remote process and clear the SDK's local connection cache.
            runCatching { Shizuku.unbindUserService(args, this, true) }
            runCatching { Shizuku.unbindUserService(args, this, false) }
        }
        executing = false
        if (!closed) completed(failure)
    }
}
