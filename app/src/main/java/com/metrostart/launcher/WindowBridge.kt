package com.metrostart.launcher

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors

/** One engine per workspace. All display operations run in order off the UI thread. */
internal class WindowBridge(context: Context, private val onFailure: (String?) -> Unit) : ServiceConnection {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "MetroWindows") }
    private val args = Shizuku.UserServiceArgs(ComponentName(context, WindowEngineService::class.java))
        .processNameSuffix("metro_windows").tag("windows_${Process.myUid()}_${SystemClock.elapsedRealtimeNanos()}")
        .daemon(false).version(1)
    private val death = Shizuku.OnBinderDeadListener { main.post { disconnected() } }
    private val engineDeath = IBinder.DeathRecipient { main.post { disconnected() } }
    private var local = false
    // Worker-only reference, including the interval before main processes the connection.
    private var localEngine: IWindowEngine? = null
    private var bound = false
    private var connected: (() -> Unit)? = null
    private var remote: IWindowEngine? = null
    @Volatile var closed = false
        private set

    fun start(ready: () -> Unit) {
        connected = ready
        main.postDelayed({ if (remote == null) disconnected() }, 12_000)
        if (LocalBridge.available) {
            local = true
            worker.execute {
                runCatching {
                    val engine = LocalBridge.openWindows()
                    localEngine = engine
                    main.post { accept(engine.asBinder()) }
                }.onFailure { main.post { disconnected() } }
            }
            return
        }
        runCatching {
            Shizuku.addBinderDeadListener(death, main)
            bound = true
            Shizuku.bindUserService(args, this)
        }.onFailure { disconnected() }
    }

    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
        main.post { accept(binder) }
    }

    private fun accept(binder: IBinder) {
        if (closed || remote != null) return
        remote = IWindowEngine.Stub.asInterface(binder)
        runCatching { binder.linkToDeath(engineDeath, 0) }.onFailure { return disconnected() }
        connected?.invoke()
        connected = null
    }

    override fun onServiceDisconnected(name: ComponentName) { main.post { disconnected() } }

    private fun disconnected() {
        if (closed) return
        shutdown()
        onFailure(when {
            !local -> tr("无法连接授权服务，请检查 Shizuku 版本和授权。")
            !MetroActivation.paired(app) -> null // Explicitly removed by the user.
            else -> tr("授权服务已断开，请重试。")
        })
    }

    fun enqueue(block: (IWindowEngine) -> Unit) {
        val engine = remote ?: return
        if (!closed) worker.execute {
            runCatching { block(engine) }.onFailure { main.post { disconnected() } }
        }
    }

    fun publish(block: () -> Unit) {
        main.post { if (!closed) block() }
    }

    /** Unbind after previously queued surface releases. A new session uses a separate tag. */
    fun shutdown(after: () -> Unit = {}) {
        if (closed) return
        closed = true
        connected = null
        if (!local) Shizuku.removeBinderDeadListener(death)
        main.removeCallbacksAndMessages(null)
        val engine = remote
        remote = null
        worker.execute {
            runCatching { engine?.asBinder()?.unlinkToDeath(engineDeath, 0) }
            runCatching { (localEngine ?: engine)?.destroy() }
            localEngine = null
            main.post {
                if (bound) {
                    runCatching { Shizuku.unbindUserService(args, this, true) }
                    runCatching { Shizuku.unbindUserService(args, this, false) }
                }
                after()
            }
        }
        worker.shutdown()
    }
}
