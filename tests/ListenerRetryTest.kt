package com.metrostart.launcher

fun main() {
    val retry = ListenerRetry()
    check(retry.delayMs(0) == 500L)
    // Cancelling a scheduled task before it fires consumes no attempts.
    check(retry.delayMs(200) == 500L)
    retry.requested(500)
    check(retry.delayMs(500) == 2500L)
    retry.requested(3000)
    check(retry.delayMs(3000) == 8000L)
    retry.requested(11_000)
    check(retry.delayMs(11_000) == null)
    check(retry.delayMs(25_000) == null)
    check(retry.delayMs(41_000) == 500L)
    retry.requested(41_500)
    retry.resume()
    check(retry.delayMs(41_600) == 2400L)
    check(retry.delayMs(44_000) == 500L)
    println("PASS: notification listener retries, cancellation, cooldown and independent disconnects.")
}
