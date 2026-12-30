package com.metrostart.launcher

import android.content.res.ColorStateList
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.SeekBar
import android.widget.Space
import android.widget.Switch
import java.io.File
import java.lang.ref.WeakReference
import kotlin.math.hypot
import kotlin.math.roundToInt

internal fun SharedPreferences.savedWallpaperPosition() = WallpaperPosition(
    getFloat("wall.zoom", 1f), getFloat("wall.x", .5f), getFloat("wall.y", .5f))

/** Only share committed images between activities. A cancelled editor preview
 * must never appear on the workspace, or keep its bitmap alive. */
internal object SavedWallpaper {
    const val REVISION = "wall.revision"
    private var cached = WeakReference<Bitmap>(null)
    val image get() = cached.get()?.takeUnless { it.isRecycled }
    fun remember(bitmap: Bitmap) { cached = WeakReference(bitmap) }
}

internal class WallpaperLayer(private val home: HomeActivity) : View(home) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 184 }
    private val bounds = RectF()
    var image: Bitmap? = null
        set(value) { field = value; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val bitmap = image ?: return
        if (width <= 0 || height <= 0) return
        val box = home.wallPosition.frame(bitmap.width, bitmap.height, width, height)
        bounds.set(box.left, box.top, box.left + box.width, box.top + box.height)
        canvas.drawBitmap(bitmap, null, bounds, paint)
    }
}

internal fun HomeActivity.editWallpaper(uri: Uri? = null) {
    val editor = WallpaperEditor(this)
    showPage(editor, animate = false)
    io.execute {
        // Preview the actual file that would be installed. Until Save the
        // previous wallpaper, its crop and its visibility remain on disk.
        var staged: File? = null
        val image = runCatching {
            if (uri == null) pictures.get("localWall") else {
                val source = decodePicture(uri, 1920)
                val temp = File.createTempFile("wall-", ".tmp", cacheDir)
                staged = temp
                try {
                    temp.outputStream().use { check(source.compress(Bitmap.CompressFormat.JPEG, 89, it)) }
                } finally { source.recycle() }
                BitmapFactory.decodeFile(temp.path)
            }
        }.getOrNull()
        runOnUiThread {
            if (isDestroyed || !editor.isAttachedToWindow) staged?.delete()
            else if (image == null) {
                staged?.delete()
                closePage()
                toast(tr("无法读取图片，请重新选择"))
            } else editor.preview(image, staged)
        }
    }
}

/** A touch layer above the actual board keeps tile cutouts, custom colors,
 * widgets and the full-screen background aligned with the saved result. */
internal class WallpaperEditor(private val a: HomeActivity) : FrameLayout(a) {
    private val controls = a.column()
    private val slider = SeekBar(a)
    private val zoomLabel = a.label("", 16, a.accentInk)
    private val loading = a.label(tr("正在读取图片…"), 17)
    private var bitmap: Bitmap? = null
    private var staged: File? = null
    private var showTiles = true
    private var restoreDrawer = false
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val bounds = RectF()
    private val slop = ViewConfiguration.get(a).scaledTouchSlop
    private var startX = 0f
    private var startY = 0f
    private var startSpan = 0f
    private var start = WallpaperPosition()
    private var moving = false

    init {
        setWillNotDraw(false)
        loading.gravity = Gravity.CENTER
        loading.setBackgroundColor(a.palette.background)
        addView(loading, FILL, FILL)
    }

    fun preview(image: Bitmap, file: File?) {
        staged = file
        bitmap = image
        restoreDrawer = a.pages.drawer
        if (restoreDrawer) a.pages.go(false, false)
        a.renderWallpaper(image, if (file == null) a.prefs.savedWallpaperPosition() else WallpaperPosition())
        removeView(loading)
        showTiles = a.board.tiles.isNotEmpty()
        contentDescription = tr("拖动调整位置，双指缩放")
        controls.setBackgroundColor(a.palette.panel)
        controls.elevation = a.dp(6).toFloat()
        controls.pad(14, 8)
        // Tapping the labels or space between controls must not toggle the preview.
        controls.isClickable = true
        controls.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        slider.min = 100
        slider.max = 300
        slider.id = View.generateViewId()
        slider.progressTintList = ColorStateList.valueOf(a.accentInk)
        slider.thumbTintList = slider.progressTintList
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                if (!fromUser || width <= 0 || height <= 0) return
                val current = a.wallPosition
                val x = width * .5f
                val y = height * .5f
                move(current.transform(image.width, image.height, width, height, x, y, x, y,
                    value / (100f * current.zoom)))
            }
            override fun onStartTrackingTouch(bar: SeekBar) {}
            override fun onStopTrackingTouch(bar: SeekBar) {}
        })
        zoomLabel.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        zoomLabel.fitLine(12, 16)
        zoomLabel.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        controls.addView(a.row().apply {
            addView(a.label(tr("壁纸缩放"), 16).apply {
                labelFor = slider.id
                fitLine(11, 16)
            }, a.dp(82), a.dp(48))
            weight(slider, a.dp(48))
            addView(zoomLabel, a.dp(52), a.dp(48))
        }, FILL, AUTO)
        controls.addView(a.label(tr("拖动调整位置，双指缩放"), 13, a.palette.muted), FILL, AUTO)
        controls.addView(a.row().apply {
            weight(Switch(a).apply {
                text = tr("预览磁贴")
                fitLine(11, 15)
                setTextColor(a.palette.foreground)
                switchPadding = a.dp(8)
                isChecked = showTiles
                isEnabled = a.board.tiles.isNotEmpty()
                setOnCheckedChangeListener { _, on -> showTiles = on; this@WallpaperEditor.invalidate() }
            }, a.dp(50))
            addView(Space(a), a.dp(16), 1)
            weight(a.row().apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                addView(a.symbol(R.drawable.g_reset).apply { setColorFilter(a.accentInk) }, a.dp(18), a.dp(18))
                addView(Space(a), a.dp(5), 1)
                addView(a.label(tr("重置取景"), 15, a.accentInk).apply { fitLine(11, 15) }, AUTO, FILL)
                press { move(WallpaperPosition()) }
            }, a.dp(50))
        }, FILL, AUTO)
        controls.addView(a.row().apply {
            weight(a.label(tr("取消"), 17).apply {
                gravity = Gravity.CENTER
                setBackgroundColor(a.palette.field)
                press { a.closePage() }
            }, a.dp(48))
            addView(Space(a), a.dp(8), 1)
            weight(a.label(tr("保存"), 17, a.accentText).apply {
                gravity = Gravity.CENTER
                setBackgroundColor(a.accent)
                press { save() }
            }, a.dp(48))
        }, FILL, AUTO)
        addView(controls, LayoutParams(FILL, AUTO, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        move(a.wallPosition)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        controls.layoutParams?.width = minOf(a.dp(600), MeasureSpec.getSize(widthMeasureSpec))
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun move(position: WallpaperPosition) {
        a.moveWallpaper(position)
        val percent = (position.zoom * 100).roundToInt()
        slider.progress = percent
        zoomLabel.text = "$percent%"
        if (Build.VERSION.SDK_INT >= 30) slider.stateDescription = zoomLabel.text
        invalidate()
    }

    private fun save() {
        val image = bitmap ?: return
        val file = staged
        val edit = a.prefs.edit()
        if (file != null) {
            if (!file.renameTo(File(a.filesDir, "localWall.jpg"))) {
                a.toast(tr("图片保存失败，请检查剩余空间"))
                return
            }
            staged = null
            a.pictures.rememberWallpaper(image)
            // The path stays localWall.jpg even if a different photo replaces it.
            SavedWallpaper.remember(image)
            edit.putLong(SavedWallpaper.REVISION, a.prefs.getLong(SavedWallpaper.REVISION, 0L) + 1L)
            edit.putString("wall", "localWall").putBoolean("showWall", true)
        }
        val p = a.wallPosition
        edit.putFloat("wall.zoom", p.zoom).putFloat("wall.x", p.x).putFloat("wall.y", p.y).apply()
        restoreDrawer = false
        a.home()
        a.toast(tr("已设置背景"))
    }

    override fun onDetachedFromWindow() {
        staged?.delete()
        staged = null
        if (bitmap != null && !a.isDestroyed) {
            a.updateWall()
            if (restoreDrawer) a.pages.go(true, false)
        }
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val image = bitmap ?: return
        if (showTiles || width <= 0 || height <= 0) return
        val box = a.wallPosition.frame(image.width, image.height, width, height)
        bounds.set(box.left, box.top, box.left + box.width, box.top + box.height)
        canvas.drawBitmap(image, null, bounds, paint)
    }

    override fun performClick(): Boolean {
        super.performClick()
        controls.visibility = if (controls.visibility == VISIBLE) INVISIBLE else VISIBLE
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val image = bitmap ?: return true
        val action = event.actionMasked
        // Android can batch the final movement with the lift event. Consume
        // that sample before switching from two fingers back to one.
        if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_UP)
            sample(image, event, begin = false)
        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                moving = action != MotionEvent.ACTION_DOWN
                sample(image, event, begin = true, skip = if (action == MotionEvent.ACTION_POINTER_UP) event.actionIndex else -1)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (action == MotionEvent.ACTION_UP && !moving) performClick()
                else controls.visibility = VISIBLE
            }
        }
        return true
    }

    private fun sample(image: Bitmap, event: MotionEvent, begin: Boolean, skip: Int = -1) {
        val first = if (skip == 0) 1 else 0
        val second = if (skip in 0..1) 2 else 1
        val x1 = event.getX(first)
        val y1 = event.getY(first)
        val x2 = if (second < event.pointerCount) event.getX(second) else x1
        val y2 = if (second < event.pointerCount) event.getY(second) else y1
        val x = (x1 + x2) * .5f
        val y = (y1 + y2) * .5f
        val span = hypot(x1 - x2, y1 - y2)
        if (begin) {
            start = a.wallPosition
            startX = x
            startY = y
            startSpan = span
        } else if (moving || hypot(x - startX, y - startY) >= slop) {
            moving = true
            controls.visibility = INVISIBLE
            val scale = if (startSpan > 1f) span / startSpan else 1f
            move(start.transform(image.width, image.height, width, height, startX, startY, x, y, scale))
        }
    }
}
