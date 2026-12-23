package com.metrostart.launcher

import android.graphics.*
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.util.LruCache
import java.io.File
import java.nio.IntBuffer
import java.util.UUID
import kotlin.math.roundToInt

/** Only the picker selection is read. Never retain a provider URI or decode at camera resolution. */
internal fun HomeActivity.decodePicture(uri: Uri, limit: Int, panorama: Boolean = false): Bitmap {
    require(uri.scheme == "content")
    fun side(w: Int, h: Int) = if (panorama) PhotoPan.decodeLimit(w, h, limit) else limit
    if (Build.VERSION.SDK_INT >= 28) {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
            val w = info.size.width
            val h = info.size.height
            val ratio = side(w, h).toFloat() / maxOf(w, h)
            if (ratio < 1) decoder.setTargetSize((w * ratio).toInt().coerceAtLeast(1), (h * ratio).toInt().coerceAtLeast(1))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
    fun read() = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    read()
    require(opts.outWidth > 0 && opts.outHeight > 0)
    val max = side(opts.outWidth, opts.outHeight)
    opts.inJustDecodeBounds = false
    while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > max) opts.inSampleSize *= 2
    val bitmap = read() ?: error("Invalid image")
    val orientation = runCatching {
        contentResolver.openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)
        }
    }.getOrNull()
    val matrix = Matrix()
    when (orientation) {
        2 -> matrix.setScale(-1f, 1f)
        3 -> matrix.setRotate(180f)
        4 -> matrix.setScale(1f, -1f)
        5 -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
        6 -> matrix.setRotate(90f)
        7 -> { matrix.setRotate(-90f); matrix.postScale(-1f, 1f) }
        8 -> matrix.setRotate(-90f)
        else -> return bitmap
    }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}

// Blur on the worker at bounded resolution. The software bitmap's raw pixels are premultiplied,
// so averaging all four channels keeps transparent PNG edges free of black fringes.
internal fun Bitmap.softened(amount: Int): Bitmap {
    if (amount == 0) return this
    val scale = minOf(1f, 448f / maxOf(width, height))
    val w = (width * scale).roundToInt().coerceAtLeast(1)
    val h = (height * scale).roundToInt().coerceAtLeast(1)
    val small = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    Canvas(small).drawBitmap(this, null, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
    val pixels = IntArray(w*h)
    val scratch = IntArray(w*h)
    small.copyPixelsToBuffer(IntBuffer.wrap(pixels))
    val radius = (maxOf(w, h) * amount.coerceIn(1, 100) / 2300f).roundToInt().coerceAtLeast(1)
    repeat(2) { FrostBlur.soften(pixels, scratch, w, h, radius) }
    small.copyPixelsFromBuffer(IntBuffer.wrap(pixels))
    return small
}

internal fun Canvas.drawArtwork(image: Bitmap, frame: ImageFrame, crop: ImageCrop) {
    if (crop.alpha == 0) return
    val dest = RectF(frame.left, frame.top, frame.left + frame.width, frame.top + frame.height)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    paint.alpha = crop.alpha
    if (crop.shade != 0 || crop.saturation != 100) {
        val tone = ColorMatrix().apply { setSaturation(crop.chroma) }
        tone.postConcat(ColorMatrix().apply { setScale(crop.light, crop.light, crop.light, 1f) })
        paint.colorFilter = ColorMatrixColorFilter(tone)
    }
    save()
    if (crop.mirror) scale(-1f, 1f, dest.centerX(), dest.centerY())
    drawBitmap(image, null, dest, paint)
    restore()
}

internal fun Bitmap.cropped(crop: ImageCrop, w: Int, h: Int, fit: Boolean = false): Bitmap {
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    Canvas(out).drawArtwork(softened(crop.blur), crop.frame(width, height, w, h, fit), crop)
    return out
}

/** Immutable filenames let previews and saved tiles coexist until the outer editor commits. */
internal class Artwork(private val home: HomeActivity) {
    private val dir = File(home.filesDir, "artwork")
    private val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    fun write(image: Bitmap, icon: Boolean): String {
        val key = (if (icon) "icon-" else "tile-") + UUID.randomUUID().toString().replace("-", "")
        check(dir.isDirectory || dir.mkdirs())
        val file = File(dir, key)
        try {
            file.outputStream().buffered().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        cache.put(key, image)
        return key
    }

    private fun read(key: String): Bitmap? = cache.get(key) ?: runCatching {
        BitmapFactory.decodeFile(File(dir, key).path)?.also { cache.put(key, it) }
    }.getOrNull()

    fun icon(key: String) = if (ArtworkKey.icon(key)) read(key) else null
    fun picture(key: String) = if (ArtworkKey.tile(key)) read(key) else null

    // Keep a tile-sized copy on each face, including when a stack is being turned.
    fun render(entry: TilePicture, width: Int, height: Int, ready: (Bitmap?) -> Unit) {
        if (width <= 0 || height <= 0) return
        val scale = minOf(1f, 960f / maxOf(width, height))
        val w = (width * scale).roundToInt().coerceAtLeast(1)
        val h = (height * scale).roundToInt().coerceAtLeast(1)
        val id = "${entry.file}/${entry.crop}/${w}x$h"
        cache.get(id)?.let { ready(it); return }
        home.io.execute {
            val bitmap = cache.get(id) ?: runCatching {
                picture(entry.file)?.cropped(entry.crop, w, h)?.also { cache.put(id, it) }
            }.getOrNull()
            home.runOnUiThread { if (!home.isDestroyed) ready(bitmap) }
        }
    }

    // Only run when the last editor has closed. Never collect a file while it is being previewed.
    fun prune() {
        home.io.execute {
            val keep = home.prefs.all.filterKeys { it.startsWith("icons.app.") ||
                it.startsWith("face.") && (it.endsWith(".picture") || it.endsWith(".beforeLayers.icon")) }.values.toSet()
            dir.listFiles()?.forEach { file ->
                val key = file.name
                if ((ArtworkKey.icon(key) || ArtworkKey.tile(key)) && key !in keep) {
                    file.delete()
                    cache.remove(key)
                }
            }
        }
    }
}
