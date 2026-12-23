package com.metrostart.launcher

import android.app.Activity
import android.app.ActivityOptions
import android.appwidget.*
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.view.Gravity
import android.view.View

internal class WidgetShelf(private val a: HomeActivity) {
    private fun originalKey(id: Int) = "widget.original.$id"
    private fun original(id: Int) = a.prefs.getBoolean(originalKey(id), false)
    private val host = object : AppWidgetHost(a, 1024) {
        override fun onCreateView(context: Context, id: Int, info: AppWidgetProviderInfo): AppWidgetHostView =
            if (original(id)) super.onCreateView(context, id, info) else MetroWidgetView(a)
    }
    private val manager = AppWidgetManager.getInstance(a)
    private val views = hashMapOf<Int, AppWidgetHostView>()
    private val pending get() = a.prefs.getInt("pendingWidget", -1)

    init {
        // Retire the hidden weather binding. cleanup() releases IDs not on
        // the board, while an ordinary widget being configured must survive.
        val prefs = a.prefs
        if (prefs.contains("weatherWidget") || prefs.contains("weatherNotificationPackage") ||
            prefs.contains("pendingWeather")) {
            val edit = prefs.edit().remove("weatherWidget").remove("weatherNotificationPackage")
            if (prefs.getBoolean("pendingWeather", false)) edit.remove("pendingWidget")
            edit.remove("pendingWeather").apply()
        }
    }

    private fun setPending(id: Int) {
        a.prefs.edit().putInt("pendingWidget",id).apply()
    }

    fun listen(yes: Boolean) {
        runCatching { if (yes) host.startListening() else host.stopListening() }
    }

    private fun discard(id: Int) {
        views.remove(id)
        a.prefs.edit().remove(originalKey(id)).apply()
        runCatching { host.deleteAppWidgetId(id) }
    }

    fun refreshTheme() = views.values.forEach { (it as? MetroWidgetView)?.refreshTheme() }

    fun cleanup(tiles: List<Tile>) {
        val keys = tiles.map { it.id }.toSet()
        runCatching { host.appWidgetIds.filter { it != pending && "widget:$it" !in keys }.forEach(::discard) }
    }

    private fun providers(pkg: String?): List<AppWidgetProviderInfo> {
        val all = if (pkg == null) manager.installedProviders
            else manager.getInstalledProvidersForPackage(pkg, android.os.Process.myUserHandle())
        return all.filter {
            it.provider != null && (pkg == null || it.provider.packageName == pkg) &&
                it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0
        }
    }

    fun hasWidgets(pkg: String) = runCatching { providers(pkg).isNotEmpty() }.getOrDefault(false)

    fun choose(packageFilter: String? = null) {
        WidgetPicker(a, ::add).show { providers(packageFilter) }
    }

    private var adding = false
    private fun add(provider: AppWidgetProviderInfo) {
        if (adding) return
        adding = true
        runCatching {
            if (pending >= 0) discard(pending)
            val id = host.allocateAppWidgetId()
            require(id >= 0)
            setPending(id)
            val bundle = WidgetLayout(a, provider).initial(id)
            if (manager.bindAppWidgetIdIfAllowed(id, provider.profile, provider.provider, bundle)) configure()
            else a.startActivityForResult(Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, provider.provider)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, provider.profile)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, bundle), 710)
        }.onFailure { fail() }
    }

    fun result(request: Int, code: Int) {
        if (pending < 0) return
        if (code != Activity.RESULT_OK) { fail(false); return }
        if (request == 710) configure() else finish()
    }

    private fun fail(show: Boolean = true) {
        adding = false
        if (pending >= 0) discard(pending)
        setPending(-1)
        if (show) a.toast(tr("无法添加此小组件，请尝试其他组件"))
    }

    private fun configure() {
        val id = pending
        val info = runCatching { manager.getAppWidgetInfo(id) }.getOrNull() ?: return fail()
        // Some OEM permission activities drop EXTRA_APPWIDGET_OPTIONS.
        runCatching { WidgetLayout(a, info).run { publish(manager, id, initial(id)) } }
        if (info.configure == null) { finish(); return }
        runCatching { launchConfiguration(id, 711) }.onFailure { fail() }
    }

    /** Only forward the user's current foreground gesture to the system-provided
     * configuration IntentSender. No permission is granted to subsequent widget taps. */
    private fun launchConfiguration(id: Int, request: Int) {
        val options = if (Build.VERSION.SDK_INT >= 34) {
            // ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE (API 36).
            // The project still compiles against API 35.
            val allowIfVisible = 4
            ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(
                if (Build.VERSION.SDK_INT >= 36) allowIfVisible
                else ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            ).toBundle()
        } else null
        host.startAppWidgetConfigureActivityForResult(a, id, 0, request, options)
    }

    private fun finish() {
        val id = pending
        val info = runCatching { manager.getAppWidgetInfo(id) }.getOrNull() ?: return fail()
        a.pin("widget:$id", WidgetLayout(a, info).size)
        setPending(-1)
        adding = false
    }

    fun settings(tile: Tile) {
        val id = tile.id.substringAfter(':').toIntOrNull() ?: return
        val info = runCatching { manager.getAppWidgetInfo(id) }.getOrNull()
            ?: return a.toast(tr("小组件暂时不可用，请先打开对应应用"))
        val size = WidgetLayout(a, info).size
        val fit = tile.copy(size = size)
        val native = original(id)
        val actions = linkedMapOf<String, () -> Unit>()
        if (tile.size != size) {
            actions[tr("调整为建议尺寸  {0} × {1}", fit.cols, fit.rows)] = { a.board.fitWidget(tile, size) }
        }
        actions[if (native) tr("恢复 Metro 样式") else tr("使用应用原始样式")] = {
            a.prefs.edit().putBoolean(originalKey(id), !native).apply()
            reload(id)
        }
        if (info.configure != null && Build.VERSION.SDK_INT >= 28 &&
            info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0) {
            actions[tr("重新配置小组件")] = {
                // A cancelled edit must never take the new-widget deletion path.
                runCatching { launchConfiguration(id, 712) }
                    .onFailure { a.toast(tr("应用未能打开小组件配置")) }
            }
        }
        actions[tr("重新加载小组件")] = { reload(id) }
        a.choose(tr("小组件设置"), actions.keys.toList()) { index ->
            if (tile in a.board.tiles) actions.values.elementAt(index).invoke()
        }
    }

    private fun reload(id: Int) {
        // Re-read the system's RemoteViews and their PendingIntents for this same
        // binding. Do not trigger a device action or send a forged provider broadcast.
        views.remove(id)
        a.board.refreshFaces()
    }

    fun view(tile: Tile): View {
        val id = tile.id.substringAfter(':').toIntOrNull() ?: -1
        return runCatching {
            val info = manager.getAppWidgetInfo(id) ?: error("missing")
            views.getOrPut(id) {
                host.createView(a, id, info).apply {
                    (this as? MetroWidgetView)?.refreshTheme()
                    contentDescription = info.loadLabel(a.packageManager)
                    val resize = Runnable {
                        if (views[id] === this && width > 0 && height > 0 && isAttachedToWindow) {
                            runCatching {
                                WidgetLayout(a, info).run { publish(manager, id, options(width, height)) }
                            }
                        }
                    }
                    addOnLayoutChangeListener { _, left, top, right, bottom, pl, pt, pr, pb ->
                        if (right - left != pr - pl || bottom - top != pb - pt) {
                            removeCallbacks(resize)
                            postDelayed(resize, if (a.board.editing) 200L else 0L)
                        }
                    }
                }
            }
        }.getOrNull() ?: a.label(tr("小组件不可用"), 15, Color.WHITE).apply { gravity = Gravity.CENTER }
    }
}
