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
    println("PASS: artwork keys, icon overrides, adaptive background and foreground bounds, cover crops for 36 spans.")
}
