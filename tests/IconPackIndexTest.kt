package com.metrostart.launcher

fun main() {
    val index = IconPackIndex()
    index.add("ComponentInfo{io.chat/io.chat.Main}", "chat_main")
    index.add("io.chat/.Calls", "@drawable/chat_calls")
    index.add("ComponentInfo{io.chat/.Main}", "chat_alternate")
    index.add("ComponentInfo{com.browser/.Old}", "browser")
    index.add("ComponentInfo{com.browser/.Second}", "browser")
    index.add("io.example", "default_icon")
    index.add(null, "handpicked")
    index.add("io.chat/.Bad", "../unexpected")
    check(index.match("io.chat", "io.chat/.Main") == "chat_main")
    check(index.match("io.chat", "io.chat/io.chat.Calls") == "chat_calls")
    check(index.match("io.chat", "profile:10:io.chat/.New", "io.chat.Main") == "chat_main")
    check(index.match("io.chat", "io.chat/.New") == null)
    check(index.match("io.chat", "io.other/.Main") == null)
    check(index.match("com.browser", "com.browser/.Updated") == "browser")
    check(index.match("io.example", "io.example/.Activity") == "default_icon")
    check(index.match("io.other", "io.other/.Main") == null)
    check(index.icons.toList() == listOf("chat_main", "chat_calls", "chat_alternate", "browser", "default_icon", "handpicked"))
    val icon = PackIcon("com.test.packs", "handpicked")
    check(PackIcon.read(icon.key) == icon)
    check(IconLibrary.currentChoice(icon.key) == icon.key)
    for (bad in listOf(null, "pack:invalid", "pack:com.example/../../res", "pack:com.example/other:drawable/a",
        "pack:com.example/", "pack:com.example/icon.png", "pack:/icon", "adaptive-foreground"))
        check(PackIcon.read(bad) == null)
    println("PASS: icon pack IDs, aliases, unambiguous fallbacks, hand-picked variants and invalid names.")
}
