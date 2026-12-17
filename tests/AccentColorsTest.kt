package com.metrostart.launcher

fun main() {
    val colors = AccentColors
    check(colors.presets.size == 46)
    check(colors.default == 0xff0098df.toInt())
    check(colors.presets.values.distinct().size == colors.presets.size)
    for (color in colors.presets.keys) {
        check(colors.parse(colors.hex(color)) == color)
        check(colors.recent("", color).isEmpty())
    }
    check(colors.parse(" 00abC0 ") == 0xff00abc0.toInt())
    check(colors.parse("#000000") == -0x1000000 && colors.parse("FFFFFF") == -1)
    for (bad in listOf("", "##1166aa", "#fff", "-12345", "fe12ag", "0xF00BAA", "#FF123456")) {
        check(colors.parse(bad) == null)
    }
    val recent = colors.recent("112233,bad,#112233,0098DF,#FFFFFF,000000,000001,000002,000003,000004", -1)
    check(recent.map(colors::hex) == listOf("#FFFFFF","#112233","#000000","#000001","#000002","#000003"))
    println("Accent palette, opaque RGB validation and recent colors passed")
}
