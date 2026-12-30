package com.metrostart.launcher

import android.app.AlertDialog
import android.graphics.Color
import android.net.Uri
import android.text.*
import android.view.*
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*

internal fun HomeActivity.iconLibrary(entry: AppEntry? = null) {
    showPage(IconGallery(this, entry))
}

internal fun HomeActivity.searchField(prompt: String) = EditText(this).apply {
    hint = prompt
    isSingleLine = true
    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    imeOptions = EditorInfo.IME_ACTION_DONE
    textSize = 17f
    setTextColor(palette.foreground)
    setHintTextColor(palette.hint)
    background = null
    pad(5, 0)
    setOnEditorActionListener { v, _, _ ->
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(v.windowToken, 0)
        true
    }
}

internal fun EditText.onQuery(update: (String) -> Unit) {
    addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) = update(s.toString().trim())
    })
}

private fun TextView.oneLine() {
    isSingleLine = true
    ellipsize = TextUtils.TruncateAt.END
}

internal class IconGallery(
    private val home: HomeActivity, private val target: AppEntry?,
    private val selected: String? = target?.let { home.catalog.iconChoice(it) },
    embedded: Boolean = false,
    private val onChoose: ((String?) -> Unit)? = null
) : LinearLayout(home) {
    private val catalog = home.catalog
    private val search = home.searchField(tr("搜索图标或应用"))
    private val categoryStrip = HorizontalScrollView(home)
    private val tabs = home.row()
    private val grid = GridView(home)
    private val info = home.label("", 14, home.palette.muted)
    private val packs = catalog.iconPacks
    private var automatic: Switch? = null
    private var category: String? = null
    private var rows = IconLibrary.all
    private val adapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, old: View?, parent: ViewGroup): View {
            val glyph = getItem(position)
            return (old as? GlyphCell ?: GlyphCell()).apply { bind(glyph) }
        }
    }

    private inner class GlyphCell : FrameLayout(home) {
        private val mark = ImageView(home)
        private val name = home.label("", 13, Color.WHITE)
        private val check = home.symbol(R.drawable.g_tick)
        init {
            setBackgroundColor(home.accent)
            name.oneLine()
            name.setPadding(home.dp(6), 0, home.dp(4), home.dp(2))
            name.setAutoSizeTextTypeUniformWithConfiguration(10, 13, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
            addView(mark, LayoutParams(FILL, FILL))
            addView(name, LayoutParams(FILL, home.dp(22), Gravity.BOTTOM))
            check.setBackgroundColor(home.palette.background)
            check.pad(2, 2)
            addView(check, LayoutParams(home.dp(21), home.dp(21), Gravity.TOP or Gravity.END))
            listOf(mark, name, check).forEach { it.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        }
        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            val w = MeasureSpec.getSize(widthSpec)
            val inset = (w * .22f).toInt()
            val lift = home.dp(7)
            mark.setPadding(inset, inset - lift, inset, inset + lift)
            super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY))
        }
        fun bind(glyph: Glyph) {
            mark.setImageResource(glyphResource(glyph.key))
            name.text = glyph.name
            check.visibility = if (selected == glyph.key) VISIBLE else GONE
            contentDescription = glyph.name + if (selected == glyph.key) tr("，已选择") else ""
        }
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(home.palette.background)
        if (!embedded) pad(13, 0)
        addView(home.row().apply {
            if (!embedded) addView(home.symbol(R.drawable.g_back, tr("返回")).apply {
                pad(8, 8)
                press { leave() }
            }, home.dp(43), home.dp(48))
            weight(home.label(if (target == null) tr("图标库") else tr("更换图标"), 31).apply {
                if (!embedded) pad(6, 0)
                oneLine()
                setAutoSizeTextTypeUniformWithConfiguration(21, 31, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
            })
            if (target == null) {
                addView(Switch(home).apply {
                    automatic = this
                    text = tr("自动匹配")
                    setTextColor(home.palette.foreground)
                    textSize = 15f
                    switchPadding = home.dp(6)
                    isChecked = catalog.automaticIcons
                    setOnCheckedChangeListener { _, on ->
                        catalog.automaticIcons = on
                        home.refreshCatalogFaces()
                        home.toast(if (on) tr("已开启自动匹配") else tr("已关闭自动匹配，保留手动选择"))
                    }
                }, AUTO, home.dp(50))
            }
        }, FILL, home.dp(63))
        if (target != null) {
            addView(home.row().apply {
                addView(ImageView(home).apply {
                    setBackgroundColor(home.accent)
                    pad(5, 5)
                    setImageDrawable(catalog.appIcon(target, true, selected))
                }, home.dp(42), home.dp(42))
                weight(home.label(target.title, 17).apply { oneLine(); pad(9, 0) })
                for ((value, caption) in listOf(null to tr("自动"), IconLibrary.ORIGINAL to tr("原图标"))) {
                    addView(home.label(caption, 15, if (selected == value) home.accentInk else home.palette.foreground).apply {
                        gravity = Gravity.CENTER
                        oneLine()
                        setAutoSizeTextTypeUniformWithConfiguration(10, 15, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                        contentDescription = caption + if (selected == value) tr("，已选择") else ""
                        press { save(target, value) }
                    }, home.dp(if (value == null) 50 else 63), home.dp(47))
                }
            }, FILL, home.dp(57))
            addView(home.row().apply {
                fun option(title: String, active: Boolean, action: () -> Unit) {
                    weight(home.label(title, 17, if (active) home.accentText else home.accentInk).apply {
                        gravity = Gravity.CENTER
                        oneLine()
                        setAutoSizeTextTypeUniformWithConfiguration(11, 17, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                        setBackgroundColor(if (active) home.accent else home.palette.panel)
                        isSelected = active
                        press(action)
                    }, home.dp(48))
                }
                option(tr("自定义图片"), ArtworkKey.icon(selected)) { home.pickArtwork(PICK_ICON) }
                addView(Space(home), home.dp(6), 1)
                option(tr("分层图标"), selected == IconLibrary.FOREGROUND) { previewForeground(target) }
                addView(Space(home), home.dp(6), 1)
                option(tr("图标包"), PackIcon.read(selected) != null) {
                    home.hideKeyboard()
                    IconPackPicker(home, target, selected).show { value -> save(target, value) }
                }
                setPadding(0, 0, 0, home.dp(8))
            }, FILL, AUTO)
        } else {
            val status = home.label("", 16, home.accentInk).apply { oneLine() }
            fun showActive() {
                status.text = packs.active?.source?.label ?: tr("Metro 图标库")
            }
            showActive()
            addView(home.row().apply {
                addView(home.label(tr("图标包"), 18).apply { setPadding(0, 0, home.dp(14), 0) })
                weight(status.apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL })
                addView(home.symbol(R.drawable.g_chev).apply { pad(6, 6) }, home.dp(29), home.dp(29))
                press {
                    home.hideKeyboard()
                    IconPackPicker(home, null, null).show {
                        if (packs.active != null) automatic?.isChecked = true
                        showActive()
                    }
                }
            }, FILL, home.dp(48))
            val size = home.label("", 16, home.accentInk).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                fitLine(11, 16)
            }
            fun showSize() { size.text = tr("原始应用图标") + " · " + catalog.appIconScale + "%" }
            showSize()
            addView(home.row().apply {
                addView(home.label(tr("图标大小"), 18).apply { setPadding(0, 0, home.dp(14), 0) })
                weight(size)
                addView(home.symbol(R.drawable.g_chev).apply { pad(6, 6) }, home.dp(29), home.dp(29))
                press {
                    home.hideKeyboard()
                    home.appIconSizeDialog { showSize() }
                }
            }, FILL, home.dp(48))
            addView(home.label(tr("选择应用，设置自定义图片或分层图标  ›"), 16, home.accentInk).apply {
                minimumHeight = home.dp(48)
                press { pickApp(null) }
            }, FILL, AUTO)
        }
        val clear = home.symbol(R.drawable.g_close, tr("清空搜索")).apply {
            pad(11, 11); visibility = INVISIBLE
            press { search.setText("") }
        }
        addView(home.row().apply {
            setBackgroundColor(home.palette.field)
            addView(home.symbol(R.drawable.g_find).apply { pad(9, 9) }, home.dp(39), home.dp(39))
            weight(search, home.dp(44))
            addView(clear, home.dp(42), home.dp(42))
        }, FILL, home.dp(44))
        categoryStrip.apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
            addView(tabs, FrameLayout.LayoutParams(AUTO, FILL))
        }
        addView(categoryStrip, FILL, home.dp(49))
        for (title in listOf(tr("全部")) + IconLibrary.categories) {
            val tab = home.label(title, 20).apply {
                val left = if (tabs.childCount == 0) 0 else home.dp(11)
                setPadding(left, 0, home.dp(11), 0)
                minimumWidth = home.dp(48)
                press {
                    category = title.takeUnless { it == tr("全部") }
                    home.hideKeyboard()
                    search.clearFocus()
                    if (search.text.isEmpty()) refresh() else search.setText("")
                    if (x < categoryStrip.scrollX) categoryStrip.smoothScrollTo(x.toInt(), 0)
                    else if (right > categoryStrip.scrollX + categoryStrip.width)
                        categoryStrip.smoothScrollTo(right - categoryStrip.width, 0)
                }
            }
            tabs.addView(tab, AUTO, FILL)
        }
        search.onQuery { term ->
            clear.visibility = if (term.isEmpty()) INVISIBLE else VISIBLE
            if (term.isNotEmpty()) {
                category = null
                categoryStrip.scrollTo(0, 0)
            }
            refresh()
        }
        info.setPadding(0, 0, 0, home.dp(8))
        addView(info, FILL, home.dp(30))
        val gap = home.dp(6)
        if (embedded) {
            grid.numColumns = GridView.AUTO_FIT
            grid.columnWidth = home.dp(82)
        } else grid.numColumns = ((resources.displayMetrics.widthPixels - home.dp(20)) / home.dp(83)).coerceIn(3, 6)
        grid.horizontalSpacing = gap
        grid.verticalSpacing = gap
        grid.stretchMode = GridView.STRETCH_COLUMN_WIDTH
        grid.isVerticalScrollBarEnabled = false
        grid.setPadding(0, 0, 0, home.dp(14))
        grid.clipToPadding = false
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, index, _ ->
            val icon = rows[index]
            if (target != null) save(target, icon.key) else pickApp(icon)
        }
        grid.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScroll(v: AbsListView, first: Int, count: Int, total: Int) {}
            override fun onScrollStateChanged(v: AbsListView, state: Int) {
                if (state == AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL && search.hasFocus()) {
                    home.hideKeyboard()
                    search.clearFocus()
                }
            }
        })
        addView(grid, LayoutParams(FILL, 0, 1f))
        refresh()
    }

    private fun refresh() {
        val query = search.text.toString().trim()
        val installed = if (query.isEmpty()) emptySet() else catalog.apps.filter {
            it.title.contains(query, true) || it.sort.contains(query, true)
        }.mapTo(HashSet()) { it.pkg }
        rows = IconLibrary.all.filter {
            (category == null || category == it.category) &&
                (it.matches(query) || (installed.isNotEmpty() && it.packages.split(' ').any(installed::contains)))
        }
        for (i in 0 until tabs.childCount) {
            val tab = tabs.getChildAt(i) as TextView
            val active = tab.text == (category ?: tr("全部"))
            tab.isSelected = active
            tab.setTextColor(if (active) home.accentInk else home.palette.muted)
        }
        info.text = if (rows.isEmpty()) tr("没有找到图标，试试应用名称或英文名") else
            tr("{0} 个图标  ·  ", rows.size) + if (target == null) tr("点选图标后指定应用") else tr("点选即可更换")
        adapter.notifyDataSetChanged()
        grid.setSelection(0)
    }

    fun importIcon(uri: Uri) {
        val app = target ?: return
        home.editArtwork(this, uri) { save(app, it.file) }
    }

    private fun previewForeground(app: AppEntry) {
        val layer = catalog.foreground(app)
        if (layer == null) {
            AlertDialog.Builder(home).setTitle(tr("分层图标"))
                .setMessage(tr("这个应用没有可单独显示的前景层。可选择自定义图片或 Metro 图标，当前图标保持不变。"))
                .setPositiveButton(tr("知道了"), null).show()
            return
        }
        val preview = home.row().apply {
            pad(18, 12)
            for ((label, icon) in listOf(tr("原图标") to catalog.sourceIcon(app, true), tr("仅前景") to layer)) {
                weight(home.column().apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    addView(ImageView(home).apply {
                        setBackgroundColor(home.accent)
                        pad(14, 14)
                        setImageDrawable(icon)
                    }, home.dp(92), home.dp(92))
                    addView(home.label(label, 16).apply { gravity = Gravity.CENTER; pad(0, 8) })
                })
            }
        }
        AlertDialog.Builder(home).setTitle(tr("分层图标")).setView(preview)
            .setPositiveButton(tr("使用前景")) { _, _ -> save(app, IconLibrary.FOREGROUND) }
            .setNegativeButton(tr("取消"), null).show()
    }

    private fun save(app: AppEntry, value: String?) {
        if (onChoose != null) {
            onChoose.invoke(value)
            home.closePage()
            return
        }
        catalog.chooseIcon(app, value)
        home.refreshCatalogFaces()
        if (target != null) home.closePage() else home.artwork.prune()
        home.toast(app.title + when (value) {
            null -> tr(" 已恢复默认设置")
            IconLibrary.ORIGINAL -> tr(" 已使用原图标")
            else -> tr(" 已更换图标")
        })
    }

    private fun pickApp(glyph: Glyph?) {
        home.hideKeyboard()
        search.clearFocus()
        val layout = home.column().apply {
            setBackgroundColor(home.palette.background)
            pad(14, 10)
            isFocusableInTouchMode = true
        }
        val filter = home.searchField(tr("搜索要更换图标的应用"))
        val list = ListView(home).apply { divider = null }
        val all = catalog.apps.distinctBy { it.statusKey }
        var entries = all
        val adapter = object : BaseAdapter() {
            override fun getCount() = entries.size
            override fun getItem(i: Int) = entries[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, old: View?, parent: ViewGroup): View {
                val entry = entries[i]
                val line = old as? LinearLayout ?: home.row().apply {
                    pad(0, 6)
                    addView(ImageView(home).apply { setBackgroundColor(home.accent); pad(4, 4) }, home.dp(40), home.dp(40))
                    weight(home.label("", 17).apply { oneLine(); pad(12, 0) })
                }
                (line.getChildAt(0) as ImageView).setImageDrawable(catalog.icon(entry))
                (line.getChildAt(1) as TextView).text = entry.title
                return line
            }
        }
        if (glyph != null) layout.addView(home.row().apply {
            addView(home.symbol(glyphResource(glyph.key), onAccent = true).apply { setBackgroundColor(home.accent); pad(6, 6) },
                home.dp(44), home.dp(44))
            weight(home.label(tr("将「{0}」用于", glyph.name), 18).apply { pad(10, 0) })
        }, FILL, home.dp(56)) else layout.addView(home.label(tr("选择应用"), 21), FILL, home.dp(48))
        layout.addView(filter.apply { setBackgroundColor(home.palette.field) }, FILL, home.dp(44))
        layout.addView(home.label(tr("没有匹配的应用"), 16, home.palette.muted).apply { list.emptyView = this; pad(0, 16) })
        layout.addView(list, FILL, home.dp(350))
        list.adapter = adapter
        filter.onQuery { q ->
            entries = all.filter { it.title.contains(q, true) || it.pkg.contains(q, true) ||
                it.sort.contains(q, true) || (it.secondary && q == tr("分身")) }
            adapter.notifyDataSetChanged()
            list.setSelection(0)
        }
        val dialog = AlertDialog.Builder(home).setView(layout).setNegativeButton(tr("取消"), null).create()
        list.setOnItemClickListener { _, _, i, _ ->
            dialog.dismiss()
            if (glyph == null) home.iconLibrary(entries[i]) else save(entries[i], glyph.key)
        }
        dialog.show()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    private fun leave() {
        home.closePage()
    }
    fun back() {
        if (search.hasFocus() || search.text.isNotEmpty()) {
            home.hideKeyboard()
            search.setText("")
            search.clearFocus()
        } else leave()
    }
}
