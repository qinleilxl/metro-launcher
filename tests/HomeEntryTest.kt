package com.metrostart.launcher

fun main() {
    val entry = TileWave.Entry()
    // OriginOS stops Home and sends it a fresh HOME intent when dismissing Recents.
    repeat(3) {
        entry.paused(1000L, false)
        check(!entry.consume(away = true))
    }
    // Launch flip disabled. A real app launch still gets one return animation.
    entry.launched(2000L)
    entry.paused(2010L, false)
    check(entry.consume(true))
    check(!entry.consume(true))
    // Launch flip, then a second trip to Recents.
    entry.paused(3100L, true)
    check(entry.consume(true))
    entry.paused(3200L, false)
    check(!entry.consume(true))
    // Screen off, a focus-only return, or a launch which never left Home.
    entry.launched(4000L)
    entry.paused(4010L, true)
    check(!entry.consume(false))
    entry.launched(5000L)
    entry.paused(8000L, false)
    check(!entry.consume(true))
    println("PASS: returning directly from Recents stays still, real app returns animate once")
}
