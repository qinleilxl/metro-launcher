package com.metrostart.launcher

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ScrollView
import android.widget.Switch
import android.view.inputmethod.InputMethodManager

internal fun HomeActivity.weatherSettings(fromTile: Boolean = false) {
    if (isDestroyed || isFinishing) return
    if (weather.configured) weatherOptions()
    else weatherApi(fromTile) { weatherOptions() }
}

/** A separate credentials screen, also the first step when a key has never been saved. */
private fun HomeActivity.weatherApi(fromTile: Boolean, verified: () -> Unit) {
    val first = !weather.configured
    val panel = WeatherPanel(this, tr("API 配置"))
    with(panel) {
        body.addView(label(tr("和风天气"), 17, palette.link))
        info(tr("在控制台「设置」复制 API Host，在「项目管理」为自己的项目创建 API KEY 凭据。"))
        val console = label(tr("打开和风控制台 ↗"), 16, palette.link).apply {
            press { external(Intent(Intent.ACTION_VIEW, Uri.parse("https://console.qweather.com/"))) }
        }
        body.addView(console, FILL, dp(42))
        val host = field("API Host", tr("粘贴以 .qweatherapi.com 结尾的域名")).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setText(weather.config.host)
        }
        val secret = field("API Key", if (first) tr("粘贴和风天气 API Key") else tr("已加密保存，留空沿用"), secret = true)
        info(if (!weather.enabled || weather.config.automatic) tr("用公开坐标验证天气实况，无需城市搜索权限。验证通过后，Key 加密保存在本机。")
            else tr("仅在验证成功后更新本机凭据。更换 Host 时需重新填写 Key。"))
        fun verify() {
            if (waiting) return
            busy(tr("正在验证天气实况…"))
            weather.verifyApi(host.text.toString().trim(), secret.text.toString().trim()) { error ->
                if (!dialog.isShowing) return@verifyApi
                if (error != null) showError(error)
                else {
                    finish()
                    verified()
                }
            }
        }
        secret.setOnFocusChangeListener { _, focused ->
            if (focused) dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        secret.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) { verify(); true } else false
        }
        show(if (first) tr("验证并继续") else tr("验证并保存"), ::verify,
            if (first) tr("仅打开本机天气") else null, {
                weather.useLocal()
                finish()
                if (fromTile) {
                    if (catalog.find("weather") != null) open("weather", fromTile = true)
                    else bind("weather", missing = true)
                }
            }) { secret.text.clear() }
    }
}

private fun HomeActivity.weatherOptions() {
    if (isDestroyed || isFinishing) return
    val panel = WeatherPanel(this, tr("天气磁贴"))
    val existing = weather.config
    with(panel) {
        val subtitle = label(weather.status(), 15, palette.link).apply { pad(0, 4) }
        body.addView(subtitle)
        val automatic = Switch(this@weatherOptions).apply {
            text = tr("跟随当前位置")
            textSize = 17f
            setTextColor(palette.foreground)
            isChecked = existing.automatic
        }
        body.addView(automatic, FILL, dp(46))
        val privacy = label(tr("仅在桌面前台获取大致位置，直接向和风查询该坐标的天气。附近地名在本机匹配，定位坐标不保存。"), 14, palette.muted)
        body.addView(privacy)
        val manual = column()
        body.addView(manual)
        val reselect = if (existing.place != null && !existing.automatic) label(tr("重新选区  ›"), 15, palette.link) else null
        val city = field(tr("城市或区县"), tr("名称、拼音或和风城市 ID"), group = manual, action = reselect).apply {
            setText(if (existing.automatic) "" else existing.city)
            setSelection(text.length)
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        manual.addView(label(tr("优先匹配本地城市，未匹配时使用和风城市搜索。"), 14, palette.muted).apply { pad(0, 5) })
        body.addView(label(tr("本地地名 · GeoNames  CC BY 4.0  ↗"), 13, palette.link).apply {
            press { external(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.geonames.org/"))) }
        }, FILL, dp(39))
        existing.place?.let { selected ->
            body.addView(label(tr("上次地区 · ") + selected.caption, 13, palette.muted).apply { pad(0, 5) })
        }
        fun mode() {
            manual.visibility = if (automatic.isChecked) View.GONE else View.VISIBLE
            privacy.visibility = if (automatic.isChecked) View.VISIBLE else View.GONE
            if (automatic.isChecked) hideInput()
        }
        mode()
        var minutes = existing.minutes
        fun intervalTitle(value: Int) = if (value == 30) tr("30 分钟") else (value / 60).toString() + tr(" 小时")
        val interval = label(intervalTitle(minutes) + "  ▾", 16, palette.link).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            press {
                choose(tr("桌面天气刷新间隔"), WeatherPolicy.intervals.map(::intervalTitle)) { index ->
                    minutes = WeatherPolicy.intervals[index]
                    text = intervalTitle(minutes) + "  ▾"
                }
            }
        }
        body.addView(row().apply {
            weight(label(tr("刷新间隔"), 16), dp(48))
            weight(interval, dp(48))
        })
        val air = Switch(this@weatherOptions).apply {
            text = tr("同时查询空气质量")
            textSize = 16f
            setTextColor(palette.foreground)
            isChecked = existing.air
        }
        body.addView(air, FILL, dp(45))
        val api = row().apply {
            weight(label(tr("API 配置"), 17), dp(49))
            addView(label(tr("和风天气  ›"), 16, palette.link))
            press {
                hideInput()
                weatherApi(false) {
                    subtitle.text = weather.status()
                    message(tr("API 配置已更新"))
                }
            }
        }
        body.addView(api)
        if (weather.reading != null) body.addView(label(tr("天气详情和来源  ›"), 16, palette.link).apply {
            press { weather.reading?.let { weatherDetails(it) } }
        }, FILL, dp(40))
        val locationHelp = label(tr("打开定位设置 ↗"), 15, palette.link).apply {
            visibility = View.GONE
            press {
                val intent = if (!weather.hasLocationPermission())
                    Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + packageName))
                else Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                external(intent)
            }
        }
        body.addView(locationHelp, FILL, dp(38))
        fun save(chosen: WeatherPlace? = null, searchAgain: Boolean = false) {
            if (waiting || !dialog.isShowing) return
            val query = city.text.toString().trim()
            val place = chosen ?: existing.place?.takeIf { !existing.automatic && !searchAgain && query == existing.city }
            val input = weather.config.copy(city = query, place = place, air = air.isChecked, minutes = minutes,
                automatic = automatic.isChecked)
            locationHelp.visibility = View.GONE
            busy(if (input.automatic) tr("正在获取当前地区和天气…") else tr("正在更新天气…"))
            weather.verify(input, choose = { candidates ->
                if (dialog.isShowing) {
                    ready()
                    choose(tr("选择地区"), candidates.map { it.caption }) { index -> save(candidates[index]) }
                }
            }) { problem ->
                if (!dialog.isShowing) return@verify
                if (problem != null) {
                    if (input.automatic && weather.needsLocationSetup())
                        locationHelp.visibility = View.VISIBLE
                    showError(problem)
                } else {
                    finish()
                    val data = weather.reading
                    val extra = when {
                        data?.days.isNullOrEmpty() -> tr(" · 预报暂不可用")
                        input.air && data.aqi == null -> tr(" · 空气质量暂不可用")
                        else -> ""
                    }
                    toast(weather.status() + extra)
                }
            }
        }
        automatic.setOnCheckedChangeListener { _, _ ->
            locationHelp.visibility = View.GONE
            mode()
            message(null)
        }
        reselect?.press { save(searchAgain = true) }
        city.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) { save(); true } else false
        }
        weather.failure?.let { showError(it) }
        show(if (weather.enabled) tr("保存并刷新") else tr("开启天气"), { save() }, tr("关闭联网天气并清除 Key"), {
            AlertDialog.Builder(this@weatherOptions).setTitle(tr("关闭联网天气？"))
                .setMessage(tr("将删除已保存的 API Host、Key、地区和天气缓存。天气磁贴仍可打开本机应用。"))
                .setPositiveButton(tr("关闭并清除")) { _, _ -> weather.useLocal(); finish() }
                .setNegativeButton(tr("取消"), null).show()
        })
    }
}

private class WeatherPanel(val home: HomeActivity, title: String) {
    val body = home.column().apply {
        setBackgroundColor(home.palette.background)
        pad(19, 14)
        isFocusableInTouchMode = true
        addView(home.label(title, 30).apply { fitLine(15, 30) }, FILL, home.dp(49))
    }
    val dialog = AlertDialog.Builder(home).setView(ScrollView(home).apply { addView(body) }).create()
    private val status = home.label("", 14).apply {
        visibility = View.GONE
        pad(0, 8)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val submit = home.label("", 17, home.accentText).apply {
        gravity = Gravity.CENTER
        setBackgroundColor(home.accent)
    }
    var waiting = false
        private set

    fun info(text: String) {
        body.addView(home.label(text, 14, home.palette.muted).apply { pad(0, 8); setLineSpacing(home.dp(3).toFloat(), 1f) })
    }
    fun field(title: String, prompt: String, secret: Boolean = false,
              group: android.widget.LinearLayout = body, action: View? = null): EditText {
        val caption = home.label(title, 16).apply { pad(0, 6) }
        if (action == null) group.addView(caption) else group.addView(home.row().apply {
            weight(caption)
            addView(action, AUTO, home.dp(42))
        })
        return EditText(home).apply {
            hint = prompt
            contentDescription = title
            isSingleLine = true
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_NORMAL
            imeOptions = if (secret) EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                else EditorInfo.IME_ACTION_NEXT
            if (secret) transformationMethod = PasswordTransformationMethod.getInstance()
            setBackgroundColor(home.palette.field)
            setTextColor(home.palette.foreground)
            setHintTextColor(home.palette.hint)
            textSize = 16f
            pad(10, 0)
            group.addView(this, FILL, home.dp(46))
        }
    }

    fun message(text: String?, failed: Boolean = false) {
        status.text = text.orEmpty()
        status.setTextColor(if (failed) home.palette.error else home.palette.link)
        status.visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    fun hideInput() {
        home.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(body.windowToken, 0)
    }

    private fun pending(yes: Boolean) {
        waiting = yes
        fun enable(view: View) {
            if (view.isClickable || view is EditText) view.isEnabled = !yes
            if (view is android.view.ViewGroup) for (i in 0 until view.childCount) enable(view.getChildAt(i))
        }
        for (i in 0 until body.childCount) {
            val view = body.getChildAt(i)
            if (view !== actions) enable(view)
        }
        submit.isEnabled = !yes
        submit.setTextColor(if (yes) home.palette.muted else home.accentText)
        submit.setBackgroundColor(if (yes) home.palette.panel else home.accent)
    }

    fun busy(text: String) { hideInput(); pending(true); message(text) }
    fun ready() { pending(false); message(null) }
    fun showError(problem: String) {
        pending(false)
        message(problem, true)
        status.post { status.requestRectangleOnScreen(android.graphics.Rect(0, 0, status.width, status.height)) }
    }
    fun finish() { waiting = false; dialog.dismiss() }

    private val actions = home.row()
    fun show(caption: String, confirm: () -> Unit, option: String?, onOption: () -> Unit, dismiss: () -> Unit = {}) {
        body.addView(status)
        submit.text = caption
        submit.press(confirm)
        actions.weight(home.label(tr("取消"), 17).apply {
            gravity = Gravity.CENTER
            press { dialog.dismiss() }
        }, home.dp(46))
        actions.weight(submit, home.dp(46))
        body.addView(actions.apply { pad(0, 10) })
        if (option != null) body.addView(home.label(option, 16, home.palette.link).apply {
            gravity = Gravity.CENTER
            press(onOption)
        }, FILL, home.dp(42))
        dialog.setOnDismissListener {
            if (waiting) home.weather.cancel()
            dismiss()
        }
        dialog.show()
    }
}

internal fun HomeActivity.weatherDetails(data: WeatherReading) {
    if (isDestroyed || isFinishing) return
    val box = column().apply {
        setBackgroundColor(palette.background)
        pad(19, 14)
    }
    val clock = java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(data.zone)
    val stamp = clock.format(java.time.Instant.ofEpochMilli(data.updatedAt))
    box.addView(label(data.city + "  " + data.temperature + "°  " + data.text, 25))
    box.addView(label((if (weather.stale(data)) tr("缓存 · ") else "") + stamp + tr(" 当地时间"), 14, palette.muted).apply { pad(0, 7) })
    val measures = listOfNotNull(data.feelsLike?.let { tr("体感 ") + it + "°" },
        data.humidity?.let { tr("湿度 ") + it + "%" }, data.windScale?.let { tr("风力 ") + it + tr(" 级") })
    if (measures.isNotEmpty()) box.addView(label(measures.joinToString("   "), 15))
    data.aqi?.let { box.addView(label((data.aqiName ?: "AQI") + "  " + it, 15).apply { pad(0, 5) }) }
    for (day in data.days) {
        box.addView(row().apply {
            weight(label(day.date.format(java.time.format.DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(I18n.locale, "Md"), I18n.locale)), 16, palette.muted), dp(34))
            weight(label(day.text, 16).apply { gravity = Gravity.CENTER }, dp(34))
            weight(label(day.high.toString() + "° / " + day.low + "°", 16).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
            }, dp(34))
        })
    }
    box.addView(label(tr("数据来源 · 和风天气"), 15, palette.link).apply { pad(0, 10) })
    for (credit in data.credits) box.addView(label(credit, 14, palette.muted).apply {
        setTextIsSelectable(true)
        pad(0, 3)
    })
    val detail = AlertDialog.Builder(this).setView(ScrollView(this).apply { addView(box) }).create()
    box.addView(label(tr("完成"), 17).apply { gravity = Gravity.CENTER; press { detail.dismiss() } }, FILL, dp(46))
    detail.show()
}
