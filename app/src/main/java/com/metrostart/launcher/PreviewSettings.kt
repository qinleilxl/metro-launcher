package com.metrostart.launcher

import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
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

internal fun HomeActivity.previewSettings(): MetroPanel {
    val page = MetroPanel(this, tr("磁贴通知预览"))
    val master = Switch(this).apply {
        contentDescription = tr("显示通知预览")
        isChecked = previewsEnabled
    }
    page.bar.addView(master, AUTO, dp(52))
    val search = searchField(tr("搜索应用或包名"))
    page.search(search)
    val searchBar = search.parent as View

    // Only the title and search stay fixed. The permission hint scrolls with the apps,
    // leaving room for results when the keyboard reduces the available height.
    page.removeView(page.scroll)
    val list = ListView(this).apply {
        divider = null
        itemsCanFocus = true
        isVerticalScrollBarEnabled = false
        setPadding(0, 0, 0, dp(16))
        clipToPadding = false
    }
    page.addView(list, LinearLayout.LayoutParams(FILL, 0, 1f))
    val off = label(tr("已关闭 · 保留通知计数"), 16, accentInk).apply { pad(0, 8) }
    val grant = label(tr("授予通知使用权"), 17, accentInk).apply {
        minimumHeight = dp(48)
        press { hideKeyboard(); authorize() }
    }
    val intro = column().apply {
        addView(off)
        addView(label(tr("打开后，2×2 及以上的应用磁贴会轮播最新通知，可能包含私密信息。取消勾选可仅保留该应用的计数。"), 14, palette.muted).apply {
            setLineSpacing(dp(3).toFloat(), 1f)
            pad(0, 10)
        })
        addView(grant)
    }
    val empty = label(tr("没有匹配的应用"), 16, palette.muted).apply { pad(0, 12) }
    list.addHeaderView(column().apply { addView(intro); addView(empty) }, null, false)

    var source: List<AppEntry>? = null
    var faceIds = emptyMap<String, String>()
    val iconStyle = DrawerOptions(this).iconStyle
    var entries = emptyList<AppEntry>()
    var shown = entries

    val attrs = obtainStyledAttributes(intArrayOf(android.R.attr.listChoiceIndicatorMultiple))
    val checkMark = attrs.getResourceId(0, android.R.drawable.checkbox_on_background)
    attrs.recycle()
    fun appCell() = FrameLayout(this).apply {
        addView(AppIconView(this@previewSettings, dp(34)), FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER_VERTICAL))
        addView(CheckedTextView(this@previewSettings).apply {
            textSize = 17f
            setTextColor(palette.foreground)
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(54)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(46), 0, 0, 0)
            setCheckMarkDrawable(checkMark)
        }, FILL, AUTO)
    }
    fun bind(view: View, app: AppEntry) {
        val cell = view as FrameLayout
        (cell.getChildAt(0) as AppIconView).bindApp(app, iconStyle, faceIds[catalog.pinKey(app.id)] ?: app.id)
        (cell.getChildAt(1) as CheckedTextView).apply {
            text = app.title
            isChecked = app.pkg !in hiddenPreviews
            press {
                togglePreview(app, feedback = false)
                isChecked = app.pkg !in hiddenPreviews
            }
        }
    }

    // Pair adjacent apps in reading order. SettingsPair stacks them on narrow screens.
    val adapter = object : BaseAdapter() {
        override fun getCount() = (shown.size + 1) / 2
        override fun getItem(i: Int) = shown[i * 2]
        override fun getItemId(i: Int) = i.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(i: Int) = if (i * 2 + 1 < shown.size) 0 else 1
        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val second = shown.getOrNull(i * 2 + 1)
            val pair = old as? SettingsPair ?: SettingsPair(this@previewSettings, appCell(),
                if (second != null) appCell() else null, tiles = true)
            bind(pair.getChildAt(0), getItem(i))
            if (second != null) bind(pair.getChildAt(1), second)
            return pair
        }
    }
    list.adapter = adapter
    fun filter(q: String) {
        shown = when {
            !master.isChecked -> emptyList()
            q.isEmpty() -> entries
            else -> entries.filter { it.title.contains(q, true) || it.sort.contains(q, true) || it.pkg.contains(q, true) }
        }
        intro.visibility = if (q.isEmpty()) View.VISIBLE else View.GONE
        empty.visibility = if (master.isChecked && shown.isEmpty() && q.isNotEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
        list.setSelection(0)
    }
    fun showList(enabled: Boolean) {
        searchBar.visibility = if (enabled) View.VISIBLE else View.GONE
        off.visibility = if (enabled) View.GONE else View.VISIBLE
        if (!enabled) {
            hideKeyboard()
            search.clearFocus()
            if (search.text.isNotEmpty()) return search.setText("")
        }
        filter(search.text.toString().trim())
    }
    master.setOnCheckedChangeListener { _, yes ->
        prefs.edit().putBoolean(PREVIEW_ENABLED, yes).apply()
        syncPreviewTargets()
        updateNotificationStatus()
        showList(yes)
    }
    search.onQuery(::filter)
    showList(previewsEnabled)
    // A rotation rebuilds the page before the asynchronous app scan completes.
    var pending: Bundle? = null
    fun restorePosition() {
        val saved = pending ?: return
        if (entries.isEmpty()) return
        list.setSelectionFromTop(saved.getInt("position").coerceIn(0, adapter.count), saved.getInt("offset"))
        pending = null
    }
    page.status = {
        grant.visibility = if (LiveFeed.enabled(this)) View.GONE else View.VISIBLE
        val apps = catalog.apps
        if (source !== apps) {
            val first = list.firstVisiblePosition
            val top = list.getChildAt(0)?.top ?: 0
            val pinned = board.tiles.flatMap { if (it.simple) listOf(it.id) else it.members }
                .mapNotNullTo(mutableSetOf()) { catalog.find(it)?.statusKey }
            source = apps
            faceIds = board.rules.faceIds(board.tiles)
            entries = apps.filterNot { it.secondary }.distinctBy { it.pkg }.sortedByDescending { it.pkg in pinned }
            filter(search.text.toString().trim())
            list.setSelectionFromTop(first.coerceIn(0, adapter.count), top)
            restorePosition()
        }
    }
    page.refresh = page.status
    page.saveState = {
        pending ?: Bundle().apply {
            putString("query", search.text.toString())
            putInt("position", list.firstVisiblePosition)
            putInt("offset", list.getChildAt(0)?.top ?: 0)
        }
    }
    page.restoreState = { state ->
        if (master.isChecked) {
            search.setText(state.getString("query", ""))
            search.setSelection(search.length())
            pending = state
            restorePosition()
        }
    }
    return page
}
