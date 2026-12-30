package com.metrostart.launcher

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.LauncherActivityInfo
import android.content.res.Resources
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.ExecutorService

internal class SplitApp(
    val info: LauncherActivityInfo, label: String,
    val id: String = info.componentName.flattenToShortString()
) {
    val instance = id.substringBefore('/')
    val copy = AppInstance.secondary(id)
    val title = if (copy) "Ⅱ · $label" else label

    // Both the workspace strip and the picker call this on their app worker.
    // SplitIcon adds the clone badge after drawing the normalized artwork.
    fun loadIcon(resources: Resources): Drawable? = runCatching {
        AppSourceIcon.create(info.getIcon(resources.displayMetrics.densityDpi))
    }.getOrNull()
}

/** One ranking for both layouts. Explicit picks live only for this split session. */
internal class SplitAppOrder(private val prefs: SharedPreferences) {
    private val order = StageStripOrder()
    var recent = emptyList<String>()

    fun select(component: String) = order.select(component)

    fun choices(apps: List<SplitApp>, used: Set<String>): List<SplitApp> {
        val history = if (prefs.getBoolean("drawer.USED", DrawerSection.USED.defaultVisible))
            drawerHistory(prefs) else emptyList()
        return order.rank(apps.filter { it.instance !in used }, recent, history) { it.instance }
    }
}

// A shell-visible profile may have no public badged drawable. Mark the copy
// consistently even in the collapsed icon-only strip.
internal open class SplitIcon(context: Context) : ImageView(context) {
    var copy = false
    private val badge = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!copy) return
        val r = minOf(width - paddingLeft - paddingRight, height - paddingTop - paddingBottom) * .21f
        val cx = width - paddingRight - r * .86f
        val cy = height - paddingBottom - r * .86f
        badge.color = Color.WHITE
        canvas.drawCircle(cx, cy, r, badge)
        badge.color = 0xff111111.toInt()
        canvas.drawCircle(cx, cy, r * .87f, badge)
        badge.color = Color.WHITE
        for (i in 0..1) {
            val x = cx + (i - .5f) * r * .5f
            canvas.drawRect(x - r * .1f, cy - r * .46f, x + r * .1f, cy + r * .46f, badge)
        }
    }
}

/** Inline app picker for empty panes in an ordinary split. */
internal class SplitPicker(
    context: Context, private val worker: ExecutorService, choices: List<SplitApp>,
    pick: (String) -> Unit
) : LinearLayout(context) {
    private var choices = choices
    private var matches = choices
    private val grid = GridView(context)
    private val search = SplitSearchField(context)
    private val empty = context.windowLabel(tr("没有匹配的应用")).apply { gravity = Gravity.CENTER }
    private var densityDpi = resources.configuration.densityDpi
    private var fontScale = resources.configuration.fontScale

    // A task snapshot can arrive after the user starts typing or scrolling.
    // Keep the same search field, keyboard and leading visible app.
    fun show(available: List<SplitApp>) {
        if (choices == available) return
        choices = available
        filter(keepAnchor = true)
    }

    private fun filter(keepAnchor: Boolean) {
        val first = grid.firstVisiblePosition
        val anchor = if (keepAnchor && first > 0) matches.getOrNull(first) else null
        val query = search.text.toString().trim()
        matches = if (query.isEmpty()) choices else choices.filter {
            it.title.contains(query, true) || it.info.componentName.packageName.contains(query, true)
        }
        cells.notifyDataSetChanged()
        grid.setSelection(if (anchor == null) 0 else matches.indexOf(anchor).coerceAtLeast(0))
    }

    override fun onConfigurationChanged(config: android.content.res.Configuration) {
        super.onConfigurationChanged(config)
        if (densityDpi == config.densityDpi && fontScale == config.fontScale) return
        densityDpi = config.densityDpi
        fontScale = config.fontScale
        pad(8, 4)
        empty.fitLine(11, 16)
        search.layoutParams = search.layoutParams.apply { height = context.dp(46) }
        val anchor = grid.firstVisiblePosition
        grid.columnWidth = context.dp(76)
        // Drop cells whose icon bounds and auto-size ranges use the old DPI.
        grid.adapter = cells
        grid.setSelection(anchor)
    }
    private val cells = object : BaseAdapter() {
        override fun getCount() = matches.size
        override fun getItem(index: Int) = matches[index]
        override fun getItemId(index: Int) = index.toLong()

        override fun getView(index: Int, recycled: View?, parent: ViewGroup): View {
            val item = matches[index]
            val cell = recycled as? LinearLayout ?: context.column().apply {
                gravity = Gravity.CENTER
                pad(0, 7)
                addView(SplitIcon(context), context.dp(34), context.dp(34))
                addView(context.windowLabel("").apply {
                    pad(3, 0)
                    gravity = Gravity.CENTER
                    fitLine(10, 13)
                }, FILL, context.dp(24))
            }
            if (cell.tag === item) return cell
            cell.tag = item
            val image = cell.getChildAt(0) as SplitIcon
            image.copy = item.copy
            image.setImageDrawable(null)
            (cell.getChildAt(1) as TextView).text = item.title
            if (!worker.isShutdown) worker.execute {
                val icon = item.loadIcon(context.resources)
                this@SplitPicker.post {
                    if (cell.tag === item) image.setImageDrawable(icon)
                }
            }
            return cell
        }
    }

    init {
        orientation = VERTICAL
        isFocusableInTouchMode = true
        setBackgroundColor(0xff151515.toInt())
        pad(8, 4)
        search.apply {
            setHintTextColor(0xffbbbbbb.toInt())
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    filter(keepAnchor = false)
                }
            })
            setOnEditorActionListener { _, id, _ ->
                if (id == EditorInfo.IME_ACTION_SEARCH && matches.size == 1) {
                    pick(matches.first().id)
                    true
                } else false
            }
        }
        addView(search, FILL, context.dp(46))
        addView(empty, LayoutParams(FILL, 0, 1f))
        grid.contentDescription = tr("选择应用")
        grid.numColumns = GridView.AUTO_FIT
        grid.columnWidth = context.dp(76)
        grid.stretchMode = GridView.STRETCH_COLUMN_WIDTH
        grid.emptyView = empty
        grid.adapter = cells
        grid.setOnItemClickListener { _, cell, index, _ ->
            matches.getOrNull(index)?.takeIf { it === cell.tag }?.let { pick(it.id) }
        }
        addView(grid, LayoutParams(FILL, 0, 1f))
    }
}
