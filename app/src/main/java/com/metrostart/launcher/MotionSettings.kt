package com.metrostart.launcher

import android.animation.ValueAnimator
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

private val launchStyles by Localized { linkedMapOf(
    "turnstile" to tr("Turnstile 波浪"), "tileFlip" to tr("单块翻转"), "zoom" to tr("网格缩放")
) }
private val pageStyles by Localized { linkedMapOf(
    "turnstile" to tr("Turnstile 逐项"), "turnstilePage" to tr("Turnstile 整页"), "classic" to tr("经典旋转")
) }

/** Uses the actual tile renderer on local artwork. No app or data access. */
private class MotionSample(private val home: HomeActivity) : FrameLayout(home) {
    private val grid = FrameLayout(home)
    private val sample = home.column()
    private val tiles = mutableListOf<TileMotion.Target>()
    private var showResult = false
    private val motion = TileMotion(grid) {
        if (showResult) {
            grid.visibility = INVISIBLE
            sample.visibility = VISIBLE
        }
    }
    private var mode = 0
    private val begin = Runnable {
        if (!isAttachedToWindow || !isShown) return@Runnable
        when (mode) {
            0, 1 -> {
                showResult = mode == 0
                motion.preview(tiles, "4", exit = mode == 0)
            }
            else -> home.animatePage(sample)
        }
    }

    init {
        setBackgroundColor(home.palette.panel)
        clipChildren = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val unit = home.dp(44)
        val gutter = home.dp(3)
        val icons = intArrayOf(R.drawable.g_phone, R.drawable.g_sms, R.drawable.g_web,
            R.drawable.g_mail, R.drawable.g_settings, R.drawable.g_camera,
            R.drawable.g_people, R.drawable.g_music, R.drawable.g_photo)
        icons.forEachIndexed { i, res ->
            val image = home.symbol(res, onAccent = true).apply {
                setBackgroundColor(home.accent)
                pad(10, 10)
            }
            grid.addView(image, LayoutParams(unit - gutter, unit - gutter).apply {
                topMargin = i / 3 * unit
                leftMargin = i % 3 * unit
            })
            tiles.add(TileMotion.Target(image, TileWave.Cell(i % 3, i / 3), i.toString()))
        }
        addView(grid, LayoutParams(unit * 3 - gutter, unit * 3 - gutter, Gravity.CENTER))
        sample.apply {
            setBackgroundColor(home.palette.background)
            pad(13, 8)
            addView(home.label(tr("设置"), 23), FILL, AUTO)
            for (item in listOf(tr("磁贴"), tr("动画"), tr("应用列表"))) {
                addView(home.label(item, 14, if (item == tr("动画")) home.accentInk else home.palette.foreground)
                    .apply { fitLine(10, 14) }, FILL, home.dp(27))
            }
            visibility = INVISIBLE
        }
        addView(sample, LayoutParams(home.dp(166), home.dp(134), Gravity.CENTER))
    }

    fun replay(next: Int) {
        stop()
        mode = next
        grid.visibility = if (mode == 2) INVISIBLE else VISIBLE
        sample.visibility = if (mode == 2) VISIBLE else INVISIBLE
        if (!ValueAnimator.areAnimatorsEnabled()) return
        if (mode == 0) postDelayed(begin, 170L) else begin.run()
    }

    private fun stop() {
        removeCallbacks(begin)
        showResult = false
        motion.finish()
        sample.clearAnimation()
        for (i in 0 until sample.childCount) sample.getChildAt(i).clearAnimation()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }
}

internal fun HomeActivity.motionSettings() {
    val screen = MetroPanel(this, tr("动画"))
    val head = screen.bar
    val scroll = screen.scroll
    val body = screen.body

    val sample = MotionSample(this)
    val tabs = row()
    val choices = mutableListOf<TextView>()
    var current = 0
    fun preview(mode: Int = current) {
        current = mode
        choices.forEachIndexed { index, option ->
            option.isSelected = index == current
            option.setTextColor(if (index == current) accentInk else palette.muted)
        }
        if (!ValueAnimator.areAnimatorsEnabled()) {
            toast(tr("系统已关闭动画"))
            return
        }
        if (sample.parent === body) scroll.scrollTo(0, 0)
        sample.replay(current)
    }
    listOf(tr("启动应用"), tr("回到桌面"), tr("页面切换")).forEachIndexed { i, name ->
        val tab = label(name, 16, if (i == 0) accentInk else palette.muted).apply {
            gravity = Gravity.CENTER
            isSelected = i == 0
            press { preview(i) }
        }
        choices.add(tab)
        tabs.weight(tab, dp(48))
    }
    head.addView(label(tr("预览"), 17, accentInk).apply {
        gravity = Gravity.CENTER
        press { preview() }
    }, dp(60), dp(48))
    if (resources.configuration.screenHeightDp >= 650) {
        screen.addView(sample, 1, LinearLayout.LayoutParams(FILL, dp(158)))
        screen.addView(tabs, 2, LinearLayout.LayoutParams(FILL, AUTO))
    } else {
        body.addView(sample, FILL, dp(158))
        body.addView(tabs, FILL, AUTO)
    }
    sample.setOnClickListener { preview() }

    fun toggle(name: String, key: String, enabled: Boolean = true, changed: (Boolean) -> Unit = {}): Switch {
        val view = Switch(this).apply {
            textSize = 18f
            text = name
            setTextColor(palette.foreground)
            switchPadding = dp(10)
            minimumHeight = dp(51)
            isChecked = prefs.getBoolean(key, enabled)
            setOnCheckedChangeListener { _, on ->
                prefs.edit().putBoolean(key, on).apply()
                changed(on)
            }
        }
        body.addView(view, FILL, AUTO)
        return view
    }
    fun field(name: String, value: String, action: (TextView) -> Unit): View {
        val desc = label(value, 16, accentInk).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            pad(5, 0)
        }
        val line = row().apply {
            minimumHeight = dp(54)
            weight(label(name, 18))
            desc.maxWidth = (resources.displayMetrics.widthPixels * .48f).toInt()
            addView(desc, AUTO, AUTO)
            addView(symbol(R.drawable.g_chev), dp(17), dp(17))
            press { action(desc) }
        }
        body.addView(line, FILL, AUTO)
        return line
    }

    fun style(name: String, key: String, names: Map<String, String>, mode: Int) {
        val keys = names.keys.toList()
        val labels = names.values.toList()
        field(name, names[prefs.getString(key, keys[0])] ?: labels.first()) { desc ->
            choose(name, labels) { i ->
                prefs.edit().putString(key, keys[i]).apply()
                desc.text = labels[i]
                preview(mode)
            }
        }
    }
    fun speed(name: String, key: String, mode: Int? = null): View {
        val rates = listOf(50, 75, 100, 125, 150, 200)
        fun title(pct: Int) = (pct / 100f).toString().removeSuffix(".0") + tr(" 倍")
        return field(name, title(prefs.getInt(key, 100))) { desc ->
            choose(name, rates.map(::title)) { i ->
                prefs.edit().putInt(key, rates[i]).apply()
                desc.text = title(rates[i])
                preview(mode ?: current)
            }
        }
    }

    screen.heading(tr("过渡效果"))
    toggle(tr("打开应用时播放动画"), "launchFlip")
    style(tr("应用启动"), "launchStyle", launchStyles, 0)
    toggle(tr("返回桌面时播放动画"), "returnFlip")
    style(tr("页面切换"), "pageStyle", pageStyles, 2)
    if (!ValueAnimator.areAnimatorsEnabled()) {
        screen.info(tr("系统已移除动画。恢复系统动画后可在这里调整。"))
    } else {
        toggle(tr("减少动态效果"), "reduceMotion", false) { preview() }
        screen.info(tr("减少动态效果时，按压磁贴和长按菜单不再播放动效，启动、返回和页面切换改为淡变。"))
    }

    screen.heading(tr("动画速度"))
    var globalSpeed: View? = null
    val sync = toggle(tr("与系统同步"), "syncMotion") {
        globalSpeed?.visibility = if (it) View.GONE else View.VISIBLE
    }
    globalSpeed = speed(tr("整体速度"), "motionSpeed")
    globalSpeed.visibility = if (sync.isChecked) View.GONE else View.VISIBLE
    speed(tr("应用启动与返回"), "launchSpeed", 0)
    speed(tr("页面切换"), "pageSpeed", 2)
    screen.info(tr("分项速度在整体速度上生效，滚动速度保持不变。"))

    screen.heading(tr("磁贴"))
    field(tr("动态磁贴动画"), liveStyles[prefs.getString("liveStyle", "flip")] ?: tr("翻转")) { desc ->
        livePicker(prefs.getString("liveStyle", "flip") ?: "flip") { next ->
            prefs.edit().putString("liveStyle", next).apply()
            desc.text = liveStyles[next]
            refreshCatalogFaces()
        }
    }
    toggle(tr("按压磁贴时倾斜"), "pressTilt")
    toggle(tr("照片与人脉轮播"), "live") { invalidateFaces() }
    toggle(tr("编辑时轻微摆动"), "editShake")
    toggle(tr("音乐封面动画"), "musicMotion") { invalidateFaces() }
    toggle(tr("天气动画"), "weatherMotion") { invalidateFaces() }
    showPage(screen)
}
