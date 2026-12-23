package com.metrostart.launcher

import android.app.AlertDialog
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*

private const val PREVIEW_ENABLED = "notice.preview.enabled"
private const val PREVIEW_HIDDEN = "notice.preview.hidden"

internal val HomeActivity.previewsEnabled get() = prefs.getBoolean(PREVIEW_ENABLED, true)
internal val HomeActivity.hiddenPreviews get() = prefs.getStringSet(PREVIEW_HIDDEN, null).orEmpty()

internal fun HomeActivity.previewStatus(): String = when {
    !previewsEnabled -> tr("已关闭 · 保留通知计数")
    hiddenPreviews.isEmpty() -> tr("2×2 及以上 · 所有应用")
    else -> tr("2×2 及以上 · 已隐藏 {0} 个应用", hiddenPreviews.size)
}

internal fun HomeActivity.previewAction(app: AppEntry) =
    if (app.pkg in hiddenPreviews) tr("允许磁贴通知预览") else tr("隐藏磁贴通知预览")

internal fun HomeActivity.togglePreview(app: AppEntry, feedback: Boolean = true) {
    if (app.secondary || app.pkg.isBlank()) return
    val hidden = hiddenPreviews.toMutableSet()
    val allow = hidden.remove(app.pkg)
    if (!allow) hidden.add(app.pkg)
    prefs.edit().putStringSet(PREVIEW_HIDDEN, hidden).apply()
    syncPreviewTargets()
    updateNotificationStatus()
    if (feedback) toast(when {
        !allow -> tr("{0} 已隐藏通知内容，保留计数", app.title)
        !previewsEnabled -> tr("已允许，请在桌面设置开启磁贴通知预览")
        !LiveFeed.enabled(this) -> tr("已允许，请先授予 Metro 通知使用权")
        else -> tr("{0} 已允许通知预览", app.title)
    })
}

internal fun HomeActivity.previewSettings() {
    val box = column().apply { setBackgroundColor(palette.background); pad(18, 10); isFocusableInTouchMode = true }
    val master = Switch(this).apply {
        text = tr("磁贴通知预览")
        setTextColor(palette.foreground)
        textSize = 21f
        isChecked = previewsEnabled
    }
    box.addView(master, FILL, dp(52))
    box.addView(label(tr("打开后，2×2 及以上的应用磁贴会轮播最新通知，可能包含私密信息。取消勾选可仅保留该应用的计数。"), 14, palette.muted).apply {
        setLineSpacing(dp(3).toFloat(), 1f)
        setPadding(0, 0, 0, dp(12))
    })
    val search = searchField(tr("搜索应用或包名")).apply { setBackgroundColor(palette.field) }
    val list = ListView(this).apply { divider = null }
    val pinned = board.tiles.flatMap { if (it.simple) listOf(it.id) else it.members }
        .mapNotNullTo(mutableSetOf()) { catalog.find(it)?.statusKey }
    val entries = catalog.apps.filterNot { it.secondary }.distinctBy { it.pkg }
        .sortedByDescending { it.pkg in pinned }
    var shown = entries
    val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(i: Int) = shown[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val app = getItem(i)
            val item = old as? CheckBox ?: CheckBox(this@previewSettings).apply {
                isFocusable = false
                isClickable = false
                textSize = 17f
                setTextColor(palette.foreground)
                minimumHeight = dp(50)
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(10), 0, 0, 0)
            }
            item.text = app.title
            item.isChecked = app.pkg !in hiddenPreviews
            return item
        }
    }
    list.adapter = adapter
    list.setOnItemClickListener { _, _, i, _ ->
        togglePreview(shown[i], feedback = false)
        adapter.notifyDataSetChanged()
    }
    fun showList(enabled: Boolean) {
        search.visibility = if (enabled) View.VISIBLE else View.GONE
        list.visibility = search.visibility
        if (!enabled) search.clearFocus()
    }
    master.setOnCheckedChangeListener { _, yes ->
        prefs.edit().putBoolean(PREVIEW_ENABLED, yes).apply()
        syncPreviewTargets()
        updateNotificationStatus()
        showList(yes)
    }
    search.onQuery { q ->
        shown = entries.filter { it.title.contains(q, true) || it.sort.contains(q, true) || it.pkg.contains(q, true) }
        adapter.notifyDataSetChanged()
        list.setSelection(0)
    }
    box.addView(search, FILL, dp(43))
    box.addView(list, LinearLayout.LayoutParams(FILL, dp(324), 1f))
    showList(previewsEnabled)
    val dialog = AlertDialog.Builder(this).setView(box).setPositiveButton(tr("完成"), null)
    if (!LiveFeed.enabled(this)) dialog.setNeutralButton(tr("授予通知使用权")) { _, _ -> authorize() }
    dialog.show().window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
}
