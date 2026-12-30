package com.metrostart.launcher

import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

internal val Context.gesturePrefs get() = getSharedPreferences("metro.gestures", Context.MODE_PRIVATE)
internal val Context.useGestures get() = gesturePrefs.getBoolean("enabled", false)
internal val Context.deviceFamily get() = DeviceFamily.detect(Build.MANUFACTURER, Build.BRAND)
internal val Context.compatibleOS get() = deviceFamily == DeviceFamily.XIAOMI
internal const val NAV_GRANT = "android.permission.WRITE_SECURE_SETTINGS"
internal val Context.hasNavGrant get() = checkSelfPermission(NAV_GRANT) == PackageManager.PERMISSION_GRANTED

internal const val FULL_SCREEN_NAV = "force_fsg_nav_bar"
internal const val NAVIGATION_MODE = "navigation_mode"

internal class NavigationBar(private val context: Context) : BarStore {
    private val resolver = context.contentResolver
    private val prefs = context.gesturePrefs
    private val transaction = BarTransaction(this)

    override fun read() = runCatching {
        // MIUI may leave the global key unset in button mode. Navigation mode must be known.
        val full = Settings.Global.getString(resolver, FULL_SCREEN_NAV)?.toInt() ?: 0
        full to Settings.Secure.getInt(resolver, NAVIGATION_MODE)
    }.getOrNull()

    override fun pending() = prefs.getBoolean("restoreButtons", false)
    override fun mark(value: Boolean) = prefs.edit().putBoolean("restoreButtons", value).commit()
    override fun setFullScreen(value: Int) = runCatching {
        Settings.Global.putInt(resolver, FULL_SCREEN_NAV, value)
    }.getOrDefault(false)
    override fun setNavigation(value: Int) = runCatching {
        Settings.Secure.putInt(resolver, NAVIGATION_MODE, value)
    }.getOrDefault(false)

    fun hide(): Boolean = context.compatibleOS && context.hasNavGrant && context.useGestures &&
        MetroGestures.running && transaction.hide()

    fun checkHidden(retryPartial: Boolean = false) = pending() && context.compatibleOS &&
        context.hasNavGrant && context.useGestures && MetroGestures.running && transaction.checkHidden(retryPartial)

    fun clearIfRestored() = context.compatibleOS && transaction.clearIfRestored()

    fun restore(): Boolean = !pending() || (context.compatibleOS && transaction.restore())
}

// A killed service may never get onUnbind. Recover before any component can resume a session.
// No boot-time re-hiding, no observer fighting a change made by the user or by HyperOS.
class MetroApp : Application() {
    private var locales: android.os.LocaleList? = null
    override fun onCreate() {
        super.onCreate()
        locales = resources.configuration.locales
        LanguagePacks.init(this)
        NavigationBar(this).restore()
    }
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (locales != newConfig.locales) {
            locales = newConfig.locales
            LanguagePacks.init(this)
        }
    }
}

class RestoreOnBoot : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            NavigationBar(context).restore()
            val result = goAsync()
            MetroActivation.boot(context) { result.finish() }
        }
    }
}

internal fun Context.systemPanel(vararg actions: String): Intent? {
    for (action in actions) {
        val intent = Intent(action)
        val handler = runCatching {
            packageManager.resolveActivity(intent, PackageManager.MATCH_SYSTEM_ONLY or PackageManager.MATCH_DEFAULT_ONLY)
        }.getOrNull()?.activityInfo ?: continue
        if (handler.exported && handler.packageName != "android" &&
            (handler.permission == null || checkSelfPermission(handler.permission) == PackageManager.PERMISSION_GRANTED))
            return intent.setClassName(handler.packageName, handler.name)
    }
    return null
}

internal fun Context.navigationPanel() = systemPanel("com.android.settings.NAVIGATION_MODE_SETTINGS",
    "android.settings.SYSTEM_NAVIGATION_SETTINGS")

internal fun Context.navigationSettings(): Intent =
    (navigationPanel() ?: systemPanel(Settings.ACTION_DISPLAY_SETTINGS) ?: Intent(Settings.ACTION_SETTINGS))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

internal fun Context.restoreBeforeStopping(): Boolean {
    val bar = NavigationBar(this)
    if (!bar.restore()) return false
    // A mode picked directly in Settings belongs to the user. Without a Metro transaction,
    // never write over it or leave the user without the only functioning gesture controls.
    return !compatibleOS || !useGestures || !MetroGestures.running || bar.read() == BarTransaction.BUTTONS
}

internal fun Context.emergencyRestore(): Boolean {
    val bar = NavigationBar(this)
    val restored = restoreBeforeStopping()
    // If the OS rejected restoration, keep working gestures until the user selects keys.
    if (!restored) {
        toast(tr("请先在系统设置选回三键，再关闭 Metro 手势"))
        return false
    }
    MetroGestures.stop(this)
    val buttons = bar.read() == BarTransaction.BUTTONS
    toast(if (buttons) tr("手势已关闭，导航设置为三键") else tr("手势已关闭，请在系统设置中选三键"))
    return buttons
}

@Suppress("DEPRECATION")
class RestoreNavigationTile : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = tr(getString(R.string.restore_nav))
            if (Build.VERSION.SDK_INT >= 29) subtitle = tr("停用 Metro 手势")
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun { recover() } else recover()
    }

    private fun recover() {
        if (emergencyRestore()) return
        runCatching {
            val intent = navigationSettings()
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            } else startActivityAndCollapse(intent)
        }.onFailure { toast(tr("请在系统设置搜索「系统导航方式」并选择三键")) }
    }
}
