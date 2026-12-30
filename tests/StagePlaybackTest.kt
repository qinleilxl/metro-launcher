package com.metrostart.launcher

fun main() {
    val task = WindowTaskPolicy.Identity(41, 0, "video", Any(), "video")
    val playback = StagePlayback<String>()
    val commands = mutableListOf<String>()
    fun player(token: String, playing: Boolean) = StagePlayback.Session(token, playing) { pause ->
        commands.add((if (pause) "pause " else "play ") + token)
    }
    val running = player("one", true)
    val stopped = player("one", false)
    val alreadyPaused = player("two", false)
    val another = player("three", true)
    val denied = StagePlayback.Session("denied", true) { error("transport denied") }
    check(playback.update(task, true, 0) {
        check(it.owner == 0 && it.topPackage == "video")
        listOf(running, alreadyPaused, denied, running, another)
    })
    check(commands == listOf("pause one", "pause three"))
    check(!playback.update(task, false, 1000) {
        listOf(stopped, alreadyPaused, player("replacement", false), player("denied", false))
    })
    check(commands == listOf("pause one", "pause three", "play one"))
    playback.update(task, false, 1200) { listOf(stopped) }
    check(commands.size == 3)

    // A rapid return can precede the player's asynchronous pause callback.
    commands.clear()
    check(playback.update(task, true, 100) { listOf(running) })
    playback.update(task, false, 200) { listOf(running) }
    check(commands == listOf("pause one", "play one"))
    commands.clear()
    check(playback.update(task, true, 100) { listOf(running) })
    playback.update(task, false, 900) { listOf(running) }
    check(commands == listOf("pause one"))

    // A canceled return and second park must preserve ownership until a
    // confirmed return. A different task, token or profile gets no transport.
    commands.clear()
    check(playback.update(task, true, 100) { listOf(running) })
    check(playback.update(task, true, 150) { listOf(stopped) })
    playback.update(task, false, 800) { listOf(stopped) }
    check(commands == listOf("pause one", "play one"))
    for (other in listOf(null, task.copy(id = 30), task.copy(owner = 10),
            task.copy(token = Any()), task.copy(topPackage = "other"))) {
        commands.clear()
        check(playback.update(task, true, 0) { listOf(running) })
        playback.update(other, false, 1000) { listOf(stopped) }
        playback.update(task, false, 1500) { listOf(stopped) }
        check(commands == listOf("pause one"))
    }
    check(!playback.update(task, true, 0) { error("media session access denied") })
    check(!playback.update(task, true, 0) { listOf(alreadyPaused) })
    println("PASS: task-scoped stage playback, one-shot restore, rapid return and denied control")
}
