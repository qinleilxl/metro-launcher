package com.metrostart.launcher

import java.util.Locale

/** Task names are only hints. A chooser must also be a visible system
 * component on the virtual display just created for this request. */
internal object WindowTaskPolicy {
    enum class Missing { CLOSE, REOPEN, KEEP }

    enum class Startup { OPEN, WAIT, MISSING_REQUEST, UNAVAILABLE }

    // Recreating a singleTask can precede delivery of the actual tile intent
    // and the service binder. Never open without both a target and permission.
    fun startup(hasTarget: Boolean, allowed: Boolean, attempt: Int): Startup = when {
        hasTarget && allowed -> Startup.OPEN
        attempt < 5 -> Startup.WAIT
        !hasTarget -> Startup.MISSING_REQUEST
        else -> Startup.UNAVAILABLE
    }

    fun acceptLaunch(base: String?, next: String?, history: Boolean, hasTarget: Boolean): Boolean =
        !next.isNullOrBlank() && (!hasTarget || (!history && next != base))

    // Never match a fullscreen task by package or a recyclable task id alone.
    data class Identity(val id: Int, val owner: Int, val topPackage: String, val token: Any?, val basePackage: String?)

    fun canRestore(previous: Identity, candidate: Identity, visible: Boolean, workspaceVisible: Boolean): Boolean =
        workspaceVisible && !visible && previous.token != null && previous.topPackage == previous.basePackage &&
            previous == candidate

    // Reparenting and visibility changes are asynchronous. Probe quickly at
    // first, then leave more time for the OS before spending the single retry.
    fun restoreDelay(attempt: Int): Long? = when (attempt) {
        in 0..3 -> 120L
        in 4..7 -> 200L
        in 8..11 -> 300L
        else -> null
    }

    // A confirmed missing workspace task gets one reopen. Only a successful
    // task check ends RETRY, even if the card changes roles or is reattached.
    enum class Check {
        CONTENT, BACK, RESTORE, LAYOUT, RETRY;

        fun onLayoutChange(next: Check): Check = when (this) {
            BACK, RETRY, RESTORE -> this
            else -> next
        }

        fun missing(stage: Boolean, rail: Boolean): Missing = when {
            this == BACK -> Missing.CLOSE
            stage && this == RETRY -> Missing.KEEP
            this == RESTORE -> Missing.REOPEN
            stage && (rail || this == LAYOUT) -> Missing.REOPEN
            else -> Missing.CLOSE
        }
    }

    fun cloneProfile(primary: Int, parent: Int, owner: Int, serial: Long, kind: String?): Boolean =
        parent == primary && owner != primary && owner in 0..(Int.MAX_VALUE / 100000) && serial >= 0 &&
            kind == "android.os.usertype.profile.CLONE"

    private val pickers = listOf(
        "resolver", "chooser", "appselector", "selectapp", "appselect",
        "doubleinstance", "doubleapp", "dualapp", "appclone", "cloneapp",
        "multiapp", "twinapp", "parallelapp"
    )

    fun pickerName(pkg: String, activity: String): Boolean {
        val name = (pkg + "/" + activity).lowercase(Locale.ROOT)
        return pickers.any { it in name }
    }

    // Vivo hosts its resolver in the parent profile, including when the
    // selected launcher entry belongs to a clone. Only that dialog may
    // temporarily stand in for a different profile on this display.
    inline fun pendingSelection(primary: Int, owner: Int, display: Int, pkg: String, activity: String,
                                visible: Boolean, system: () -> Boolean): Boolean =
        owner == primary && display > 0 && visible && pickerName(pkg, activity) && system()

    inline fun launched(requested: String, top: String, base: String?, activity: String,
                        visible: Boolean, started: Boolean, system: () -> Boolean): Boolean {
        if (started && (top == requested || base == requested)) return true
        return visible && pickerName(top, activity) && system()
    }

    // An OEM may hand the same display to a different Android profile after
    // selection. Never accept an unrelated user, a managed profile or a
    // different package in that profile. Display 0 is never a clone target.
    inline fun acceptsUser(primary: Int, owner: Int, display: Int, top: String, app: String?,
                           confirmedClone: () -> Boolean): Boolean {
        if (primary == owner) return true
        return owner >= 0 && display > 0 && top == app && confirmedClone()
    }
}
