package com.metrostart.launcher

import com.metrostart.launcher.WindowTaskPolicy.Check
import com.metrostart.launcher.WindowTaskPolicy.Missing
import com.metrostart.launcher.WindowTaskPolicy.Startup

fun main() {
    // An updated app can see an empty old root first, then the tile intent,
    // then a ready service. Only the last step may open a workspace.
    check(WindowTaskPolicy.startup(false, true, 0) == Startup.WAIT)
    check(WindowTaskPolicy.acceptLaunch(null, "tile", history = false, hasTarget = false))
    check(WindowTaskPolicy.acceptLaunch(null, "tile", history = true, hasTarget = false))
    check(WindowTaskPolicy.acceptLaunch("tile", "tile", history = true, hasTarget = false))
    check(WindowTaskPolicy.startup(true, false, 1) == Startup.WAIT)
    check(WindowTaskPolicy.startup(true, true, 2) == Startup.OPEN)
    check(WindowTaskPolicy.startup(true, true, 0) == Startup.OPEN)
    check(WindowTaskPolicy.startup(false, true, 5) == Startup.MISSING_REQUEST)
    check(WindowTaskPolicy.startup(true, false, 5) == Startup.UNAVAILABLE)
    check(!WindowTaskPolicy.acceptLaunch("old", null, history = false, hasTarget = true))
    check(!WindowTaskPolicy.acceptLaunch("old", "old", history = false, hasTarget = true))
    check(!WindowTaskPolicy.acceptLaunch("old", "other", history = true, hasTarget = true))
    check(WindowTaskPolicy.acceptLaunch("old", "other", history = false, hasTarget = true))

    // A missing task during a preview-to-main exchange gets exactly one
    // direct launch. A failed preview remains selectable and a Back still exits.
    check(Check.LAYOUT.missing(stage = true, rail = false) == Missing.REOPEN)
    check(Check.RETRY.missing(stage = true, rail = false) == Missing.KEEP)
    for (reason in listOf(Check.LAYOUT, Check.CONTENT)) {
        check(reason.missing(stage = true, rail = true) == Missing.REOPEN)
    }
    for (reason in listOf(Check.LAYOUT, Check.RETRY, Check.CONTENT)) {
        check(reason.missing(stage = false, rail = false) == Missing.CLOSE)
    }
    check(Check.CONTENT.onLayoutChange(Check.LAYOUT) == Check.LAYOUT)
    check(Check.LAYOUT.onLayoutChange(Check.RESTORE) == Check.RESTORE)
    check(Check.RESTORE.onLayoutChange(Check.LAYOUT) == Check.RESTORE)
    val backoff = (0..12).mapNotNull(WindowTaskPolicy::restoreDelay)
    check(backoff.size == 12 && backoff.sum() == 2480L && backoff == backoff.sorted())
    check(WindowTaskPolicy.restoreDelay(12) == null)
    // Switching slots or going to Recents during a retry must not reset its budget.
    var retry = Check.RETRY
    var back = Check.BACK
    for (change in listOf(Check.LAYOUT, Check.RESTORE, Check.LAYOUT)) {
        retry = retry.onLayoutChange(change)
        back = back.onLayoutChange(change)
        for (rail in listOf(true, false)) {
            check(retry.missing(stage = true, rail = rail) == Missing.KEEP)
            check(back.missing(stage = true, rail = rail) == Missing.CLOSE)
        }
    }
    for (rail in listOf(false, true)) {
        check(Check.BACK.missing(stage = true, rail = rail) == Missing.CLOSE)
        check(Check.RESTORE.missing(stage = true, rail = rail) == Missing.REOPEN)
    }
    check(Check.RESTORE.missing(stage = false, rail = false) == Missing.REOPEN)
    check(Check.CONTENT.missing(stage = true, rail = false) == Missing.CLOSE)

    val task = WindowTaskPolicy.Identity(82, 0, "app", Any(), "app")
    check(WindowTaskPolicy.canRestore(task, task.copy(), visible = false, workspaceVisible = true))
    check(!WindowTaskPolicy.canRestore(task, task, visible = true, workspaceVisible = true))
    check(!WindowTaskPolicy.canRestore(task, task, visible = false, workspaceVisible = false))
    for (other in listOf(task.copy(id = 93), task.copy(owner = 666), task.copy(topPackage = "other"),
        task.copy(basePackage = null), task.copy(basePackage = "other"),
        task.copy(token = Any()), task.copy(token = null))) {
        check(!WindowTaskPolicy.canRestore(task, other, visible = false, workspaceVisible = true))
    }
    val legacy = task.copy(token = null)
    val foreign = task.copy(topPackage = "other")
    check(!WindowTaskPolicy.canRestore(foreign, foreign, visible = false, workspaceVisible = true))
    check(!WindowTaskPolicy.canRestore(legacy, legacy, visible = false, workspaceVisible = true))

    val clone = "android.os.usertype.profile.CLONE"
    check(WindowTaskPolicy.cloneProfile(0, 0, 10, 47, clone))
    check(!WindowTaskPolicy.cloneProfile(0, 0, 0, 47, clone))
    check(!WindowTaskPolicy.cloneProfile(0, 1, 10, 47, clone))
    check(!WindowTaskPolicy.cloneProfile(0, 0, 10, -1, clone))
    for (other in listOf(null, "MANAGED", "android.os.usertype.profile.MANAGED",
        "android.os.usertype.profile.PRIVATE", "android.os.usertype.full.GUEST"))
        check(!WindowTaskPolicy.cloneProfile(0, 0, 10, 47, other))
    val target = "com.example.app"
    fun matches(pkg: String, cls: String, signed: Boolean = true, visible: Boolean = true,
                started: Boolean = true, base: String? = null) =
        WindowTaskPolicy.launched(target, pkg, base, cls, visible, started) { signed }

    check(matches(target, ".Main", signed = false))
    check(matches("other", ".Dialog", signed = false, base = target))
    check(!matches(target, ".Main", started = false))
    check(matches("android", "com.android.internal.app.ResolverActivity"))
    check(matches("com.android.intentresolver", ".ChooserActivity"))
    check(matches("vendor.doubleinstance", ".Select", started = false))
    fun vivo(user: Int = 0, display: Int = 31, visible: Boolean = true, system: Boolean = true) =
        WindowTaskPolicy.pendingSelection(0, user, display, "com.vivo.doubleinstance",
            "com.vivo.doubleinstance.DoubleAppResolverActivity", visible) { system }
    check(vivo())
    check(!vivo(666) && !vivo(display = 0) && !vivo(visible = false) && !vivo(system = false))
    check(!WindowTaskPolicy.pendingSelection(0, 0, 31, "com.xingin.xhs", ".MainActivity", true) { true })
    check(matches("vendor.os", ".AppSelectorActivity"))
    check(!matches("unrelated", ".ChooserActivity", signed = false))
    check(!matches("vendor", ".ChooserActivity", visible = false))
    check(!matches("vendor", ".Settings"))

    check(WindowTaskPolicy.acceptsUser(0, 0, 5, "android", target) { false })
    check(WindowTaskPolicy.acceptsUser(0, 12, 5, target, target) { true })
    check(!WindowTaskPolicy.acceptsUser(0, 12, 5, target, target) { false })
    check(!WindowTaskPolicy.acceptsUser(0, 12, 0, target, target) { true })
    check(!WindowTaskPolicy.acceptsUser(0, 12, 5, "other", target) { true })
    check(!WindowTaskPolicy.acceptsUser(0, 12, 5, target, null) { true })
    check(!WindowTaskPolicy.acceptsUser(0, -1, 5, target, target) { true })
    println("PASS: single rail retry, manual fallback, explicit Back, chooser and profile isolation")
}
