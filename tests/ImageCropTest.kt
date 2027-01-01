package com.metrostart.launcher

import kotlin.math.abs

fun main() {
    val icon = "icon-" + "abc123ef".repeat(4)
    val tile = icon.replace("icon-", "tile-")
    for (key in listOf(icon, IconLibrary.FOREGROUND, IconLibrary.ORIGINAL)) {
        check(IconLibrary.currentChoice(key) == key)
        check(IconLibrary.resolve("com.tencent.mm", key, true) == null)
    }
    check(ArtworkKey.tile(tile) && !ArtworkKey.icon(tile) && !ArtworkKey.tile(icon))
    for (key in listOf(tile, "../$icon", "icon-../../file", icon + "0", "icon-", "icon-旧图片", "foreground")) {
        check(IconLibrary.currentChoice(key) == null)
    }
    for (w in 1..6) for (h in 1..6) {
        val width = 63*w-7
        val height = 63*h-7
        val (left, top, side) = backgroundBounds(width, height)
        check(side == maxOf(width, height))
        check(left <= 0 && top <= 0 && left + side >= width && top + side >= height)
        check(abs(2*left + side - width) <= 1 && abs(2*top + side - height) <= 1)
        for ((iw, ih) in listOf(1200 to 1200, 1280 to 300, 320 to 1280, 1 to 1)) {
            for (zoom in listOf(100, 175, 300)) for (x in listOf(0, 50, 100)) for (y in listOf(0, 50, 100)) {
                val rect = ImageCrop(zoom,x,y).frame(iw,ih,width,height)
                check(rect.left <= .001f && rect.top <= .001f)
                check(rect.left + rect.width >= width-.001f && rect.top + rect.height >= height-.001f)
                check(abs(rect.width / rect.height - iw.toFloat() / ih) < .0001f)
            }
        }
    }
    val crop = ImageCrop()
    check(crop.frame(400,200,100,100) == ImageFrame(-50f,0f,200f,100f))
    check(crop.frame(400,200,100,100,fit=true) == ImageFrame(0f,25f,100f,50f))
    check(crop.copy(x=100).frame(400,200,100,100).left == -100f)
    check(crop.alpha == 255 && crop.light == .75f && crop.chroma == 1f)
    check(crop.copy(transparency=100).alpha == 0 && crop.copy(transparency=60).alpha == 102)
    check(crop.copy(shade=0).light == 1f && crop.copy(shade=100).light == .15f)
    check(crop.copy(saturation=0).chroma == 0f && crop.copy(saturation=200).chroma == 2f)
    val translucent = intArrayOf(0, 0xffff0000.toInt(), 0)
    FrostBlur.soften(translucent, IntArray(3), 3, 1, 1)
    check(translucent.all { it == 0x55550000 })

    val size = 64
    val pixels = IntArray(size*size)
    check(foregroundBounds(pixels,size) == null)
    for (y in 18..45) for (x in 12..51) pixels[y*size+x] = -1
    check(foregroundBounds(pixels,size) == IconBounds(10,10,44))
    pixels[63] = -1
    val bounds = checkNotNull(foregroundBounds(pixels,size))
    check(bounds.top == 0 && bounds.left + bounds.side == size)

    // Same strip size for unpadded, padded, offset and softly shadowed icons.
    val sample = IntArray(114 * 114)
    check(splitIconInk(sample, 114) == null)
    for (ink in listOf(IconInk(0, 0, 114, 114), IconInk(10, 10, 94, 94),
        IconInk(4, 16, 94, 94), IconInk(8, 0, 96, 42), IconInk(42, 8, 31, 106))) {
        for ((shadow, alpha) in listOf(0 to 255, 32 to 255, 0 to 60)) {
            sample.fill(shadow shl 24)
            for (y in ink.top until ink.top + ink.height) {
                val offset = y * 114 + ink.left
                sample.fill(alpha shl 24, offset, offset + ink.width)
            }
            check(splitIconInk(sample, 114) == ink)
        }
    }
    // Placement is independent of whether the plate is solid, gradient or
    // already clipped to a larger corner radius by the app.
    val full = ImageFrame(0f, 0f, 64f, 64f)
    pixels.fill(0)
    check(legacyIconLayout(pixels, size, full) == null)
    for (y in 20..51) pixels.fill(-1, y * size + 8, y * size + 40)
    val padded = checkNotNull(legacyIconLayout(pixels, size, full))
    check(padded == IconLayout(ImageFrame(-.25f, -.625f, 2f, 2f), listOf(-1)))
    // Transparent adaptive layers use a viewport extending 25% beyond each edge.
    val expanded = checkNotNull(legacyIconLayout(pixels, size, ImageFrame(-16f, -16f, 96f, 96f)))
    check(expanded.frame == ImageFrame(-.75f, -1.125f, 3f, 3f))
    pixels[20 * size + 8] = 0
    check(legacyIconLayout(pixels, size, full) == padded)
    // An anti-aliased edge around solid square artwork must not defeat the mask.
    pixels.fill(0x99ff0000.toInt())
    for (y in 1..62) pixels.fill(0xffff0000.toInt(), y * size + 1, y * size + 63)
    val square = IconLayout(ImageFrame(0f,0f,1f,1f), listOf(0xffff0000.toInt()))
    check(legacyIconLayout(pixels, size, full) == square)
    for (y in 0..8) pixels.fill(0, y * size, y * size + 8)
    check(legacyIconLayout(pixels, size, full) == square)

    for (radius in listOf(0, 4, 14, 24, 32)) {
        for (y in 0 until size) for (x in 0 until size) {
            val dx = maxOf(0f, radius - minOf(x, size-1-x) - .5f)
            val dy = maxOf(0f, radius - minOf(y, size-1-y) - .5f)
            pixels[y*size+x] = if (dx*dx+dy*dy <= radius*radius) 0xffff0000.toInt() else 0
        }
        pixels[32*size+32] = -1
        check(legacyIconLayout(pixels, size, full) == square)
        for (i in pixels.indices) if (pixels[i] != 0 && i % size < 32) pixels[i] = 0xff0088cc.toInt()
        val gradient = checkNotNull(legacyIconLayout(pixels, size, full))
        check(gradient.frame == square.frame && gradient.rim.first() == gradient.rim.last())
        check(gradient.rim.toSet() == setOf(0xffff0000.toInt(), 0xff0088cc.toInt()))
    }
    // Hollow symbols have neither a corner fill nor a plate outline.
    for (y in 22..41) pixels.fill(0, y * size + 22, y * size + 42)
    val hollow = checkNotNull(legacyIconLayout(pixels, size, full))
    check(hollow.frame.width == .8f && hollow.rim.isEmpty() && !hollow.hasPlate)
    check(IconLayout().hasPlate && square.hasPlate)

    // A transparent adaptive background must not add a dark or light box to a glyph.
    val viewport = ImageFrame(-16f, -16f, 96f, 96f)
    for (ink in listOf(-1, 0xff000000.toInt(), 0x80ffffff.toInt())) {
        pixels.fill(0)
        for (y in 8..55) for (x in 8..55) {
            if (x !in 16..47 || y !in 16..47) pixels[y * size + x] = ink
        }
        val glyph = checkNotNull(legacyIconLayout(pixels, size, viewport))
        check(!glyph.hasPlate && glyph.rim.isEmpty())
        check(glyph.frame == ImageFrame(-.3f, -.3f, 1.6f, 1.6f))
    }

    // Never stretch a wide logo into a square or count its soft shadow as ink.
    pixels.fill(0x20000000)
    for (y in 16..47) pixels.fill(-1, y * size, (y + 1) * size)
    val wide = ImageCrop().frame(200, 100, size, size, fit = true)
    val logo = checkNotNull(legacyIconLayout(pixels, size, wide))
    check(!logo.hasPlate && logo.rim.isEmpty())
    check(logo.frame.width == .8f && logo.frame.height == .4f)
    check(abs(logo.frame.left - .1f) < .001f && abs(logo.frame.top - .3f) < .001f)
    pixels.fill(0)
    pixels[32 * size + 32] = -1
    check(checkNotNull(legacyIconLayout(pixels, size, full)).frame.width <= 4f)
    println("PASS: artwork keys, icon overrides, legacy icon sizing, adaptive layers, cover crops for 36 spans.")
}
