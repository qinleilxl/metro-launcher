package com.metrostart.launcher

import android.graphics.Color

/** Contrast for controls with an opaque accent background. Tile artwork keeps the user's own ink. */
internal val HomeActivity.accentText: Int
    get() = if (Color.luminance(accent) > .34f) Color.BLACK else Color.WHITE

/** Page surfaces and controls only. White artwork belongs to the colored tiles. */
internal class MetroPalette(val light: Boolean) {
    val background = if (light) Color.WHITE else Color.BLACK
    val foreground = if (light) Color.BLACK else Color.WHITE
    val muted = if (light) 0xff555555.toInt() else 0xffc0c0c0.toInt()
    val panel = if (light) 0xfff2f2f2.toInt() else 0xff202020.toInt()
    val field = if (light) 0xffededed.toInt() else 0xff252525.toInt()
    val hint = if (light) 0xff606060.toInt() else 0xffaaaaaa.toInt()
    val disabled = if (light) 0xffdfdfdf.toInt() else 0xff383838.toInt()
    val link = if (light) 0xff006aa3.toInt() else 0xff59caff.toInt()
    val error = if (light) 0xffb02b16.toInt() else 0xffff977f.toInt()

    // Keep the original swatch for tile backgrounds. Only adjust small text
    // until it reaches 4.5:1 contrast against the current page.
    fun accentInk(accent: Int): Int {
        var ink = accent
        while (if (light) Color.luminance(ink) > .183f else Color.luminance(ink) < .175f) {
            fun adjust(c: Int) = if (light) c * 9 / 10 else c + (255 - c + 9) / 10
            ink = Color.rgb(adjust(Color.red(ink)), adjust(Color.green(ink)), adjust(Color.blue(ink)))
        }
        return ink
    }
}
