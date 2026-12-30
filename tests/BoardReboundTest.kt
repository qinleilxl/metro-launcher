package com.metrostart.launcher

import kotlin.math.abs

fun main() {
    with(BoardRebound) {
        check(limit(0, 3f) == 0f && pull(0f, 120, 0, 0, 0f).distance == 0f)
        check(pull(0f, -60, 0, 0, 80f).distance == 0f)
        check(pull(0f, 120, 20, 140, 80f) == BoardRebound.Pull(120, 0f))
        check(pull(0f, -20, 20, 140, 80f) == BoardRebound.Pull(-20, 0f))
        check(pull(0f, -80, 20, 140, 80f).distance == pull(0f, -60, 0, 140, 80f).distance)
        check(pull(-20f, 35, 0, 140, 80f) == BoardRebound.Pull(15, 0f))
        check(pull(20f, -35, 140, 140, 80f) == BoardRebound.Pull(-15, 0f))
        // A single MOVE can traverse a very short board and reach the opposite edge.
        check(pull(-20f, 48, 0, 8, 80f).distance == pull(0f, 20, 8, 8, 80f).distance)
        for (dp in listOf(320, 480, 640, 800, 1000, 1500)) {
            for (scale in listOf(1f, 1.5f, 2.75f, 3f, 4f)) {
                val cap = limit((dp * scale).toInt(), scale)
                check(abs(cap / scale - minOf(dp * .085f, 68f)) < .001f)
                var distance = 0f
                repeat(40) {
                    val next = pull(distance, 6, 300, 300, cap).distance
                    check(pull(-distance, -6, 0, 300, cap).distance == -next)
                    check(next in distance..cap)
                    distance = next
                }
                check(abs(distance - pull(0f, 240, 300, 300, cap).distance) < .001f)
                check(pull(distance, -5, 300, 300, cap) == BoardRebound.Pull(0, distance - 5f))
                check(pull(-distance, 5, 0, 300, cap) == BoardRebound.Pull(0, 5f - distance))
                check(pull(distance, 50000, 300, 300, cap).distance == cap)
                check(pull(cap, -cap.toInt() - 1, 300, 300, cap).distance == 0f)
                check(impact(0f, scale, cap) == 0f)
                val normal = impact(1900f * scale, scale, cap)
                check(abs(normal / cap - .36f) < .001f)
                check(impact(10000f * scale, scale, cap) in normal..cap)
            }
        }
        for (hz in listOf(60, 90, 120, 144)) {
            val release = (0..hz).map { fraction(it.toFloat() / hz, false) }
            check(release.first() == 1f && release.last() == 0f)
            check(release.zipWithNext().all { (a, b) -> b <= a })
            val fling = (0..hz).map { fraction(it.toFloat() / hz, true) }
            check(fling.first() == 0f && fling.last() == 0f)
            check(abs(fling[hz / 6] - 1f) < .0001f)
            for (i in 1..hz) check(if (i <= hz / 6) fling[i] >= fling[i - 1] else fling[i] <= fling[i - 1])
        }
    }
    println("PASS: board rebound limits, density, pull resistance, reversal and fling settling")
}
