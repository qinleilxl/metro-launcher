package com.metrostart.launcher

import java.io.File

fun main() {
    val revision = Any()
    fun ticket(tag: String = "fr", version: Int? = 2, enabled: Boolean = true, active: Any = revision) =
        PackUpdate.current(tag, version, enabled, active)
    for (tag in listOf("zh-Hans", "en", "system", "missing")) check(ticket(tag) == null)
    check(ticket(version = null) == null && ticket(version = PackSource.LATEST) == null)
    for (version in 1 until PackSource.LATEST) check(ticket(version = version) != null)
    check(ticket(enabled = false) == null)
    val active = requireNotNull(ticket())
    val pack = PackSource.verify(File("language-packs/metro-fr.json").readBytes())
    val other = PackSource.verify(File("language-packs/metro-it.json").readBytes())
    val old = PackSource.Pack("fr", "4d30be85bdb16c1d6475c073054bf48a7301c68d5ae1e731012a51bf9a66d02c", byteArrayOf())
    var writes = 0
    fun save(result: PackSource.Pack) {
        check(result == pack)
        writes++
    }
    // Switching away and back, removing the pack, opting out and completing
    // a manual upgrade all invalidate an outstanding background request.
    for (changed in listOf(ticket("it"), ticket(active = Any()), ticket(version = null),
            ticket(enabled = false), ticket(version = PackSource.LATEST))) {
        check(!active.applyIfCurrent(pack, changed, ::save))
    }
    check(!active.applyIfCurrent(other, ticket(), ::save))
    check(!active.applyIfCurrent(old, ticket(), ::save))
    check(writes == 0 && active.applyIfCurrent(pack, ticket(), ::save) && writes == 1)
    println("PASS: active installed language only, opt-out, deletion, stale results and no downgrade.")
}
