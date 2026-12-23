package com.metrostart.launcher

import android.app.AlertDialog
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout

/** The per-app picker returns a stable name to the caller. A tile editor can
 * therefore preview or cancel a pick without changing the global icon pack. */
internal class IconPackPicker(
    private val home: HomeActivity, private val target: AppEntry?, selected: String?
) {
    private val packs = home.catalog.iconPacks
    private val manual = PackIcon.read(selected)

    fun show(chosen: (String?) -> Unit) {
        load({ packs.discover() }) { apps ->
            val selectedPack = manual?.pack ?: packs.active?.source?.pkg
            val dialog = AlertDialog.Builder(home).setTitle(tr("图标包"))
                .setNegativeButton(tr("取消"), null)
            if (target == null) {
                dialog.setNeutralButton(tr("恢复 Metro 样式")) { _, _ ->
                    packs.select(null)
                    chosen(null)
                }
            }
            if (apps.isEmpty()) {
                dialog.setMessage(tr("未找到兼容的图标包。请先在手机上安装图标包。"))
            } else {
                val labels = apps.map { it.label }.toTypedArray()
                dialog.setSingleChoiceItems(labels, apps.indexOfFirst { it.pkg == selectedPack }) { box, index ->
                    box.dismiss()
                    load({ packs.load(apps[index].pkg) }) { pack ->
                        if (pack == null) home.toast(tr("无法读取图标包，请重新选择"))
                        else if (target == null) preview(pack, chosen)
                        else pickIcon(pack, target, chosen)
                    }
                }
            }
            dialog.show()
        }
    }

    private fun <T> load(work: () -> T, ready: (T) -> Unit) {
        val progress = AlertDialog.Builder(home).setMessage(tr("正在读取图标包…"))
            .setNegativeButton(tr("取消"), null).show()
        home.io.execute {
            val result = runCatching { work() }
            home.runOnUiThread {
                if (home.isDestroyed || home.isFinishing || !progress.isShowing) return@runOnUiThread
                progress.dismiss()
                result.fold(ready) { home.toast(tr("无法读取图标包，请重新选择")) }
            }
        }
    }

    private fun preview(pack: InstalledIconPack, chosen: (String?) -> Unit) = with(home) {
        val sample = catalog.apps.asSequence().mapNotNull { pack.match(it) }
            .ifEmpty { pack.index.icons.asSequence() }.distinct().take(5).toList()
        val strip = row().apply {
            gravity = Gravity.CENTER
            setBackgroundColor(accent)
            for (name in sample) {
                val drawable = packs.drawable(PackIcon(pack.source.pkg, name)) ?: continue
                weight(ImageView(home).apply {
                    pad(7, 7)
                    setImageDrawable(drawable)
                }, dp(60))
            }
        }
        if (strip.childCount == 0) {
            toast(tr("无法读取图标包，请重新选择"))
            return@with
        }
        val preview = column().apply {
            pad(18, 12)
            addView(strip, FILL, AUTO)
            addView(label(tr("优先使用图标包，未匹配的应用保留原来的图标。手动选择的图标不受影响。"), 16).apply {
                pad(0, 12)
            }, FILL, AUTO)
        }
        AlertDialog.Builder(home).setTitle(pack.source.label).setView(preview)
            .setNegativeButton(tr("取消"), null)
            .setPositiveButton(tr("使用")) { _, _ ->
                packs.select(pack)
                chosen(null)
            }.show()
    }

    private fun pickIcon(pack: InstalledIconPack, app: AppEntry, chosen: (String?) -> Unit) = with(home) {
        val pkg = pack.source.pkg
        val all = linkedSetOf<String>().apply {
            if (manual != null && manual.pack == pkg && manual.drawable in pack.index.icons) add(manual.drawable)
            pack.match(app)?.let(::add)
            addAll(pack.index.icons)
        }.toList()
        val labels = HashMap<String, String>()
        for (entry in catalog.apps) {
            val name = pack.match(entry) ?: continue
            labels.putIfAbsent(name, entry.title)
        }
        var visible = all
        val adapter = object : BaseAdapter() {
            override fun getCount() = visible.size
            override fun getItem(position: Int) = visible[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, old: View?, parent: ViewGroup): View {
                val name = getItem(position)
                val icon = PackIcon(pkg, name)
                return (old as? PackCell ?: PackCell()).apply { bind(icon, labels[name] ?: name) }
            }
        }
        val grid = GridView(home).apply {
            numColumns = ((resources.displayMetrics.widthPixels - dp(68)) / dp(76)).coerceIn(3, 6)
            verticalSpacing = dp(5)
            horizontalSpacing = dp(5)
            this.adapter = adapter
        }
        val content = column().apply {
            pad(12, 8)
            addView(searchField(tr("搜索图标或应用")).apply {
                setBackgroundColor(palette.field)
                onQuery { term ->
                    visible = if (term.isEmpty()) all else all.filter {
                        it.contains(term, true) || labels[it]?.contains(term, true) == true
                    }
                    adapter.notifyDataSetChanged()
                    grid.setSelection(0)
                }
            }, FILL, dp(45))
            addView(label(tr("没有找到图标，试试应用名称或英文名"), 16).apply {
                grid.emptyView = this
                pad(0, 14)
            }, FILL, AUTO)
            addView(grid, FILL, dp(375))
        }
        val dialog = AlertDialog.Builder(home).setTitle(pack.source.label).setView(content)
            .setNegativeButton(tr("取消"), null).create()
        grid.setOnItemClickListener { _, _, position, _ ->
            val icon = PackIcon(pkg, visible[position])
            if (packs.drawable(icon) != null) {
                dialog.dismiss()
                chosen(icon.key)
            } else toast(tr("无法读取图标包，请重新选择"))
        }
        dialog.show()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    private inner class PackCell : LinearLayout(home) {
        private val image = ImageView(home)
        private val title = home.label("", 12)
        @Volatile private var pending: PackIcon? = null
        init {
            orientation = VERTICAL
            image.pad(7, 7)
            addView(image, FILL, home.dp(60))
            title.gravity = Gravity.CENTER
            title.isSingleLine = true
            title.ellipsize = TextUtils.TruncateAt.END
            addView(title, FILL, home.dp(22))
        }
        fun bind(icon: PackIcon, label: String) {
            val selected = icon == manual
            setBackgroundColor(if (selected) home.accent else home.palette.panel)
            title.setTextColor(if (selected) home.accentText else home.palette.foreground)
            title.text = label
            contentDescription = label + if (selected) tr("，已选择") else ""
            if (pending == icon) return
            pending = icon
            image.setImageDrawable(null)
            home.io.execute {
                if (pending != icon) return@execute
                val drawable = packs.drawable(icon)
                home.runOnUiThread {
                    if (pending == icon && !home.isDestroyed) image.setImageDrawable(drawable)
                }
            }
        }
    }
}
