package com.metrostart.launcher

import android.content.Context
import android.os.Process
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/** Only fixed operations for Metro itself. No exported Android service. */
class NavigationGrantService @JvmOverloads constructor(
    context: Context, private val shared: Boolean = false
) : INavigationGrant.Stub() {
    private val ownerUid = context.applicationInfo.uid
    // Both backends construct the package context for the calling Android user.
    private val user = (ownerUid / 100000).toString()
    private val xiaomi = context.compatibleOS

    init {
        require(context.packageName == PACKAGE)
    }

    override fun setGranted(grant: Boolean): Boolean {
        if (!xiaomi) return false
        return runCommand("/system/bin/pm", if (grant) "grant" else "revoke",
            "--user", user, PACKAGE, NAV_GRANT)
    }

    // The caller cannot choose a user, component or shell command. This operation
    // never grants WRITE_SECURE_SETTINGS or changes the stock launcher's state.
    override fun setDefaultHome() = runCommand("/system/bin/cmd", "package", "set-home-activity",
        "--user", user, "$PACKAGE/.HomeActivity")

    private fun runCommand(vararg args: String): Boolean {
        if (getCallingUid() != ownerUid) return false
        return runCatching {
            val command = ProcessBuilder(*args).redirectErrorStream(true).start()
            try {
                command.waitFor(5, TimeUnit.SECONDS) && command.exitValue() == 0
            } finally {
                if (command.isAlive) command.destroyForcibly()
                command.inputStream.close()
                command.outputStream.close()
            }
        }.getOrDefault(false)
    }

    override fun destroy() {
        if (!shared && (getCallingUid() == ownerUid || getCallingUid() == Process.myUid())) exitProcess(0)
    }

    private companion object {
        const val PACKAGE = "com.metrostart.launcher"
    }
}
