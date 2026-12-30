package com.metrostart.launcher

import android.content.Context
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import java.util.UUID
import java.util.concurrent.Executors

/** Common feature gate. shizukuState() itself always describes the real backup service. */
internal fun Context.enhancedState() =
    if (LocalBridge.available) ShizukuState.ALLOWED else shizukuState()

/** Transitions happen on main. Serialize discovery, private key changes and launch on one worker. */
internal object MetroActivation {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private fun prefs(c: Context) = c.getSharedPreferences("local.activation", Context.MODE_PRIVATE)
    private var state = ActivationState.IDLE
    val connected get() = LocalBridge.available
    val status get() = when {
        connected -> ActivationState.CONNECTED
        state == ActivationState.CONNECTED -> ActivationState.IDLE
        else -> state
    }
    @Volatile private var generation = 0
    private var nextAuto = 0L
    private var automatic = false
    private var monitor: ReconnectMonitor? = null
    private var forgetting = false

    fun paired(context: Context) = Build.VERSION.SDK_INT >= 30 && !forgetting && WirelessAdb.paired(context)
    fun auto(context: Context) = prefs(context).getBoolean("auto", true)
    fun setAuto(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("auto", value).apply()
        if (value) resume(context, true)
        else {
            unwatch()
            if (automatic && !connected) cancel(context)
        }
    }

    fun beginPairing(context: Context) {
        if (Build.VERSION.SDK_INT < 30 || paired(context) || connected || forgetting) return
        val app = context.applicationContext
        cancel(app)
        val action = "com.metrostart.launcher.REPLY." + UUID.randomUUID()
        if (!PairingNotice.show(app, action)) return
        state = ActivationState.WAITING
        // A killed launcher can still accept this particular notification once. No code is stored.
        prefs(app).edit().putString("reply", action)
            .putLong("until", SystemClock.elapsedRealtime() + ActivationPolicy.REPLY_TTL).apply()
        val id = generation
        main.postDelayed({
            if (generation == id && state == ActivationState.WAITING) {
                cancel(app)
                state = ActivationState.EXPIRED
            }
        }, ActivationPolicy.REPLY_TTL)
    }

    fun reply(context: Context, action: String, code: String, finish: () -> Unit) {
        val app = context.applicationContext
        val p = prefs(app)
        val remaining = p.getLong("until", 0) - SystemClock.elapsedRealtime()
        if (p.getString("reply", null) != action || remaining !in 1..ActivationPolicy.REPLY_TTL ||
            paired(app) || connected || forgetting) return finish()
        clearReply(app)
        if (!ActivationPolicy.validCode(code)) {
            state = ActivationState.PAIR_FAILED
            PairingNotice.show(app, message = tr("配对未完成，请返回 Metro 重试。"))
            return finish()
        }
        val done = deadline(finish)
        run(app, code, null, notify = true, done = done)
    }

    private fun deadline(finish: () -> Unit): () -> Unit {
        val timer = Runnable { finish() }
        main.postDelayed(timer, 8_500)
        return {
            if (main.hasCallbacks(timer)) {
                main.removeCallbacks(timer)
                timer.run()
            }
        }
    }

    private fun clearReply(context: Context) {
        prefs(context).edit().remove("reply").remove("until").apply()
    }

    fun pair(context: Context, code: String, port: Int? = null) {
        if (!ActivationPolicy.validCode(code) || paired(context)) return
        clearReply(context)
        PairingNotice.hide(context)
        run(context.applicationContext, code, port)
    }

    fun reconnect(context: Context, port: Int? = null) {
        if (paired(context)) run(context.applicationContext, null, port)
    }

    fun cancel(context: Context) {
        ++generation
        monitor?.clearPending()
        if (!connected || state == ActivationState.CONNECTING) LocalBridge.stop()
        automatic = false
        state = ActivationState.IDLE
        nextAuto = SystemClock.elapsedRealtime() + 60_000
        clearReply(context)
        PairingNotice.hide(context)
    }

    private const val HOME_RETURN = "oppo.homeReturn"
    fun homeReturn(context: Context) = prefs(context).getBoolean(HOME_RETURN, false)

    fun setHomeReturn(context: Context, enabled: Boolean, done: (Boolean) -> Unit) {
        val app = context.applicationContext
        worker.execute {
            val ok = LocalBridge.setOppoHomeReturn(enabled)
            if (ok) prefs(app).edit().putBoolean(HOME_RETURN, enabled).apply()
            main.post { done(ok) }
        }
    }

    fun forget(context: Context) {
        val app = context.applicationContext
        unwatch()
        cancel(app)
        LocalBridge.stop()
        prefs(app).edit().remove(HOME_RETURN).apply()
        forgetting = true
        worker.execute {
            val removed = runCatching { WirelessAdb.forget(app) }.isSuccess
            main.post {
                forgetting = false
                if (!removed) state = ActivationState.FAILED
            }
        }
    }

    private fun run(app: Context, code: String?, port: Int?, notify: Boolean = false,
                    background: Boolean = false, done: () -> Unit = {}) {
        if (Build.VERSION.SDK_INT < 30 || connected || forgetting ||
            state == ActivationState.PAIRING || state == ActivationState.CONNECTING) return done()
        val id = ++generation
        automatic = background
        state = if (code != null) ActivationState.PAIRING else ActivationState.CONNECTING
        if (notify) PairingNotice.show(app, message = tr("正在配对…"))
        worker.execute {
            val active = { id == generation }
            var failure = if (code == null) ActivationState.NEED_DEBUGGING else ActivationState.PAIR_FAILED
            val result = try {
                if (code != null) {
                    val pairing = port ?: checkNotNull(debugPort(app, ActivationPolicy.PAIR, active))
                    WirelessAdb.pair(app, pairing, code, active)
                    main.post { if (active()) state = ActivationState.CONNECTING }
                    failure = ActivationState.NEED_DEBUGGING
                }
                check(active())
                val connection = if (code != null || port == null)
                    checkNotNull(debugPort(app, ActivationPolicy.CONNECT, active)) else port
                failure = ActivationState.FAILED
                WirelessAdb.activate(app, connection, active)
                if (active() && homeReturn(app) && app.deviceFamily == DeviceFamily.OPPO) {
                    LocalBridge.setOppoHomeReturn(true)
                }
                ActivationState.CONNECTED
            } catch (_: Exception) {
                failure
            }
            if (!active() || result != ActivationState.CONNECTED) LocalBridge.stop()
            main.post {
                if (active()) {
                    state = result
                    automatic = false
                    if (paired(app) && auto(app)) watch(app)
                    if (notify) PairingNotice.show(app, message = when {
                        connected -> tr("增强服务已连接")
                        paired(app) -> tr("已配对，请返回 Metro 检查连接端口。")
                        else -> tr("配对未完成，请返回 Metro 重试。")
                    })
                }
                done()
            }
        }
    }

    // Listen only in the lifetime of the launcher. No permanent ADB session, alarm or foreground service.
    private class ReconnectMonitor(private val app: Context) {
        private val networks = app.getSystemService(ConnectivityManager::class.java)
        private val retry = Runnable { if (monitor === this) resume(app, true) }
        private val network = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { schedule() }
        }
        private val observer = object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean) { schedule() }
        }
        private var nextDeathRetry = 0L

        init {
            runCatching { networks?.registerDefaultNetworkCallback(network, main) }
            runCatching {
                app.contentResolver.registerContentObserver(Settings.Global.getUriFor("adb_wifi_enabled"),
                    false, observer)
            }
        }

        private fun schedule() {
            clearPending()
            main.postDelayed(retry, 1_500)
        }

        fun lost() {
            // A ROM may stop every shell process immediately. Never spin in a restart loop.
            if (SystemClock.elapsedRealtime() < nextDeathRetry) return
            nextDeathRetry = SystemClock.elapsedRealtime() + 60_000
            schedule()
        }

        fun clearPending() = main.removeCallbacks(retry)
        fun close() {
            clearPending()
            runCatching { networks?.unregisterNetworkCallback(network) }
            runCatching { app.contentResolver.unregisterContentObserver(observer) }
        }
    }

    private fun watch(app: Context) {
        if (monitor == null) monitor = ReconnectMonitor(app)
    }

    private fun unwatch() {
        monitor?.close()
        monitor = null
    }

    fun disconnected() {
        main.post { monitor?.lost() }
    }

    fun resume(context: Context, changed: Boolean = false) {
        if (Build.VERSION.SDK_INT < 30 || !auto(context) || !paired(context)) return
        val app = context.applicationContext
        watch(app)
        val now = SystemClock.elapsedRealtime()
        if ((!changed && now < nextAuto) ||
            !ActivationPolicy.canResume(state, auto(app), paired(app), connected)) return
        nextAuto = now + 60_000
        run(app, null, null, background = true)
    }

    fun boot(context: Context, finish: () -> Unit) {
        val app = context.applicationContext
        if (Build.VERSION.SDK_INT < 30 || !ActivationPolicy.canResume(state, auto(app), paired(app), connected))
            return finish()
        watch(app)
        nextAuto = SystemClock.elapsedRealtime() + 60_000
        run(app, null, null, background = true, done = deadline(finish))
        val id = generation
        // Some ROMs publish the new mDNS port several seconds after unlocking.
        main.postDelayed({ if (id == generation) resume(app, true) }, 15_000)
    }
}
