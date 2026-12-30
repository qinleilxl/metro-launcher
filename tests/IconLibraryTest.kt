package com.metrostart.launcher

fun main() {
    check(IconLibrary.scaledSide(60f, 100, 90f) == 60f)
    check(IconLibrary.scaledSide(60f, 125, 90f) == 75f)
    check(IconLibrary.scaledSide(60f, 125, 90f, custom = true) == 60f)
    check(IconLibrary.scaledSide(60f, 999, 90f) == 84f)
    check(IconLibrary.scaledSide(60f, -1, 90f) == 42f)
    check(IconLibrary.scaledSide(78f, 140, 96f) == 96f)
    check(IconLibrary.paired(IconLibrary.FOREGROUND, "adaptive", true))
    check(!IconLibrary.paired(IconLibrary.FOREGROUND, "accent", true))
    check(!IconLibrary.paired(IconLibrary.ORIGINAL, "adaptive", true))
    check(!IconLibrary.paired(null, "adaptive", true))
    check(!IconLibrary.paired(IconLibrary.FOREGROUND, "adaptive", false))
    for (background in listOf("custom", "picture", "original", "adaptive"))
        check(IconLibrary.drawerBackground(background))
    for (background in listOf(null, "default", "accent", "transparent", "unknown"))
        check(!IconLibrary.drawerBackground(background))
    check(IconLibrary.resolve("com.openai.chatgpt", null, true)?.key == "chatgpt")
    val all = IconLibrary.all
    check(all.size == all.map { it.key }.toSet().size)
    val packages = mutableSetOf<String>()
    for (g in all) {
        check(g.name.isNotBlank() && g.category.isNotBlank())
        check(g.matches(g.name) && g.matches(g.key.uppercase()))
        check(g.key != IconLibrary.ORIGINAL && IconLibrary.find(g.key) == g)
        for (pkg in g.packages.split(" ").filter { it.isNotEmpty() }) {
            check('.' in pkg && packages.add(pkg)) { "Duplicate or invalid mapping for $pkg" }
            check(IconLibrary.resolve(pkg, null, true) == g)
            check(IconLibrary.resolve(pkg, null, false) == null)
            check(IconLibrary.resolve(pkg, IconLibrary.ORIGINAL, true) == null)
            check(IconLibrary.resolve(pkg, "obsolete", true) == g)
            check(IconLibrary.resolve(pkg, "wechat", false)?.key == "wechat")
        }
    }
    for ((pkg,key) in mapOf("com.tencent.mm" to "wechat","com.tencent.mobileqq" to "qq",
        "com.jingdong.app.mall" to "jd", "com.xunmeng.pinduoduo" to "pdd",
        "com.taobao.idlefish" to "xianyu", "com.tencent.tim" to "tim",
        "com.sankuai.meituan" to "meituan", "com.sankuai.meituan.takeoutnew" to "delivery",
        "com.MobileTicket" to "rail", "com.jingyao.easybike" to "bike",
        "com.umetrip.android.msky.app" to "flight", "com.flightmanager.view" to "fltmgr",
        "cmb.pb" to "cmb", "com.cmbchina.ccd.pluto.cmbActivity" to "cmblife",
        "com.icbc" to "icbc", "com.chinamworld.main" to "ccb",
        "com.microsoft.appmanager" to "linkwindows", "com.poe.android" to "poe",
        "com.figma.mirror" to "figma", "ai.perplexity.app.android" to "perplexity",
        "com.tencent.qqmusic" to "qqmusic", "com.tencent.androidqqmail" to "qqmail",
        "com.sf.activity" to "sf", "com.Kingdee.Express" to "cainiaokd",
        "com.mihoyo.hyperion" to "mihoyo",
        "com.taptap" to "taptap", "com.taptap.global" to "tapglobal",
        "com.taptap.global.lite" to "taplite", "com.max.xiaoheihe" to "xiaoheihe",
        "com.hpbr.bosszhipin" to "boss", "com.zhaopin.social" to "zhilian",
        "com.job.android" to "job51", "com.lietou.mishu" to "liepin",
        "com.wudaokou.hippo" to "hema", "com.lucky.luckyclient" to "luckin",
        "com.luna.music" to "soda", "app.podcast.cosmos" to "cosmos",
        "com.tencent.docs" to "tencentdocs", "cn.wps.yun" to "kdocs",
        "com.chaoxing.mobile" to "chaoxing", "com.taobao.trip" to "fliggy",
        "com.vivo.easyshare" to "vivotrans", "com.tencent.wetype" to "wetype",
        "com.tencent.hunyuan.app.chat" to "yuanbao", "com.zhipuai.qingyan" to "zhipu",
        "com.eg.android.AlipayGphone" to "alipay", "com.xingin.xhs" to "xiaohongshu",
        "com.ss.android.ugc.aweme.lite" to "tiktok", "com.autonavi.minimap" to "amap",
        "tv.danmaku.bili" to "bilibili", "com.android.vending" to "googleplay",
        "com.bbk.appstore" to "store", "com.vivo.gallery" to "photo",
        "com.android.chrome" to "googlechrome", "com.google.android.apps.docs" to "googledrive")) {
        check(IconLibrary.resolve(pkg, null, true)?.key == key)
        check(IconLibrary.resolve("$pkg.unrelated", null, true) == null)
    }
    check(IconLibrary.find("bilibili")!!.matches("B站"))
    check(IconLibrary.find("wechat")!!.matches("weixin"))
    check(IconLibrary.find("xianyu")!!.matches("咸鱼"))
    check(IconLibrary.find("boss")!!.matches("boss 直聘"))
    check(IconLibrary.find("zhilian")!!.matches("zhilianzhaopin"))
    check(IconLibrary.find("xiaoheihe")!!.matches("HeyBox"))
    check(IconLibrary.find("tapglobal")!!.matches("TapTap Global"))
    check(IconLibrary.find("boss")!!.category == "招聘")
    check(IconLibrary.find("taptap")!!.category == "游戏")
    check(IconLibrary.find("eleme")!!.matches("饿了么"))
    check(IconLibrary.find("doubao") == null)
    check(IconLibrary.currentChoice("doubao") == null)
    check(IconLibrary.currentChoice("qwen") == "qwen")
    check(IconLibrary.currentChoice(IconLibrary.ORIGINAL) == IconLibrary.ORIGINAL)
    for (choice in listOf(null, "doubao", IconLibrary.ORIGINAL)) {
        check(IconLibrary.resolve("com.larus.nova", choice, true) == null)
    }
    check(IconLibrary.resolve("com.larus.nova", "qq", true)?.key == "qq")
    check(IconLibrary.resolve("com.tencent.mobileqq", "doubao", true)?.key == "qq")
    for (pkg in listOf("com.vivo.health","com.vivo.exhealth")) {
        check(IconLibrary.resolve(pkg, null, true)?.key == "vhealth")
    }
    for (pkg in listOf("com.miHoYo.Yuanshen", "com.miHoYo.hkrpg", "com.miHoYo.GenshinImpact",
        "com.tencent.tmgp.sgame", "com.tencent.tmgp.pubgmhd", "com.poe.app", "com.figma.app")) {
        check(IconLibrary.resolve(pkg, null, true) == null)
    }
    for (key in listOf("qq", "jd", "pdd", "xianyu", "windows", "bank", "book", "parcel")) {
        check(IconLibrary.resolve("manual", key, false)?.key == key)
    }
    val second = AppInstance.id("com.tencent.mm/.Main", 10L)
    val copy = AppInstance.packageKey(second,"com.tencent.mm")
    check(IconLibrary.preference("com.tencent.mm") != IconLibrary.preference(copy))
    check(IconLibrary.resolve("not.installed", "qq", true)?.key == "qq")
    println("PASS: ${all.size} glyphs, ${packages.size} exact package mappings, search, overrides and profile isolation.")
}
