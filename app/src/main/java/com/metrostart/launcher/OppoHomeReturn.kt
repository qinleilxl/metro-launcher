package com.metrostart.launcher

import android.app.ActivityManager
import android.app.KeyguardManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.*
import android.util.Log
import java.io.File

/** ColorOS can dispatch HOME to its own Launcher even while Metro holds the HOME role.
 * Runs only inside the paired local bridge. No touch interception or polling. */
internal class OppoHomeReturn(private val context: Context) {
    private val user = context.applicationInfo.uid / 100000
    private val main = Handler(Looper.getMainLooper())
    private val currentUser = ActivityManager::class.java.getMethod("getCurrentUser")
    private val roles = context.getSystemService(RoleManager::class.java)
    private val holders = RoleManager::class.java.getMethod("getRoleHoldersAsUser",
        String::class.java, UserHandle::class.java)
    private val api = Class.forName("android.app.IActivityTaskManager")
    private val manager = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)
    private val focused = api.getMethod("getFocusedRootTaskInfo")
    private val info = focused.returnType
    private val activityType = info.getMethod("getActivityType")
    private val display = info.getField("displayId")
    private val visible = info.getField("visible")
    private val owner = info.getField("userId")
    private val top = info.getField("topActivity")
    private val launcher = ComponentName("com.android.launcher", "com.android.launcher.Launcher")
    private val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        .setClassName(METRO_PACKAGE, "$METRO_PACKAGE.HomeActivity")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    private val launch = runCatching {
        api.getMethod("startActivityAsUser", Class.forName("android.app.IApplicationThread"),
            String::class.java, String::class.java, Intent::class.java, String::class.java,
            IBinder::class.java, String::class.java, Integer.TYPE, Integer.TYPE,
            Class.forName("android.app.ProfilerInfo"), Bundle::class.java, Integer.TYPE)
    }.getOrNull()
    private val gate = HomeReturnGate()
    @Volatile private var enabled = false

    private fun holdsHome() = currentUser.invoke(null) == user &&
        holders.invoke(roles, RoleManager.ROLE_HOME, UserHandle.getUserHandleForUid(context.applicationInfo.uid)) ==
        listOf(METRO_PACKAGE)

    private fun stockHome(): Boolean {
        val task = focused.invoke(manager) ?: return false
        return top.get(task) == launcher && display.getInt(task) == 0 && owner.getInt(task) == user &&
            visible.getBoolean(task) && activityType.invoke(task) == 2 // ACTIVITY_TYPE_HOME, never Recents.
    }

    private val checkFront = Runnable {
        if (!enabled) return@Runnable
        runCatching {
            if (!gate.arrived(stockHome(), SystemClock.elapsedRealtime())) return@runCatching
            if (!context.getSystemService(PowerManager::class.java).isInteractive ||
                context.getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
                !holdsHome() || !enabled || !stockHome()) return@runCatching
            // The role alone cannot resolve an implicit HOME on this ROM. Target only our own activity.
            if (launch != null) {
                val result = launch.invoke(manager, null, "com.android.shell", null, home, null, null, null,
                    -1, 0, null, null, user) as Int
                if (result < 0) Log.w("MetroHome", "Home return declined: $result")
                return@runCatching
            }
            // On systems with a different method signature, use the system's own activity command.
            ProcessBuilder("/system/bin/cmd", "activity", "start-activity", "--user", user.toString(),
                "-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME",
                "-f", "0x10010000", "-n", "$METRO_PACKAGE/.HomeActivity")
                .redirectErrorStream(true).redirectOutput(File("/dev/null")).start().outputStream.close()
        }.onFailure { Log.w("MetroHome", "Home return unavailable", it) }
    }

    // Use the device's AIDL transaction numbers. Notifications are just a wake-up signal.
    // Do not unpack the task parcels, which could include data from another app.
    private val listenerType = Class.forName("android.app.ITaskStackListener")
    private val stub = Class.forName("android.app.ITaskStackListener\$Stub")
    private val events = listOf("onTaskMovedToFront", "onTaskFocusChanged", "onTaskStackChanged")
        .mapNotNull { name -> runCatching {
            stub.getDeclaredField("TRANSACTION_$name").apply { isAccessible = true }.getInt(null)
        }.getOrNull() }
    private val listener = stub.getMethod("asInterface", IBinder::class.java).invoke(null, object : Binder() {
        init { attachInterface(null, listenerType.name) }
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code !in FIRST_CALL_TRANSACTION..LAST_CALL_TRANSACTION)
                return super.onTransact(code, data, reply, flags)
            if (enabled && getCallingUid() == Process.SYSTEM_UID && code in events) {
                if (!main.hasCallbacks(checkFront)) main.post(checkFront)
            }
            return true
        }
    })

    fun start() {
        check(Build.VERSION.SDK_INT >= 31 && context.deviceFamily == DeviceFamily.OPPO &&
            events.isNotEmpty() && holdsHome())
        api.getMethod("registerTaskStackListener", listenerType).invoke(manager, listener)
        enabled = true
    }

    fun stop() {
        enabled = false
        main.removeCallbacks(checkFront)
        api.getMethod("unregisterTaskStackListener", listenerType).invoke(manager, listener)
    }
}
