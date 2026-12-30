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

    val stuck = ListenerRetry()
    check(!stuck.beginReset(500))
    stuck.requested(500)
    check(stuck.beginReset(3000))
    stuck.connected(3001)
    stuck.resume()
    check(!stuck.beginReset(62999, failedReads = true))
    check(stuck.beginReset(63000, failedReads = true))
    check(!stuck.beginReset(63001, failedReads = true))

    val sync = NoticeSync()
    check(!sync.ready && sync.due(0))
    check(sync.read(0, 4, true) == NoticeSync.Result.ACCEPT)
    check(sync.ready && !sync.due(29999) && sync.due(30000))
    // A ranking/snapshot mismatch or an exception should not look like a clear.
    check(sync.read(30000, 0, true) == NoticeSync.Result.RETRY_SOON)
    check(!sync.ready)
    check(sync.read(30010, null, false) == NoticeSync.Result.RETRY_SOON)
    check(sync.read(30600, null, false) == NoticeSync.Result.RETRY_LATER)
    check(sync.read(33100, 0, true) == NoticeSync.Result.RECONNECT)
    check(!sync.ready)
    check(sync.read(33120, 0, false) == NoticeSync.Result.ACCEPT && sync.ready)
    check(sync.read(36000, null, false) == NoticeSync.Result.RETRY_SOON)
    check(sync.read(36600, 2, false) == NoticeSync.Result.ACCEPT && sync.ready)
    sync.reset()
    check(!sync.ready && sync.due(36700))
    check(sync.read(40000, null, false) == NoticeSync.Result.RETRY_SOON)
    sync.reset()
    check(sync.read(45000, 0, true) == NoticeSync.Result.RETRY_SOON)
    println("PASS: missed listener callbacks, reset cooldown, silent reads, failed snapshots and real clears.")
}
