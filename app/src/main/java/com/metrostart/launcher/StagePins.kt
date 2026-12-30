package com.metrostart.launcher

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal object StagePins {
    const val EXTRA = "window.workspace"
    const val TILE = "window.workspace.tile"
    private const val PENDING = "workspace.pins"
    private const val UPDATES = "workspace.updates"

    fun encode(workspace: StagePreset): JSONArray = JSONArray()
        .put(JSONArray(workspace.apps)).put(workspace.railWidth.toDouble()).put(workspace.railPosition.toDouble())
        .put(workspace.railOnRight)

    fun decode(value: JSONArray?): StagePreset? = runCatching {
        val data = requireNotNull(value)
        val apps = data.getJSONArray(0)
        require(apps.length() in 1..WindowSizing.MAX_WINDOWS)
        StagePreset(List(apps.length()) { apps.getString(it) },
            data.getDouble(1).toFloat(), data.getDouble(2).toFloat(), data.optBoolean(3, false))
    }.getOrNull()

    // Home owns board history, the different fold layouts and scroll positions. Leave
    // a durable pin request for it instead of starting HOME over a live workspace.
    private fun pending(prefs: SharedPreferences) =
        runCatching { JSONArray(prefs.getString(PENDING, "[]")) }.getOrElse { JSONArray() }

    private fun additions(prefs: SharedPreferences): List<Tile> {
        val queue = pending(prefs)
        return (0 until queue.length()).mapNotNull { n ->
            val row = queue.optJSONArray(n) ?: return@mapNotNull null
            val preset = decode(row.optJSONArray(2)) ?: return@mapNotNull null
            preset.tile(row.optString(0), row.optString(1))
        }
    }

    private fun updates(prefs: SharedPreferences) =
        runCatching { JSONObject(prefs.getString(UPDATES, null) ?: "{}") }.getOrElse { JSONObject() }

    private fun edits(prefs: SharedPreferences): Map<String, StagePreset> {
        val changes = updates(prefs)
        return changes.keys().asSequence().mapNotNull { id ->
            decode(changes.optJSONArray(id))?.let { id to it }
        }.toMap()
    }

    fun update(prefs: SharedPreferences, id: String, preset: StagePreset) {
        val changes = updates(prefs).put(id, encode(preset))
        prefs.edit().putString(UPDATES, changes.toString()).apply()
    }

    // The same named combination is already pinned under its original UUID.
    // Bind to that UUID immediately so edits before returning home follow it.
    private fun existing(prefs: SharedPreferences, preset: StagePreset, title: String): String? {
        val saved = BoardLayout.entries.firstNotNullOfOrNull { prefs.getString(it.key, null) }
        val rows = runCatching { JSONArray(saved ?: "[]") }.getOrElse { JSONArray() }
        val tiles = (0 until rows.length()).mapNotNull { i ->
            val row = rows.optJSONArray(i) ?: return@mapNotNull null
            val id = row.optString(0)
            if (!id.startsWith("workspace:")) return@mapNotNull null
            Tile(id, title = row.optString(5), workspace = decode(row.optJSONArray(4)))
        }
        return StagePreset.update(tiles + additions(prefs), edits(prefs))
            .find { it.title == title && it.workspace?.apps == preset.apps }?.id
    }

    fun pin(context: Context, preset: StagePreset, title: String): String {
        val prefs = context.getSharedPreferences("metro.v1", Context.MODE_PRIVATE)
        context.toast(tr("已固定") + " · " + title)
        existing(prefs, preset, title)?.let { id ->
            update(prefs, id, preset)
            return id
        }
        val id = UUID.randomUUID().toString()
        val request = JSONArray().put(id).put(title).put(encode(preset))
        prefs.edit().putString(PENDING, pending(prefs).put(request).toString()).apply()
        return preset.tile(id, title).id
    }

    fun clearPending(prefs: SharedPreferences) = prefs.edit().remove(PENDING).remove(UPDATES).apply()

    fun applyPending(prefs: SharedPreferences, board: Board) {
        if (!prefs.contains(PENDING) && !prefs.contains(UPDATES)) return
        board.pinWorkspaces(additions(prefs))
        board.updateWorkspaces(edits(prefs))
        clearPending(prefs)
    }
}

/** Keep the same EditText, selection and input connection when the device folds. */
internal class StageNameDialog(private val host: Activity) : Dialog(host) {
    fun fitWidth(available: Int = host.window.decorView.width) {
        if (available <= 0) return
        val width = minOf(host.dp(432), (available - host.dp(32)).coerceAtLeast(1))
        if (window?.attributes?.width != width) window?.setLayout(width, AUTO)
    }
}

@Suppress("DEPRECATION")
internal fun Activity.workspaceNameDialog(
    names: List<String>, title: String? = null, save: (String) -> Unit
): StageNameDialog {
    val dialog = StageNameDialog(this)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val suggested = names.take(2).joinToString(" + ") + if (names.size > 2) " +${names.size - 2}" else ""
    val fallback = suggested.take(40).trimEnd { it.isHighSurrogate() || it.isWhitespace() }
    val action = if (title == null) tr("固定到开始屏幕") else tr("保存")
    val input = EditText(this).apply {
        setSingleLine()
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        hint = tr("磁贴名称")
        filters = arrayOf(InputFilter.LengthFilter(40))
        setBackgroundColor(0xff303030.toInt())
        setTextColor(Color.WHITE)
        setHintTextColor(Color.LTGRAY)
        textSize = 18f
        pad(10, 8)
        minimumHeight = dp(48)
        setText(title ?: fallback)
        setSelectAllOnFocus(true)
    }
    fun confirm() {
        if (!dialog.isShowing) return
        val name = input.text.toString().trim().ifBlank { fallback }
        dialog.dismiss()
        save(name)
    }
    input.setOnEditorActionListener { _, event, _ ->
        if (event != EditorInfo.IME_ACTION_DONE) false else { confirm(); true }
    }
    val header = column().apply {
        addView(TextView(context).apply {
            text = tr("磁贴名称")
            textSize = 26f
            setTextColor(Color.WHITE)
        }, FILL, AUTO)
        addView(TextView(context).apply {
            text = names.joinToString("  ·  ")
            setTextColor(0xffcdcdcd.toInt())
            textSize = 15f
            pad(0, 12)
        }, FILL, AUTO)
    }
    val buttons = row().apply {
        setPadding(0, dp(16), 0, 0)
        weight(windowLabel(tr("取消")).apply {
            gravity = Gravity.CENTER
            press { dialog.dismiss() }
        }, dp(46))
        weight(windowLabel(action).apply {
            gravity = Gravity.CENTER
            setBackgroundColor(windowAccent)
            setTextColor(if (Color.luminance(windowAccent) > .34f) Color.BLACK else Color.WHITE)
            press(::confirm)
        }, dp(46))
    }
    val body = column().apply {
        isFocusableInTouchMode = true
        setBackgroundColor(0xff171717.toInt())
        pad(18, 15)
        gravity = Gravity.CENTER_VERTICAL
        addView(header, FILL, AUTO)
        addView(input, FILL, AUTO)
        addView(buttons, FILL, AUTO)
        requestFocus()
    }
    dialog.setContentView(object : ScrollView(this) {
        init { addView(body, FILL, AUTO) }
        override fun onMeasure(w: Int, h: Int) {
            // Leave both actions reachable next to the name above a landscape IME.
            val inline = MeasureSpec.getMode(h) != MeasureSpec.UNSPECIFIED &&
                MeasureSpec.getSize(h) < context.dp(154) && MeasureSpec.getSize(w) >= context.dp(336)
            if (inline != (body.orientation == LinearLayout.HORIZONTAL)) {
                header.visibility = if (inline) View.GONE else View.VISIBLE
                body.orientation = if (inline) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                if (inline) body.pad(10, 6) else body.pad(18, 15)
                buttons.setPadding(0, if (inline) 0 else context.dp(16), 0, 0)
                buttons.layoutParams = LinearLayout.LayoutParams(if (inline) context.dp(192) else FILL, AUTO)
                input.layoutParams = if (inline) LinearLayout.LayoutParams(0, AUTO, 1f)
                    else LinearLayout.LayoutParams(FILL, AUTO)
            }
            super.onMeasure(w, h)
        }
    })
    dialog.window?.apply {
        setBackgroundDrawableResource(android.R.color.transparent)
        setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
    }
    input.requestFocus()
    input.selectAll()
    dialog.fitWidth()
    return dialog
}
