package com.metrostart.launcher

fun main() = with(ActivationPolicy) {
    check(validCode("012345"))
    for (invalid in listOf("", "12345", "0000000", "123 45", "００００００", "1a2345"))
        check(!validCode(invalid))
    for (type in listOf(PAIR, CONNECT)) {
        check(accept(".$type.", type, true, 37001))
        check(accept(type, type, true, 65535))
        check(!accept(type, type, false, 37001))
        check(!accept(type, type, true, 0))
        check(!accept(type, type, true, 65536))
        check(!accept("_adb._tcp", type, true, 5555))
    }
    check(!accept(PAIR, CONNECT, true, 32000))
    check(!accept(CONNECT, PAIR, true, 32000))
    check(!accept("_http._tcp", "_http._tcp", true, 80))
    for (state in ActivationState.entries) {
        check(!canResume(state, false, true, false))
        check(!canResume(state, true, false, false))
        check(!canResume(state, true, true, true))
        val busy = state in setOf(ActivationState.WAITING, ActivationState.PAIRING, ActivationState.CONNECTING)
        check(canResume(state, true, true, false) == !busy)
    }
    println("Local ADB pairing, discovery and reconnection rules OK")
}
