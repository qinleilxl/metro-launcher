package com.metrostart.launcher

import java.util.Locale

/** Colors are persisted as opaque ARGB values. Transparency belongs to the wallpaper controls. */
internal object AccentColors {
    private infix fun Int.named(name: String) = (this or -0x1000000) to name
    val presets by Localized { linkedMapOf(
        // Keep the original two rows and default for existing installations.
        0x0098DF named tr("青蓝"), 0x009C82 named tr("湖绿"), 0x65A913 named tr("草绿"),
        0xED7111 named tr("橘橙"), 0xDF1568 named tr("玫红"), 0x8351C8 named tr("紫罗兰"),
        0xD5362D named tr("朱红"), 0x0071C5 named tr("深蓝"), 0x00A6BA named tr("青色"),
        0xAA00B9 named tr("洋红"), 0xA18B58 named tr("沙金"), 0x687A83 named tr("钢灰"),
        // METROV 2.11.2 palette in its original order (Flutter pool +0x18f38).
        0xA3C410 named tr("青柠"), 0x61AA18 named tr("绿"), 0x008B10 named tr("翡翠"),
        0x2FBF9F named tr("薄荷"), 0x00ACB8 named tr("蓝绿"), 0x1CA0E0 named tr("天青"),
        0x4FB4F0 named tr("晴空"), 0x3F66EF named tr("钴蓝"), 0x1080DD named tr("北欧蓝"),
        0x203BA8 named tr("宝蓝"), 0x22357A named tr("藏青"), 0x6B10EF named tr("靛蓝"),
        0xAB10EF named tr("亮紫"), 0xB07EDC named tr("薰衣草"), 0x9C4F96 named tr("梅紫"),
        0xF570D2 named tr("粉红"), 0xD91074 named tr("品红"), 0xF76F8E named tr("玫瑰"),
        0xA31028 named tr("绯红"), 0xE61510 named tr("正红"), 0xFF6A4D named tr("珊瑚"),
        0xFA6912 named tr("橙"), 0xF0A41B named tr("琥珀"), 0xD4A017 named tr("金色"),
        0xE3C910 named tr("明黄"), 0x835B2D named tr("棕色"), 0xB0522D named tr("赭石"),
        0x6E8865 named tr("橄榄"), 0x657788 named tr("钢蓝"), 0x4E6070 named tr("岩灰"),
        0x77618B named tr("灰紫"), 0x887A4F named tr("灰褐"), 0x454B54 named tr("石墨"),
        0xB4BAC2 named tr("银灰")
    ) }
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
