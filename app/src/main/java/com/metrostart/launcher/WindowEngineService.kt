package com.metrostart.launcher

import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.hardware.display.VirtualDisplayConfig
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.Surface
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/** One workspace in the local shell or a dedicated Shizuku user service.
 * Metro owns the SurfaceTextures. This process owns each display and its local Surface. */
class WindowEngineService @JvmOverloads constructor(
    context: Context, private val onClosed: ((WindowEngineService) -> Unit)? = null
) : IWindowEngine.Stub() {
    private val uid = context.applicationInfo.uid
    private val user = uid / 100000
    private val shell by lazy { context.createPackageContext("com.android.shell", 0) }
    private val tasks by lazy { WindowEngineTasks(user, shell) }
    private val input by lazy { WindowEngineInput() }
    // A shell process does not run ActivityThread's application bootstrap.
    // Android 17's KeyguardManager constructor reads animator scales from uninitialized
    // ApplicationSharedMemory. Query the same live lock state through the window service.
    private val isLocked: () -> Boolean by lazy {
        if (Build.VERSION.SDK_INT < 37) {
            val keys = checkNotNull(shell.getSystemService(KeyguardManager::class.java))
            return@lazy { keys.isKeyguardLocked }
        }
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
            .invoke(null, Context.WINDOW_SERVICE) as IBinder
        val service = Class.forName("android.view.IWindowManager\$Stub").getMethod("asInterface", IBinder::class.java)
            .invoke(null, binder)
        val read = Class.forName("android.view.IWindowManager").getMethod("isKeyguardLocked")
        // Never cache the result. Any failure propagates to execute(), denying the operation.
        return@lazy { read.invoke(service) as Boolean }
    }

    private class Window(val app: WindowTarget, val display: VirtualDisplay, val gesture: WindowEngineInput.Gesture,
                         val split: Boolean) {
        val playback = if (split) StagePlayback<MediaSession.Token>() else null
    }
    private val windows = mutableMapOf<Int, Window>()
    private var closed = false

    init {
        require(context.packageName == METRO)
    }

    private inline fun <T> execute(failure: T, action: () -> T): T {
        if (Binder.getCallingUid() != uid || Build.VERSION.SDK_INT < 29 ||
            (Process.myUid() != 2000 && Process.myUid() != 0)) return failure
        val identity = Binder.clearCallingIdentity()
        return try {
            synchronized(windows) { if (closed) failure else action() }
        } catch (e: Exception) {
            Log.w(TAG, "Window operation rejected", e)
            failure
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    override fun cloneApps(): Array<String> = execute(emptyArray()) {
        if (!tasks.current() || isLocked()) emptyArray() else tasks.profiles.catalog()
    }

    override fun recentApps(): Array<String> = execute(emptyArray()) {
        if (!tasks.current() || isLocked()) emptyArray() else tasks.recentApps()
    }

    override fun needsSelection(displayId: Int) = execute(false) {
        val window = windows[displayId] ?: return@execute false
        tasks.needsSelection(displayId, window.app)
    }

    // app_process has no application bootstrap. On Android 14 the platform
    // MediaSessionManager constructor dereferences an unset MediaServiceManager.
    // Ask the same system service for the verified user's tokens directly.
    private val sessionTokens: (Int) -> List<MediaSession.Token> by lazy {
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
            .invoke(null, Context.MEDIA_SESSION_SERVICE) as IBinder
        val service = Class.forName("android.media.session.ISessionManager\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        val read = Class.forName("android.media.session.ISessionManager")
            .getMethod("getSessions", ComponentName::class.java, Int::class.javaPrimitiveType)
        return@lazy { owner -> (read.invoke(service, null, owner) as List<*>).filterIsInstance<MediaSession.Token>() }
    }

    private fun localSessions(task: WindowTaskPolicy.Identity): List<StagePlayback.Session<MediaSession.Token>> {
        val sessions = runCatching { sessionTokens(task.owner).map { MediaController(shell, it) } }.getOrElse {
            // Older framework versions may have a different token interface.
            if (android.os.UserHandle.getUserHandleForUid(task.owner * 100000) != Process.myUserHandle())
                return emptyList()
            shell.getSystemService(MediaSessionManager::class.java)?.getActiveSessions(null).orEmpty()
        }
        return sessions.mapNotNull { player ->
            runCatching {
                if (player.packageName != task.topPackage ||
                    player.playbackInfo.playbackType != MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL)
                    return@mapNotNull null
                val playing = when (player.playbackState?.state) {
                    PlaybackState.STATE_PLAYING -> true
                    PlaybackState.STATE_PAUSED -> false
                    else -> return@mapNotNull null
                }
                StagePlayback.Session(player.sessionToken, playing) { pause ->
                    if (pause) player.transportControls.pause() else player.transportControls.play()
                }
            }.getOrNull()
        }
    }

    override fun setStagePlaybackPaused(displayId: Int, paused: Boolean) = execute(false) {
        val window = windows[displayId] ?: return@execute false
        val playback = window.playback ?: return@execute false
        val task = if (!tasks.current() || !paused && (window.display.surface == null || isLocked())) null
            else tasks.playbackTask(displayId, window.app)
        playback.update(task, paused, SystemClock.elapsedRealtime(), ::localSessions)
    }

    private fun validSize(width: Int, height: Int, dpi: Int) =
        width in 64..4096 && height in 64..4096 && width * height <= 8388608 && dpi in 72..960

    private fun create(surface: Surface, width: Int, height: Int, dpi: Int): VirtualDisplay? {
        // PUBLIC hands tasks back to Android on display removal. OWN_CONTENT_ONLY prevents
        // any mirroring of the user's screen. Never request SECURE or ALWAYS_UNLOCKED.
        val manager = shell.getSystemService(DisplayManager::class.java) ?: return null
        fun flag(key: String) = runCatching { DisplayManager::class.java.getField(key).getInt(null) }.getOrDefault(0)
        val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
            flag("VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH")
        val trusted = flag("VIRTUAL_DISPLAY_FLAG_TRUSTED")
        fun allocate(options: Int) = manager.createVirtualDisplay("Metro Launcher", width, height, dpi, surface, options)
        // A portrait-only app can otherwise be letterboxed by Android *inside*
        // a wide virtual display. This option belongs to the display at creation,
        // before the first activity starts, and survives later divider drags.
        if (Build.VERSION.SDK_INT >= 36 && trusted != 0) {
            try {
                val config = VirtualDisplayConfig.Builder("Metro Launcher", width, height, dpi)
                    .setSurface(surface).setFlags(flags or trusted)
                config.javaClass.getMethod("setIgnoreActivitySizeRestrictions", Boolean::class.java)
                    .invoke(config, true)
                manager.createVirtualDisplay(config.build())?.let { return it }
            } catch (e: ReflectiveOperationException) {
                Log.i(TAG, "Display size policy unavailable", e)
            } catch (e: RuntimeException) {
                Log.i(TAG, "Display size policy declined", e)
            }
        }
        return try {
            allocate(flags or trusted)
        } catch (e: SecurityException) {
            if (trusted == 0) throw e
            allocate(flags)
        }
    }

    private fun launch(target: WindowTarget, id: Int, split: Boolean, starter: IWindowStarter?): Boolean {
        val component = target.name
        // Keep the workspace card in Recents. Newly launched child tasks would
        // otherwise show ahead of it and could be pulled out of their display.
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or (if (split) Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS else 0)
        val intent = Intent.makeMainActivity(component).addFlags(flags)
        val activity = shell.getSystemService(ActivityManager::class.java) ?: return false
        if (!activity.isActivityStartAllowedOnDisplay(shell, id, intent) || !tasks.current()) return false
        // Address an actual launcher instance before falling back to am. Some ROMs
        // route generic MAIN intents through a chooser even for the original app.
        if (target.paired) {
            val invoked = runCatching { starter?.launch(id) == true }.getOrDefault(false)
            // LauncherApps returns void even when no activity was dispatched.
            // Check for the task, not its first frame. Keep the longer timeout
            // for the explicit start only, especially when restoring a rail.
            if (invoked && tasks.launched(id, target, true, waitMs = 450L)) return true
            Log.i(TAG, "Instance launch fallback, display=$id requested=${invoked}")
            if (!tasks.current() || isLocked()) return false
            if (target.serial != null && !tasks.profiles.confirmed(target.owner, target.pkg, target.serial))
                return false
        }
        val process = ProcessBuilder("/system/bin/am", "start", "--user", target.owner.toString(),
            "--display", id.toString(), "--windowingMode", "1",
            "-a", Intent.ACTION_MAIN, "-c", Intent.CATEGORY_LAUNCHER,
            "-n", component.flattenToString(), "-f", "0x${flags.toString(16)}")
            .redirectErrorStream(true).redirectOutput(File("/dev/null")).start()
        return try {
            val started = process.waitFor(4, TimeUnit.SECONDS) && process.exitValue() == 0
            tasks.launched(id, target, started)
        } finally {
            if (process.isAlive) process.destroyForcibly()
            process.outputStream.close()
        }
    }

    override fun open(component: String?, surface: Surface?, width: Int, height: Int, dpi: Int, split: Boolean,
                      starter: IWindowStarter?): Int {
        var committed = false
        try {
            return execute(IWindowEngine.SERVICE_ERROR) {
                if (!WindowSizing.canOpenDisplay(windows.size, windows.values.count { it.display.surface != null }))
                    return@execute IWindowEngine.FULL
                if (surface?.isValid != true || !validSize(width, height, dpi)) return@execute IWindowEngine.BAD_DISPLAY
                if (!tasks.current() || isLocked()) return@execute IWindowEngine.LOCKED
                if (!shell.packageManager.hasSystemFeature(PackageManager.FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS))
                    return@execute IWindowEngine.UNSUPPORTED
                if (shell.checkSelfPermission("android.permission.INJECT_EVENTS") != PackageManager.PERMISSION_GRANTED)
                    return@execute IWindowEngine.INPUT_DENIED
                val target = component?.let(tasks.profiles::resolve) ?: return@execute IWindowEngine.NO_APP
                if (windows.values.any { it.app.key == target.key }) return@execute IWindowEngine.NO_APP
                val injector = input
                val display = create(surface, width, height, dpi) ?: return@execute IWindowEngine.BAD_DISPLAY
                try {
                    val id = display.display.displayId
                    if (id <= 0 || id in windows) return@execute IWindowEngine.BAD_DISPLAY
                    if (!launch(target, id, split, starter)) return@execute IWindowEngine.START_FAILED
                    windows[id] = Window(target, display, injector.Gesture(id), split)
                    committed = true
                    id
                } finally {
                    if (!committed) display.release()
                }
            }
        } finally {
            if (!committed) surface?.release()
        }
    }

    override fun resize(displayId: Int, width: Int, height: Int, dpi: Int) = execute(false) {
        val window = windows[displayId] ?: return@execute false
        if (!validSize(width, height, dpi)) return@execute false
        window.gesture.cancel()
        window.display.resize(width, height, dpi)
        true
    }

    override fun attach(displayId: Int, surface: Surface?): Boolean {
        var attached = false
        try {
            return execute(false) {
                val window = windows[displayId] ?: return@execute false
                // A queued reconnect can cross SCREEN_OFF. Always permit detaching
                // the old surface, even when the device has since locked.
                if (surface != null && (!surface.isValid || !tasks.current() || isLocked())) return@execute false
                val old = window.display.surface
                if (surface != null && old == null &&
                    windows.values.count { it.display.surface != null } >= WindowSizing.MAX_WINDOWS) return@execute false
                window.gesture.cancel()
                window.display.surface = surface
                attached = true
                old?.release()
                true
            }
        } finally {
            if (!attached) surface?.release()
        }
    }

    override fun touch(displayId: Int, event: MotionEvent?): Boolean {
        try {
            return execute(false) {
                val window = windows[displayId] ?: return@execute false
                if (event == null || window.display.surface == null) return@execute false
                if (event.actionMasked == MotionEvent.ACTION_DOWN && (isLocked() || !tasks.focus(displayId, window.app)))
                    return@execute false
                window.gesture.touch(event)
            }
        } finally {
            event?.recycle()
        }
    }

    override fun back(displayId: Int) = execute(false) {
        val window = windows[displayId] ?: return@execute false
        window.display.surface != null && !isLocked() && tasks.focus(displayId, window.app) && input.back(displayId)
    }

    private fun release(id: Int) {
        val window = windows.remove(id) ?: return
        window.gesture.cancel()
        val surface = window.display.surface
        try {
            tasks.release(id, window.app, parked = surface == null, floating = !window.split) {
                window.display.release()
            }
        } finally {
            surface?.release()
        }
    }

    override fun close(displayId: Int) = execute(Unit) { release(displayId) }

    override fun isEmpty(displayId: Int) = execute(false) {
        val window = windows[displayId] ?: return@execute false
        window.display.surface != null && tasks.isEmpty(displayId, window.app)
    }

    override fun restoreTask(displayId: Int, workspaceId: Int) = execute(false) {
        val window = windows[displayId] ?: return@execute false
        window.display.surface != null && !isLocked() && tasks.restore(displayId, window.app, workspaceId)
    }

    override fun destroy() {
        // Shizuku's own teardown transaction runs as shell or root.
        if (Binder.getCallingUid() != uid && Binder.getCallingUid() != Process.myUid()) return
        synchronized(windows) {
            if (closed) return
            closed = true
            windows.keys.toList().forEach { runCatching { release(it) } }
        }
        // Under Shizuku this service owns the whole process. In the local server
        // the other workspaces and the navigation interface remain alive.
        if (onClosed == null) exitProcess(0)
        onClosed.invoke(this)
    }

    private companion object {
        const val METRO = "com.metrostart.launcher"
        const val TAG = "MetroWindows"
    }
}
