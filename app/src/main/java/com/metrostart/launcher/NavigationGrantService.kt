package com.metrostart.launcher

import android.content.Context
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/** Created only by Shizuku v13+ in a short-lived process. No exported Android service. */
class NavigationGrantService(context: Context) : INavigationGrant.Stub() {
    private val ownerUid = context.applicationInfo.uid

    init {
        require(context.packageName == PACKAGE)
    }

    override fun setGranted(grant: Boolean): Boolean {
        if (getCallingUid() != ownerUid) return false
        // The same per-user UID range that Shizuku uses to create this package context.
        val user = (ownerUid / 100000).toString()
        return runCatching {
            val command = ProcessBuilder("/system/bin/pm", if (grant) "grant" else "revoke",
                "--user", user, PACKAGE, NAV_GRANT).redirectErrorStream(true).start()
            try {
                command.waitFor(5, TimeUnit.SECONDS) && command.exitValue() == 0
            } finally {
                if (command.isAlive) command.destroyForcibly()
                command.inputStream.close()
                command.outputStream.close()
            }
        }.getOrDefault(false)
    }

    override fun destroy() = exitProcess(0)

    private companion object {
        const val PACKAGE = "com.metrostart.launcher"
    }
}
