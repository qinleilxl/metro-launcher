package com.metrostart.launcher

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.ProgressBar
import android.widget.Switch
import kotlin.concurrent.thread

internal const val PICK_LANGUAGE = 757

internal fun HomeActivity.languageCaption(): String {
    val active = LanguagePacks.name(I18n.locale.toLanguageTag())
    return if (LanguagePacks.selection(this) == LanguagePacks.SYSTEM) tr("跟随系统 · {0}", active) else active
}

// Keep a single transfer across a rotation. Only the currently attached language
// panel may switch languages, so leaving this page won't interrupt other edits.
private object PackTransfer {
    var busy = false
        private set
    var listener: ((String?) -> Unit)? = null

    fun start(home: HomeActivity, tag: String? = null, uri: Uri? = null) {
        if (busy) return
        val updating = tag != null && LanguagePacks.version(home, tag) != null
        busy = true
        listener?.invoke(null)
        val app = home.applicationContext
        thread(name = "MetroLanguagePack") {
            val result = runCatching { LanguagePacks.install(app, tag, uri) }
            Handler(Looper.getMainLooper()).post {
                busy = false
                val installed = result.getOrNull()
                if (installed == null) {
                    app.toast(when {
                        uri != null -> tr("导入失败，请选择与此版本匹配的语言包")
                        result.exceptionOrNull() is IllegalArgumentException ||
                            result.exceptionOrNull() is NoSuchElementException -> tr("语言包校验失败，请重新下载")
                        else -> tr("下载失败，请检查网络后重试，或从文件导入")
                    })
                } else if (listener == null) app.toast(tr("已安装 {0}", LanguagePacks.name(installed)))
                // Updating a pack must not turn off "Follow system" or change
                // the selected language when updating an inactive pack.
                listener?.invoke(if (updating && installed != null) LanguagePacks.selection(app) else installed)
            }
        }
    }
}

internal fun HomeActivity.importLanguagePack(uri: Uri) = PackTransfer.start(this, uri = uri)

internal fun HomeActivity.languageSettings(restoreY: Int? = null) {
    val panel = MetroPanel(this, tr("语言"))
    panel.tag = "languages"
    panel.scroll.tag = "settingsScroll"

    fun chooseLanguage(tag: String) {
        if (PackTransfer.busy || isDestroyed || isFinishing) return
        LanguagePacks.select(this, tag)
        recreate()
    }
    fun remove(tag: String) {
        val msg = if (I18n.locale.toLanguageTag() == tag) {
            val next = if (LanguagePacks.selection(this) == LanguagePacks.SYSTEM && tag != "zh-Hant")
                LanguagePacks.ENGLISH else LanguagePacks.BUILTIN
            tr("删除后将使用{0}。", LanguagePacks.name(next))
        } else ""
        AlertDialog.Builder(this).setTitle(tr("删除 {0} 语言包？", LanguagePacks.name(tag)))
            .apply { if (msg.isNotEmpty()) setMessage(msg) }
            .setNegativeButton(tr("取消"), null)
            .setPositiveButton(tr("删除")) { _, _ ->
                if (LanguagePacks.remove(this, tag)) recreate() else toast(tr("无法删除语言包"))
            }.show()
    }
    fun option(tag: String, title: String, detail: String, installed: Boolean, update: Boolean = false) {
        val selected = LanguagePacks.selection(this) == tag
        val line = row().apply {
            minimumHeight = dp(62)
            if (selected) addView(symbol(R.drawable.g_tick).apply { setColorFilter(accentInk) }, dp(21), dp(21))
            else addView(View(this@languageSettings), dp(21), 1)
            weight(column().apply {
                pad(12, 8)
                addView(label(title, 20, if (selected) accentInk else palette.foreground))
                addView(label(detail, 14, palette.muted))
                isSelected = selected
                if (!PackTransfer.busy) press {
                    if (!installed) PackTransfer.start(this@languageSettings, tag)
                    else if (!selected) chooseLanguage(tag)
                }
            })
            if (update) {
                // v1 has no translation for an update action. Keep the visible
                // label and accessibility description readable in v1 too.
                val latest = "v${PackSource.LATEST}"
                addView(label("↓ $latest", 16, palette.link).apply {
                    gravity = Gravity.CENTER
                    contentDescription = tr("下载") + " " + title + " " + tr("语言包") + " " + latest
                    if (!PackTransfer.busy) press { PackTransfer.start(this@languageSettings, tag) }
                }, dp(56), dp(50))
            }
            if (installed && tag in LanguageIndex.packs) {
                addView(label(tr("删除"), 15, palette.link).apply {
                    gravity = Gravity.CENTER
                    contentDescription = tr("删除 {0} 语言包", title)
                    pad(8, 0)
                    minimumWidth = dp(52)
                    if (!PackTransfer.busy) press { remove(tag) }
                }, AUTO, dp(50))
            }
        }
        panel.body.addView(line, FILL, AUTO)
    }
    fun render() {
        panel.body.removeAllViews()
        val active = LanguagePacks.name(I18n.locale.toLanguageTag())
        option(LanguagePacks.SYSTEM, tr("跟随系统"), tr("当前使用 {0}", active), true)
        option(LanguagePacks.BUILTIN, LanguagePacks.name(LanguagePacks.BUILTIN), tr("内置"), true)
        option(LanguagePacks.ENGLISH, LanguagePacks.name(LanguagePacks.ENGLISH), tr("内置"), true)
        panel.heading(tr("语言包"))
        panel.body.addView(Switch(this).apply {
            text = tr("自动更新当前语言包")
            isChecked = LanguagePacks.automatic(this@languageSettings)
            textSize = 18f
            setTextColor(palette.foreground)
            minimumHeight = dp(48)
            switchPadding = dp(12)
            setOnCheckedChangeListener { _, enabled ->
                LanguagePacks.setAutomatic(this@languageSettings, enabled)
            }
        }, FILL, AUTO)
        if (PackTransfer.busy) {
            panel.body.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                isIndeterminate = true
            }, FILL, dp(12))
            panel.info(tr("正在安装语言包…"))
        } else panel.info(tr("点按语言即可从 GitHub 下载。自动更新只检查正在使用的语言包，失败时继续使用旧版。"))
        for (tag in LanguageIndex.packs.keys) {
            val version = LanguagePacks.version(this, tag)
            val detail = if (version == null) tr("下载并使用") else tr("已安装") + " v$version"
            option(tag, LanguagePacks.name(tag), detail, version != null,
                update = version != null && version < PackSource.LATEST)
        }
        if (!PackTransfer.busy) {
            panel.entry(tr("导入并使用语言包"), tr("选择本版本的 JSON 文件"), R.drawable.g_files) {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*")
                runCatching { startActivityForResult(intent, PICK_LANGUAGE) }
                    .onFailure { toast(tr("无法打开文件选择器")) }
            }
        }
    }
    val listener: (String?) -> Unit = { tag -> if (tag != null) chooseLanguage(tag) else render() }
    panel.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) { PackTransfer.listener = listener }
        override fun onViewDetachedFromWindow(v: View) {
            if (PackTransfer.listener === listener) PackTransfer.listener = null
        }
    })
    panel.refresh = ::render
    showPage(panel, animate = restoreY == null)
    if (restoreY != null) panel.scroll.post { panel.scroll.scrollTo(0, restoreY) }
}
