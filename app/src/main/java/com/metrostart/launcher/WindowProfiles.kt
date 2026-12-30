package com.metrostart.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import android.os.UserHandle
import android.os.UserManager

internal data class WindowTarget(val name: ComponentName, val owner: Int, val serial: Long?, val paired: Boolean) {
    val pkg get() = name.packageName
    val key get() = AppInstance.id(pkg, serial)
}

/** Only the authenticated window service resolves profile serials into user ids.
 * Never trust a user number, a label or the presence of the same package twice. */
internal class WindowProfiles(private val shell: Context, private val primary: Int) {
    private val pm = shell.packageManager
    private val users = checkNotNull(shell.getSystemService(UserManager::class.java))
    private data class Copy(val owner: Int, val serial: Long)

    private fun copies(): List<Copy> {
        // The shell can check the parent and user type even on Android versions
        // without LauncherApps.getLauncherUserInfo, and on filtered launchers.
        val rows = runCatching {
            UserManager::class.java.getMethod("getEnabledProfiles", Int::class.java)
                .invoke(users, primary) as List<*>
        }.getOrNull().orEmpty()
        val clones = rows.mapNotNull { row ->
            runCatching {
                val type = row?.javaClass ?: return@mapNotNull null
                val owner = type.getField("id").getInt(row)
                if (owner == primary) return@mapNotNull null
                val parent = type.getField("profileGroupId").getInt(row)
                val serial = type.getField("serialNumber").getInt(row).toLong()
                val kind = type.getField("userType").get(row) as? String
                if (WindowTaskPolicy.cloneProfile(primary, parent, owner, serial, kind))
                    Copy(owner, serial) else null
            }.getOrNull()
        }
        if (clones.isNotEmpty() || Build.VERSION.SDK_INT < 35) return clones
        return runCatching {
            val launcher = checkNotNull(shell.getSystemService(LauncherApps::class.java))
            launcher.profiles.mapNotNull { handle ->
                if (launcher.getLauncherUserInfo(handle)?.userType != UserManager.USER_TYPE_PROFILE_CLONE)
                    return@mapNotNull null
                val serial = users.getSerialNumberForUser(handle)
                val owner = UserHandle::class.java.getMethod("getIdentifier").invoke(handle) as Int
                if (serial >= 0 && owner != primary) Copy(owner, serial) else null
            }
        }.getOrDefault(emptyList())
    }

    @Suppress("UNCHECKED_CAST", "DEPRECATION")
    private fun entries(owner: Int, pkg: String? = null): List<ComponentName> {
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
        val list = if (owner == primary) pm.queryIntentActivities(query, 0) else runCatching {
            PackageManager::class.java.getMethod("queryIntentActivitiesAsUser",
                Intent::class.java, Int::class.java, Int::class.java).invoke(pm, query, 0, owner) as List<ResolveInfo>
        }.getOrDefault(emptyList())
        if (list.isEmpty() && owner != primary) {
            // A filtered PackageManager may expose only the public launcher catalog.
            return runCatching {
                val launcher = checkNotNull(shell.getSystemService(LauncherApps::class.java))
                val handle = UserHandle.getUserHandleForUid(owner * 100000)
                launcher.getActivityList(pkg, handle).filter {
                    it.user == handle && it.applicationInfo.uid / 100000 == owner &&
                        it.componentName.packageName !in blocked &&
                        it.componentName.className != "android.app.AppDetailsActivity" &&
                        launcher.isActivityEnabled(it.componentName, handle)
                }.map { it.componentName }
            }.getOrDefault(emptyList())
        }
        return list.mapNotNull { match ->
            val info = match.activityInfo ?: return@mapNotNull null
            if (!info.enabled || !info.exported || info.applicationInfo.uid / 100000 != owner ||
                info.name == "android.app.AppDetailsActivity" ||
                info.packageName in blocked || (!info.permission.isNullOrEmpty() &&
                    pm.checkPermission(info.permission, "com.metrostart.launcher") != PackageManager.PERMISSION_GRANTED))
                return@mapNotNull null
            ComponentName(info.packageName, info.name)
        }
    }

    fun recentInstances(tasks: List<Pair<Int, String>>): Array<String> {
        val clones by lazy { copies().associate { it.owner to it.serial } }
        return tasks.asSequence().mapNotNull { (owner, pkg) ->
            if (pkg in blocked) return@mapNotNull null
            if (owner == primary) pkg
            else clones[owner]?.let { AppInstance.id(pkg, it) }
        }.distinct().take(24).toList().toTypedArray()
    }

    fun catalog(): Array<String> {
        val profiles = copies()
        if (profiles.isEmpty()) return emptyArray()
        val personal = entries(primary).mapTo(hashSetOf()) { it.packageName }
        return profiles.flatMap { copy ->
            entries(copy.owner).filter { it.packageName in personal }
                .map { AppInstance.id(it.flattenToShortString(), copy.serial) }
        }.distinct().toTypedArray()
    }

    fun confirmed(owner: Int, pkg: String, serial: Long?): Boolean =
        copies().any { it.owner == owner && (serial == null || serial == it.serial) } &&
            entries(owner, pkg).any { it.packageName == pkg }

    fun resolve(value: String): WindowTarget? {
        val name = AppInstance.component(value)?.let(ComponentName::unflattenFromString) ?: return null
        val pkg = name.packageName
        if (pkg in blocked) return null
        val serial = AppInstance.serial(value)
        val profiles = copies()
        if (serial != null) {
            val copy = profiles.singleOrNull { it.serial == serial } ?: return null
            if (name !in entries(copy.owner, pkg) || entries(primary, pkg).none { it.packageName == pkg }) return null
            return WindowTarget(name, copy.owner, serial, true)
        }
        if (name !in entries(primary, pkg)) return null
        return WindowTarget(name, primary, null, profiles.any { name in entries(it.owner, pkg) })
    }

    private val blocked = setOf("com.metrostart.launcher", "com.android.shell", "com.android.systemui")
}
