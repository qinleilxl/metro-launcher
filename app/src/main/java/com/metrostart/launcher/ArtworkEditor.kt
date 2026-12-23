package com.metrostart.launcher

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.view.*
import android.widget.*
import kotlin.math.roundToInt

internal const val PICK_ICON = 722
internal const val PICK_BACKGROUND = 723

internal fun HomeActivity.pickArtwork(request: Int) {
    hideKeyboard()
    val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
    runCatching { startActivityForResult(pick, request) }.onFailure { toast(tr("设备不支持选择图片")) }
}

internal fun HomeActivity.editArtwork(owner: View, uri: Uri?, tile: Tile? = null,
                                      previous: TilePicture? = null, apply: (TilePicture) -> Unit) {
    val icon = tile == null
    val panel = MetroPanel(this, if (icon) tr("自定义图标") else tr("背景图片"))
    panel.info(tr("正在读取图片…"))
    if (!owner.isAttachedToWindow) return
    showPage(panel)
    io.execute {
        val image = runCatching {
            if (previous != null) artwork.picture(previous.file)
            else decodePicture(requireNotNull(uri), 1280)
        }.getOrNull()
        runOnUiThread {
            if (isDestroyed || !panel.isAttachedToWindow) return@runOnUiThread
            panel.body.removeAllViews()
            if (image == null) {
                closePage()
                toast(tr("无法读取图片，请重新选择"))
                return@runOnUiThread
            }
            panel.cropEditor(image, tile, previous, apply)
        }
    }
}

private fun MetroPanel.cropEditor(image: Bitmap, tile: Tile?, previous: TilePicture?, use: (TilePicture) -> Unit) {
    val icon = tile == null
    val initial = ImageCrop(shade = if (icon) 0 else 25)
    var crop = previous?.crop ?: initial
    var fit = icon
    val wallpaper = !icon && a.wallVisible
    val aspect = if (tile == null) 1f else (63f * tile.cols - 7) / (63f * tile.rows - 7)
    val preview = object : View(a) {
        private var startX = 0f
        private var startY = 0f
        private var start = crop
        private var source = image
        private val soften = Runnable {
            val amount = crop.blur
            a.io.execute {
                val result = runCatching { image.softened(amount) }.getOrDefault(image)
                a.runOnUiThread {
                    if (isAttachedToWindow && crop.blur == amount) {
                        source = result
                        invalidate()
                    }
                }
            }
        }
        fun blur() {
            removeCallbacks(soften)
            if (crop.blur == 0) source = image else postDelayed(soften, 50)
            invalidate()
        }
        override fun onDetachedFromWindow() {
            removeCallbacks(soften)
            super.onDetachedFromWindow()
        }

        override fun onMeasure(w: Int, h: Int) {
            val maxHeight = minOf(a.dp(340), (resources.displayMetrics.heightPixels * .39f).roundToInt())
            val width = minOf(MeasureSpec.getSize(w), (maxHeight * aspect).roundToInt()).coerceAtLeast(1)
            setMeasuredDimension(width, (width / aspect).roundToInt().coerceAtLeast(1))
        }

        override fun onDraw(canvas: Canvas) {
            if (wallpaper) a.board.drawWallpaperPreview(canvas, tile, width, height)
            else canvas.drawColor(a.accent)
            canvas.drawArtwork(source, crop.frame(image.width, image.height, width, height, fit), crop)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x; startY = event.y; start = crop
                    parent.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    val frame = start.frame(image.width, image.height, width, height, fit)
                    fun moved(value: Int, delta: Float, range: Float) = if (kotlin.math.abs(range) < 1f) value
                        else (value + 100f * delta / range).roundToInt().coerceIn(0, 100)
                    crop = crop.copy(x = moved(start.x, event.x - startX, width - frame.width),
                        y = moved(start.y, event.y - startY, height - frame.height))
                    invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> parent.requestDisallowInterceptTouchEvent(false)
            }
            return true
        }
    }
    preview.contentDescription = tr("拖动图片调整位置")
    // Keep the image visible when scrolling through the adjustments on small screens.
    addView(preview, 1, LinearLayout.LayoutParams(FILL, AUTO).apply { gravity = Gravity.CENTER_HORIZONTAL })
    preview.blur()
    info(when {
        icon -> tr("拖动图片调整位置。主题色仅供预览，透明区域会保留。")
        wallpaper -> tr("拖动图片调整位置。提高透明度会透出桌面壁纸。")
        else -> tr("拖动图片调整位置。提高透明度会透出主题色，开启壁纸后会透出壁纸。")
    })
    fun slider(title: String, min: Int, maxValue: Int, value: Int, update: (Int) -> Unit): SeekBar {
        val number = a.label("$value%", 15, a.accentInk).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            isSingleLine = true
            minWidth = a.dp(56)
        }
        val seek = SeekBar(a).apply {
            contentDescription = title
            max = maxValue - min
            progress = value - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, n: Int, user: Boolean) {
                    number.text = "${min + n}%"
                    update(min + n)
                    preview.invalidate()
                }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
        }
        body.addView(a.row().apply {
            addView(a.label(title, 16), a.dp(78), AUTO)
            weight(seek, a.dp(52))
            addView(number, AUTO, AUTO)
        })
        return seek
    }
    val zoom = slider(tr("缩放"), 100, 300, crop.zoom) { crop = crop.copy(zoom = it) }
    val transparency = if (icon) null else slider(tr("透明度"), 0, 100, crop.transparency) { crop = crop.copy(transparency = it) }
    val shade = if (icon) null else slider(tr("暗色遮罩"), 0, 85, crop.shade) { crop = crop.copy(shade = it) }
    val saturation = if (icon) null else slider(tr("饱和度"), 0, 200, crop.saturation) { crop = crop.copy(saturation = it) }
    val blur = if (icon) null else slider(tr("模糊"), 0, 100, crop.blur) { crop = crop.copy(blur = it); preview.blur() }
    val toggle = Switch(a).apply {
        text = if (icon) tr("裁剪至铺满方框") else tr("水平翻转")
        textSize = 17f
        setTextColor(a.palette.foreground)
        isChecked = crop.mirror
        setOnCheckedChangeListener { _, on ->
            if (icon) fit = !on else crop = crop.copy(mirror = on, x = 100 - crop.x)
            preview.invalidate()
        }
        minimumHeight = a.dp(52)
        body.addView(this, FILL, AUTO)
    }
    entry(tr("重置图片"), icon = R.drawable.g_reset) {
        toggle.isChecked = false
        crop = initial
        zoom.progress = 0
        transparency?.progress = initial.transparency
        shade?.progress = initial.shade
        saturation?.progress = initial.saturation
        blur?.progress = initial.blur
        preview.invalidate()
    }
    val done = a.label(tr("使用"), 17, a.accentText).apply {
        gravity = Gravity.CENTER
        isSingleLine = true
        setAutoSizeTextTypeUniformWithConfiguration(10, 17, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        setBackgroundColor(a.accent)
    }
    bar.addView(done, a.dp(70), a.dp(43))
    done.press {
        val chosen = crop
        val fitIcon = fit
        fun finish(key: String) {
            a.closePage()
            use(TilePicture(key, chosen))
        }
        if (previous != null) {
            finish(previous.file)
            return@press
        }
        done.isEnabled = false
        done.text = tr("处理中")
        a.io.execute {
            val key = runCatching {
                val out = if (icon) image.cropped(chosen, 384, 384, fitIcon) else image
                a.artwork.write(out, icon)
            }.getOrNull()
            a.runOnUiThread {
                if (a.isDestroyed || !isAttachedToWindow) return@runOnUiThread
                if (key != null) finish(key) else {
                    done.isEnabled = true
                    done.text = tr("使用")
                    a.toast(tr("图片保存失败，请检查剩余空间"))
                }
            }
        }
    }
}
