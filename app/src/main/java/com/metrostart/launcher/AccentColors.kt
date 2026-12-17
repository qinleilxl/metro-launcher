package com.metrostart.launcher

import java.util.Locale

/** Colors are persisted as opaque ARGB values. Transparency belongs to the wallpaper controls. */
internal object AccentColors {
    private infix fun Int.named(name: String) = (this or -0x1000000) to name
    val presets = linkedMapOf(
        // Keep the original two rows and default for existing installations.
        0x0098DF named "青蓝", 0x009C82 named "湖绿", 0x65A913 named "草绿",
        0xED7111 named "橘橙", 0xDF1568 named "玫红", 0x8351C8 named "紫罗兰",
        0xD5362D named "朱红", 0x0071C5 named "深蓝", 0x00A6BA named "青色",
        0xAA00B9 named "洋红", 0xA18B58 named "沙金", 0x687A83 named "钢灰",
        // METROV 2.11.2 palette in its original order (Flutter pool +0x18f38).
        0xA3C410 named "青柠", 0x61AA18 named "绿", 0x008B10 named "翡翠",
        0x2FBF9F named "薄荷", 0x00ACB8 named "蓝绿", 0x1CA0E0 named "天青",
        0x4FB4F0 named "晴空", 0x3F66EF named "钴蓝", 0x1080DD named "北欧蓝",
        0x203BA8 named "宝蓝", 0x22357A named "藏青", 0x6B10EF named "靛蓝",
        0xAB10EF named "亮紫", 0xB07EDC named "薰衣草", 0x9C4F96 named "梅紫",
        0xF570D2 named "粉红", 0xD91074 named "品红", 0xF76F8E named "玫瑰",
        0xA31028 named "绯红", 0xE61510 named "正红", 0xFF6A4D named "珊瑚",
        0xFA6912 named "橙", 0xF0A41B named "琥珀", 0xD4A017 named "金色",
        0xE3C910 named "明黄", 0x835B2D named "棕色", 0xB0522D named "赭石",
        0x6E8865 named "橄榄", 0x657788 named "钢蓝", 0x4E6070 named "岩灰",
        0x77618B named "灰紫", 0x887A4F named "灰褐", 0x454B54 named "石墨",
        0xB4BAC2 named "银灰"
    )
    val default = presets.keys.first()
    fun hex(color: Int) = String.format(Locale.ROOT, "#%06X", color and 0xffffff)
    private val rgb = Regex("[a-fA-F0-9]{6}")
    fun parse(value: String): Int? {
        val raw = value.trim().removePrefix("#")
        return if (rgb.matches(raw)) raw.toInt(16) or -0x1000000 else null
    }
    fun recent(saved: String, color: Int): List<Int> =
        (listOf(color) + saved.split(',').mapNotNull(::parse))
            .filter { it !in presets }.distinct().take(6)
}
