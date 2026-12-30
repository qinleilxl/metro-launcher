package com.metrostart.launcher

import android.app.ActivityManager
import android.content.AttributionSource
import android.content.Context
import android.content.pm.ProviderInfo
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.system.Os
import android.util.Log
import kotlin.system.exitProcess

/** Entry point in the installed APK, started only by the authorized local shell. */
internal object LocalBridgeServer {
    // Keep the proxy reachable so its death recipient survives garbage collection.
    private lateinit var client: IBinder

    @JvmStatic @Suppress("DEPRECATION")
    fun main(args: Array<String>) {
        try {
            check(Process.myUid() == SHELL_UID && Build.VERSION.SDK_INT >= 30)
            val owner = args.single().toInt()
            val ticket = checkNotNull(Os.getenv("METRO_TICKET"))
            Os.unsetenv("METRO_TICKET")
            if (Looper.getMainLooper() == null) Looper.prepareMainLooper()
            val thread = Class.forName("android.app.ActivityThread")
            val system = thread.getMethod("getSystemContext").invoke(thread.getMethod("systemMain").invoke(null))
            val context = Context::class.java.getMethod("createPackageContextAsUser",
                String::class.java, Integer.TYPE, UserHandle::class.java)
                .invoke(system, METRO_PACKAGE, 0, UserHandle.getUserHandleForUid(owner)) as Context
            check(context.applicationInfo.uid == owner && context.packageName == METRO_PACKAGE)
            check(context.applicationInfo.sourceDir == Os.getenv("CLASSPATH"))
            val server = Server(context)
            client = attach(context, Bundle().apply {
                putString("ticket", ticket)
                putBinder("bridge", server)
            }) ?: error("Local launch was cancelled or expired")
            client.linkToDeath({ server.shutdown() }, 0)
            Looper.loop()
        } catch (failure: Throwable) {
            Log.w("MetroLocal", "Local service unavailable", failure)
        }
        exitProcess(1)
    }

    // A shell process has no Android application token. Acquire the provider as an
    // external caller for this single exchange, releasing even a rejected connection.
    private fun attach(context: Context, request: Bundle): IBinder? {
        val user = context.applicationInfo.uid / 100000
        val manager = ActivityManager::class.java.getMethod("getService").invoke(null)
        val api = Class.forName("android.app.IActivityManager")
        val token = Binder()
        val holder = api.getMethod("getContentProviderExternal", String::class.java,
            Integer.TYPE, IBinder::class.java, String::class.java)
            .invoke(manager, BRIDGE_AUTHORITY, user, token, "Metro") ?: return null
        try {
            val info = holder.javaClass.getField("info").get(holder) as ProviderInfo
            check(info.packageName == METRO_PACKAGE && info.applicationInfo.uid == context.applicationInfo.uid)
            check(info.name == LocalBridgeProvider::class.java.name)
            val provider = holder.javaClass.getField("provider").get(holder)
            val type = Class.forName("android.content.IContentProvider")
            val string = String::class.java
            val reply = if (Build.VERSION.SDK_INT >= 31) {
                val caller = AttributionSource.Builder(SHELL_UID).setPackageName("com.android.shell").build()
                type.getMethod("call", AttributionSource::class.java, string, string, string, Bundle::class.java)
                    .invoke(provider, caller, BRIDGE_AUTHORITY, "attach", null, request)
            } else {
                type.getMethod("call", string, string, string, string, string, Bundle::class.java)
                    .invoke(provider, "com.android.shell", null, BRIDGE_AUTHORITY, "attach", null, request)
            }
            return (reply as? Bundle)?.getBinder("client")
        } finally {
            api.getMethod("removeContentProviderExternalAsUser", String::class.java, IBinder::class.java,
                Integer.TYPE).invoke(manager, BRIDGE_AUTHORITY, token, user)
        }
    }

    private class Server(private val context: Context) : ILocalBridge.Stub() {
        private val owner = context.applicationInfo.uid
        private val active = mutableSetOf<WindowEngineService>()
        private var stopping = false
        private var homeReturn: OppoHomeReturn? = null

        override fun setOppoHomeReturn(enabled: Boolean): Boolean = synchronized(active) {
            check(getCallingUid() == owner && !stopping)
            val identity = Binder.clearCallingIdentity()
            try {
                if (enabled && homeReturn == null) {
                    homeReturn = OppoHomeReturn(context).also { it.start() }
                } else if (!enabled) {
                    homeReturn?.stop()
                    homeReturn = null
                }
                true
            } catch (failure: Exception) {
                Log.w("MetroHome", "Cannot change home return", failure)
                false
            } finally {
                Binder.restoreCallingIdentity(identity)
            }
        }

        override fun openWindows(): IWindowEngine = synchronized(active) {
            check(getCallingUid() == owner && !stopping)
            WindowEngineService(context) { synchronized(active) { active.remove(it) } }
                .also { active.add(it) }
        }

        override fun navigation(): INavigationGrant = synchronized(active) {
            check(getCallingUid() == owner && !stopping)
            NavigationGrantService(context, shared = true)
        }

        override fun stop() {
            if (getCallingUid() == owner) shutdown()
        }

        fun shutdown() {
            val sessions = synchronized(active) {
                if (stopping) return
                stopping = true
                active.toList()
            }
            sessions.forEach { runCatching { it.destroy() } }
            exitProcess(0)
        }
    }
}
