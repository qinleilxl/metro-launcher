package com.metrostart.launcher

internal enum class ActivationState {
    IDLE, WAITING, PAIRING, CONNECTING, CONNECTED, PAIR_FAILED, NEED_DEBUGGING, FAILED, EXPIRED
}

internal object ActivationPolicy {
    const val REPLY_TTL = 180_000L
    const val CONNECT = "_adb-tls-connect._tcp"
    const val PAIR = "_adb-tls-pairing._tcp"

    fun validCode(code: String) = code.length == 6 && code.all { it in '0'..'9' }
    fun accept(type: String, wanted: String, local: Boolean, port: Int) =
        (wanted == PAIR || wanted == CONNECT) && local && port in 1..65535 &&
            type.trim('.').equals(wanted, ignoreCase = true)

    fun canResume(state: ActivationState, auto: Boolean, paired: Boolean, connected: Boolean) =
        auto && paired && !connected && state != ActivationState.WAITING &&
            state != ActivationState.PAIRING && state != ActivationState.CONNECTING
}
