package com.metrostart.launcher

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Display
import java.io.File
import java.util.concurrent.TimeUnit

/** Used by both window services. Android 12 replaced stacks with root tasks. */
internal class WindowEngineTasks(private val user: Int, private val shell: Context) {
    private val legacy = Build.VERSION.SDK_INT < 31
    private val api = Class.forName("android.app.IActivityTaskManager")
    private val manager = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)
    private val currentUser = ActivityManager::class.java.getMethod("getCurrentUser")
    private val read = if (legacy) api.getMethod("getAllStackInfos")
        else api.getMethod("getAllRootTaskInfosOnDisplay", Int::class.java)

    fun current(): Boolean = currentUser.invoke(null) == user
    val profiles = WindowProfiles(shell, user)

    private data class Task(val id: Int, val owner: Int, val top: ComponentName, val base: String?,
                            val token: Any?, val visible: Boolean) {
        fun identity() = WindowTaskPolicy.Identity(id, owner, top.packageName, token, base)
    }
    private val known = mutableMapOf<Int, Task>()

    // Use the same task snapshot as restore, restricted to the phone. Never
    // include intents, document names or content. The UI intersects with its catalog.
    fun recentApps(): Array<String> {
        val list = if (legacy) read.invoke(manager) else read.invoke(manager, Display.DEFAULT_DISPLAY)
        return profiles.recentInstances((list as List<*>).mapNotNull { item ->
            val type = item?.javaClass ?: return@mapNotNull null
            if (type.getField("displayId").getInt(item) != Display.DEFAULT_DISPLAY) return@mapNotNull null
            val base = type.getField(if (legacy) "topActivity" else "baseActivity").get(item) as? ComponentName
                ?: return@mapNotNull null
            type.getField("userId").getInt(item) to base.packageName
        })
    }

    @Suppress("DEPRECATION")
    private fun systemActivity(name: ComponentName): Boolean = runCatching {
        val info = shell.packageManager.getApplicationInfo(name.packageName, 0)
        info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
    }.getOrDefault(false)

    private fun tasks(display: Int, app: WindowTarget, returning: List<Task> = emptyList(),
                      workspaceId: Int? = null): List<Task> {
        val list = if (legacy) read.invoke(manager) else read.invoke(manager, display)
        return (list as List<*>).mapNotNull { item ->
            val type = item?.javaClass ?: return@mapNotNull null
            if (type.getField("displayId").getInt(item) != display) return@mapNotNull null
            val top = type.getField("topActivity").get(item) as? ComponentName ?: return@mapNotNull null
            val owner = type.getField("userId").getInt(item)
            val id = type.getField(if (legacy) "stackId" else "taskId").getInt(item)
            val token = if (legacy) null else type.getField("token").get(item)
            if (display == Display.DEFAULT_DISPLAY) {
                // Only the visible workspace and exact previously owned tasks
                // are relevant. Never address the default display for input.
                if (id == workspaceId && owner == user && top == ComponentName(METRO_PACKAGE,
                        SplitActivity::class.java.name) && type.getField("visible").getBoolean(item))
                    return@mapNotNull Task(id, owner, top, null, token, true)
                val match = returning.firstOrNull { it.id == id } ?: return@mapNotNull null
                if (workspaceId != null) {
                    val base = type.getField("baseActivity").get(item) as? ComponentName
                    return@mapNotNull Task(id, owner, top, base?.packageName, token,
                        type.getField("visible").getBoolean(item))
                }
                return@mapNotNull match.takeIf {
                    token != null && it.token == token && it.owner == owner && it.top == top
                }
            }
            val visible = type.getField("visible").getBoolean(item)
            if (app.serial != null && app.owner != owner &&
                !WindowTaskPolicy.pendingSelection(user, owner, display, top.packageName, top.className,
                    visible) { systemActivity(top) }) return@mapNotNull null
            if (!WindowTaskPolicy.acceptsUser(user, owner, display, top.packageName, app.pkg) {
                    profiles.confirmed(owner, top.packageName, app.serial)
                }) return@mapNotNull null
            val base = if (legacy) null else (type.getField("baseActivity").get(item) as? ComponentName)?.packageName
            Task(id, owner, top, base, token, visible)
        }
    }

    // am start can report success even when a vendor has redirected the app to display 0.
    fun launched(display: Int, app: WindowTarget, started: Boolean, waitMs: Long = if (started) 2000L else 500L): Boolean {
        // Waiting for the requested package behind a chooser deadlocks touch:
        // WindowCanvas cannot forward the user's selection until open returns.
        val until = SystemClock.uptimeMillis() + waitMs
        do {
            if (!current()) return false
            if (tasks(display, app).any { task ->
                    WindowTaskPolicy.launched(app.pkg, task.top.packageName, task.base,
                        task.top.className, task.visible, started) { systemActivity(task.top) }
                }) return true
            SystemClock.sleep(50)
        } while (SystemClock.uptimeMillis() < until)
        return false
    }

    fun needsSelection(display: Int, app: WindowTarget) = current() && tasks(display, app).any {
        it.visible && it.top.packageName != app.pkg &&
            WindowTaskPolicy.pickerName(it.top.packageName, it.top.className) && systemActivity(it.top)
    }

    // A resolver may have launched the verified clone instead of the primary
    // user. Use the actual task's owner. Never control a chooser or external link.
    fun playbackTask(display: Int, app: WindowTarget) = tasks(display, app).firstOrNull()?.takeIf {
        it.top.packageName == app.pkg && (it.base == null || it.base == app.pkg)
    }?.identity()

    fun isEmpty(display: Int, app: WindowTarget): Boolean {
        if (!current()) return false
        val list = tasks(display, app)
        if (list.isNotEmpty()) {
            val own = list.singleOrNull()?.takeIf {
                it.token != null && it.owner == app.owner && it.top.packageName == app.pkg && it.base == app.pkg
            }
            if (own != null) known[display] = own else known.remove(display)
        }
        return list.isEmpty()
    }

    // A notification or Recents may have moved this exact task to the phone.
    // Reparent it without issuing a new MAIN intent or creating a new display.
    fun restore(display: Int, app: WindowTarget, workspaceId: Int): Boolean {
        val previous = known[display] ?: return false
        if (legacy || display <= 0 || workspaceId <= 0 || !current() || tasks(display, app).isNotEmpty()) return false
        if (app.serial != null && !profiles.confirmed(app.owner, app.pkg, app.serial)) return false
        val phone = tasks(Display.DEFAULT_DISPLAY, app, listOf(previous), workspaceId)
        val candidate = phone.singleOrNull { it.id == previous.id } ?: return false
        if (!WindowTaskPolicy.canRestore(previous.identity(), candidate.identity(), candidate.visible,
                phone.any { it.id == workspaceId && it.visible })) return false
        // Use the system's display command, whose implementation follows the
        // platform task-manager ABI. Both arguments are verified system IDs.
        val process = ProcessBuilder("/system/bin/cmd", "activity", "display", "move-stack",
            candidate.id.toString(), display.toString())
            .redirectErrorStream(true).redirectOutput(File("/dev/null")).start()
        try {
            if (!process.waitFor(600, TimeUnit.MILLISECONDS)) return false
        } finally {
            if (process.isAlive) process.destroyForcibly()
            process.outputStream.close()
        }
        return tasks(display, app).any { it.token == previous.token && it.owner == previous.owner }
    }

    fun focus(display: Int, app: WindowTarget): Boolean {
        if (!current()) return false
        val target = tasks(display, app).firstOrNull { it.visible } ?: return false
        // Touch also requests focus. Some OEMs omit the explicit focus method.
        runCatching {
            api.getMethod(if (legacy) "setFocusedStack" else "setFocusedRootTask", Int::class.java)
                .invoke(manager, target.id)
        }
        return true
    }

    private class TaskOrder {
        private val transaction = Class.forName("android.window.WindowContainerTransaction")
        private val token = Class.forName("android.window.WindowContainerToken")
        private val organizer = Class.forName("android.window.WindowOrganizer")
        private val controller = organizer.getConstructor().newInstance()
        private val apply = organizer.getMethod("applyTransaction", transaction)
        private val reorder = transaction.getMethod("reorder", token, Boolean::class.java)
        private val visibility by lazy { transaction.getMethod("setHidden", token, Boolean::class.java) }

        fun send(back: List<Task>, closing: Task? = null, hidden: Boolean = false) {
            val batch = transaction.getConstructor().newInstance()
            if (closing != null) visibility.invoke(batch, closing.token, hidden)
            for (task in back) reorder.invoke(batch, task.token, false)
            apply.invoke(controller, batch)
        }
    }

    /** Public displays give tasks back to Android on release. Address only
     * the exact tokens we owned before removal, never a recycled task id. */
    fun release(display: Int, app: WindowTarget, parked: Boolean, floating: Boolean, remove: () -> Unit) {
        known.remove(display)
        val owned = if (legacy) emptyList() else runCatching {
            tasks(display, app).filter { it.token != null }
        }.getOrDefault(emptyList())
        val order = if (owned.isEmpty()) null else runCatching { TaskOrder() }.getOrNull()
        if (order == null) return remove()

        // Android briefly brings a returned task to the front, even when
        // its display was asleep. Suppress that frame only for the single
        // app we just closed. Restore normal visibility and put the original
        // task at the back in one transaction, preserving its history.
        val candidate = owned.singleOrNull()?.takeIf {
            floating && parked && it.owner == app.owner && it.top.packageName == app.pkg && it.base == app.pkg
        }
        var closing: Task? = null
        var returned = emptyList<Task>()
        try {
            if (candidate != null && runCatching { order.send(emptyList(), candidate, hidden = true) }.isSuccess)
                closing = candidate
            remove()
            runCatching {
                val until = SystemClock.uptimeMillis() + if (parked) 650L else 180L
                do {
                    returned = tasks(Display.DEFAULT_DISPLAY, app, owned)
                    if (returned.isNotEmpty()) break
                    SystemClock.sleep(20L)
                } while (SystemClock.uptimeMillis() < until)
            }
        } finally {
            if (returned.isNotEmpty() || closing != null) {
                runCatching { order.send(returned, closing) }.onFailure {
                    // A failed reorder must not leave a task suppressed.
                    if (closing != null) runCatching { order.send(emptyList(), closing) }
                        .onFailure { error -> Log.w("MetroWindows", "Task visibility restore failed", error) }
                }
            }
        }
    }
}
