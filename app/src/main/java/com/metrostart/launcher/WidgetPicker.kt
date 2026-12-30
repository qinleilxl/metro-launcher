package com.metrostart.launcher

import android.appwidget.AppWidgetProviderInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*

private typealias WidgetGroup = WidgetIndex.Group<AppWidgetProviderInfo>

internal class WidgetPicker(private val a: HomeActivity, private val add: (AppWidgetProviderInfo) -> Unit) {
    private val page = MetroPanel(a, tr("添加小组件"))
    private val field = a.searchField(tr("搜索应用或小组件"))
    private val summary = a.label(tr("正在读取小组件…"), 15, a.accentInk)
    private val list = ExpandableListView(a)
    private val pm = a.packageManager
    private val sizes = mutableMapOf<AppWidgetProviderInfo, String>()
    private val images = LruCache<String, Bitmap>(40)

    fun show(load: () -> List<AppWidgetProviderInfo>) {
        page.search(field)
        page.removeView(page.scroll)
        summary.pad(0, 12)
        summary.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        page.addView(summary, FILL, AUTO)
        page.addView(list, LinearLayout.LayoutParams(FILL, 0, 1f))
        list.setGroupIndicator(null)
        list.setChildIndicator(null)
        list.divider = null
        list.setOnGroupClickListener { _, _, _, _ -> a.hideKeyboard(); false }
        list.setOnChildClickListener { _, _, group, child, _ ->
            val item = (list.expandableListAdapter as Choices).getChild(group, child)
            a.hideKeyboard()
            page.requestFocus()
            add(item.provider)
            true
        }
        a.showPage(page)
        a.io.execute {
            val index = runCatching {
                WidgetIndex(load(), { it.provider.packageName }, { pkg ->
                    runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }
                        .getOrDefault(pkg)
                }, { info -> runCatching { info.loadLabel(pm).orEmpty() }.getOrDefault("") })
            }.getOrNull()
            a.runOnUiThread {
                if (!page.isAttachedToWindow) return@runOnUiThread
                if (index == null) summary.text = tr("暂时无法读取小组件，请稍后重试")
                else display(index)
            }
        }
    }

    private fun display(index: WidgetIndex<AppWidgetProviderInfo>) {
        val all = index.find("")
        if (all.isEmpty()) {
            summary.text = tr("没有可添加的桌面小组件")
            return
        }
        // Search expands its own results without disturbing the browsing position.
        var searching = false
        var expanded = if (all.size == 1) listOf(0) else emptyList()
        var position = 0
        var offset = 0
        fun filter(query: String) {
            if (!searching && query.isNotEmpty() && list.expandableListAdapter != null) {
                expanded = all.indices.filter(list::isGroupExpanded)
                position = list.firstVisiblePosition
                offset = list.getChildAt(0)?.top ?: 0
            }
            searching = query.isNotEmpty()
            val groups = index.find(query)
            summary.text = if (groups.isEmpty()) tr("没有匹配的小组件，试试其他名称")
                else tr("{0} 个应用  ·  {1} 个小组件", groups.size, groups.sumOf { it.items.size })
            list.setAdapter(Choices(groups))
            if (searching) groups.indices.forEach { list.expandGroup(it) }
            else {
                expanded.forEach { list.expandGroup(it) }
                list.setSelectionFromTop(position, offset)
            }
        }
        field.onQuery(::filter)
        filter(field.text.toString().trim())
    }

    private inner class Choices(val groups: List<WidgetGroup>) : BaseExpandableListAdapter() {
        override fun getGroupCount() = groups.size
        override fun getGroup(group: Int) = groups[group]
        override fun getChildrenCount(group: Int) = groups[group].items.size
        override fun getChild(group: Int, child: Int) = groups[group].items[child]
        override fun getGroupId(group: Int) = group.toLong()
        override fun getChildId(group: Int, child: Int) = child.toLong()
        override fun isChildSelectable(group: Int, child: Int) = true
        override fun hasStableIds() = false

        override fun getGroupView(group: Int, open: Boolean, recycled: View?, parent: ViewGroup): View {
            val app = getGroup(group)
            return (recycled as? Header ?: Header()).apply {
                name.text = app.title
                count.text = tr("{0} 个", app.items.size)
                arrow.rotation = if (open) 90f else 0f
                image(icon, app.pkg, 40) { AppSourceIcon.create(pm.getApplicationIcon(app.pkg)) }
            }
        }

        override fun getChildView(group: Int, child: Int, last: Boolean, recycled: View?, parent: ViewGroup): View {
            val item = getChild(group, child)
            val info = item.provider
            return (recycled as? Option ?: Option()).apply {
                name.text = item.title
                span.text = sizes.getOrPut(info) {
                    runCatching {
                        val tile = Tile("widget", WidgetLayout(a, info).size)
                        "${tile.cols} × ${tile.rows}"
                    }.getOrDefault("")
                }
                image(preview, info.provider.flattenToString(), 88) {
                    if (info.previewImage == 0) null else info.loadPreviewImage(a, 0)
                }
            }
        }
    }

    private inner class Header : LinearLayout(a) {
        val icon = ImageView(a)
        val name = a.label("", 19)
        val count = a.label("", 15, a.palette.muted)
        val arrow = a.symbol(R.drawable.g_chev)
        init {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = a.dp(62)
            addView(icon, a.dp(40), a.dp(40))
            weight(name.apply { pad(12, 6); maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
            addView(count)
            addView(arrow.apply { pad(4, 4) }, a.dp(28), a.dp(28))
        }
    }

    private inner class Option : LinearLayout(a) {
        val preview = ImageView(a)
        val name = a.label("", 17)
        val span = a.label("", 15, a.accentInk)
        init {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(a.palette.panel)
            pad(8, 9)
            addView(preview, a.dp(88), a.dp(60))
            weight(a.column().apply {
                pad(12, 0)
                addView(name.apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
                addView(span)
            })
            addView(a.symbol(R.drawable.g_plus), a.dp(21), a.dp(21))
        }
    }

    /** Only load static artwork supplied by the app. Browsing never allocates a widget ID. */
    private fun image(view: ImageView, key: String, dp: Int, source: () -> Drawable?) {
        if (view.tag == key) return
        view.tag = key
        view.clearColorFilter()
        images.get(key)?.let { view.setImageBitmap(it); return }
        view.setImageResource(R.drawable.g_widget)
        view.setColorFilter(a.palette.muted)
        view.scaleType = ImageView.ScaleType.CENTER_INSIDE
        val limit = a.dp(dp)
        a.io.execute {
            val bitmap = runCatching {
                val art = source() ?: return@execute
                val w = art.intrinsicWidth.coerceAtLeast(1)
                val h = art.intrinsicHeight.coerceAtLeast(1)
                val scale = limit.toFloat() / maxOf(w, h)
                val result = Bitmap.createBitmap(maxOf(1, (w * scale).toInt()), maxOf(1, (h * scale).toInt()),
                    Bitmap.Config.ARGB_8888)
                art.setBounds(0, 0, result.width, result.height)
                art.draw(Canvas(result))
                result
            }.getOrNull() ?: return@execute
            images.put(key, bitmap)
            a.runOnUiThread {
                if (page.isAttachedToWindow && view.tag == key) {
                    view.clearColorFilter()
                    view.setImageBitmap(bitmap)
                }
            }
        }
    }
}
