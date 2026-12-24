package com.metrostart.launcher

fun main() {
    val retry = ListenerRetry()
    var now = 0L
    fun requestAfter(delay: Long) {
        check(retry.delayMs(now) == delay) { "at $now expected $delay, got ${retry.delayMs(now)}" }
        now += delay
        retry.requested(now)
    }
    // Scheduling and cancelling without dispatch must not advance the stage.
    check(retry.delayMs(0) == 500L && retry.delayMs(200) == 500L)
    for (delay in listOf(500L, 2500L, 8000L, 30_000L, 60_000L)) requestAfter(delay)
    check(now == 101_000L)
    repeat(24) { requestAfter(300_000L) }
    // A delayed or cancelled timer is not evidence that the connection recovered.
    check(retry.delayMs(now + 600_000L) == 300_000L)

    retry.connected(now)
    check(retry.delayMs(now) == null)
    now += 1000L
    retry.disconnected(now)
    requestAfter(300_000L)
    retry.connected(now)
    now += 30_000L
    retry.disconnected(now)
    requestAfter(500L)

    // Unlock and return to Home restart the quick phase without spamming Android.
    now += 100L
    retry.resume()
    requestAfter(2400L)
    requestAfter(2500L)
    requestAfter(8000L)
    check(retry.delayMs(now) == 30_000L)
    now += 5000L
    retry.resume()
    requestAfter(500L)
    retry.connected(now)
    retry.resume()
    check(retry.delayMs(now) == null)
    println("PASS: staged listener recovery, five-minute cadence, flapping, cooldown and foreground resets.")
}
