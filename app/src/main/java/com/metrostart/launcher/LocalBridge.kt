package com.metrostart.launcher

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import java.util.UUID

internal const val METRO_PACKAGE = "com.metrostart.launcher"
internal const val BRIDGE_AUTHORITY = "$METRO_PACKAGE.local"
internal const val SHELL_UID = 2000

/** One outstanding launch per launcher process. Its short-lived ticket is held in memory. */
internal object LocalBridge {
    private var ticket: String? = null
    private var expires = 0L
    @Volatile private var service: ILocalBridge? = null
    @Volatile private var returningHome: ILocalBridge? = null
    val homeReturnActive get() = available && returningHome === service
    val available get() = service?.asBinder()?.isBinderAlive == true

    @Synchronized fun startCommand(context: Context): String {
        val app = context.applicationInfo
        check(!available && Build.VERSION.SDK_INT >= 30)
        require(app.packageName == METRO_PACKAGE && app.uid == Process.myUid())
        val path = app.sourceDir
        require(path.startsWith('/') && path.endsWith(".apk") && '\'' !in path && '\n' !in path)
        val token = UUID.randomUUID().toString()
        ticket = token
        expires = SystemClock.elapsedRealtime() + 20_000
        // An ADB shell closes immediately after launch. Don't inherit its stdio or hangup.
        return "trap '' HUP; CLASSPATH='$path' METRO_TICKET='$token' " +
            "/system/bin/app_process /system/bin --nice-name=metro.local " +
            "$METRO_PACKAGE.LocalBridgeServer ${app.uid} </dev/null >/dev/null 2>&1 &"
    }

    @Synchronized fun attach(token: String, binder: IBinder): Bundle? {
        if (ticket != token || SystemClock.elapsedRealtime() >= expires || available) return null
        ticket = null
        val bridge = ILocalBridge.Stub.asInterface(binder)
        binder.linkToDeath({
            synchronized(this) {
                if (service === bridge) {
                    returningHome = null
                    service = null
                    MetroActivation.disconnected()
                }
            }
        }, 0)
        service = bridge
        // The server holds this binder until the app exits, including package replacement.
        return Bundle().apply { putBinder("client", Binder()) }
    }

    fun openWindows(): IWindowEngine = checkNotNull(service).openWindows()
    fun setOppoHomeReturn(enabled: Boolean): Boolean = runCatching {
        val current = service ?: return !enabled
        val changed = current.setOppoHomeReturn(enabled)
        if (changed) returningHome = if (enabled) current else null
        changed
    }.getOrDefault(false)
    fun navigation(): INavigationGrant = checkNotNull(service).navigation()

    @Synchronized fun stop() {
        ticket = null
        val current = service
        returningHome = null
        service = null
        runCatching { current?.stop() }
    }
}

/** Protected in the manifest as well. Never return a privileged binder to a caller. */
class LocalBridgeProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (Binder.getCallingUid() != SHELL_UID || method != "attach" || extras == null) return null
        return LocalBridge.attach(extras.getString("ticket") ?: return null,
            extras.getBinder("bridge") ?: return null)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?,
        selectionArgs: Array<out String>?) = 0
}
