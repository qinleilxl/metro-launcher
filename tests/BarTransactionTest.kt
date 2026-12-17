package com.metrostart.launcher

private class FakeBar : BarStore {
    var full = 0
    var mode = 0
    var recovery = false
    var failJournal = false
    var failFull = false
    var failMode = false
    var readable = true
    var writes = 0

    override fun read() = if (readable) full to mode else null
    override fun pending() = recovery
    override fun mark(value: Boolean): Boolean {
        if (failJournal) return false
        recovery = value
        return true
    }
    override fun setFullScreen(value: Int): Boolean {
        check(recovery)
        writes++
        if (failFull) return false
        full = value
        return true
    }
    override fun setNavigation(value: Int): Boolean {
        check(recovery)
        writes++
        if (failMode) return false
        mode = value
        return true
    }
}

fun main() {
    val store = FakeBar()
    val txn = BarTransaction(store)
    with(store) {
        check(readyToRevoke())
        mode = 2
        check(!readyToRevoke())
        check(!txn.hide() && txn.restore() && writes == 0)
        mode = 0
        failJournal = true
        check(!txn.hide() && writes == 0)
        failJournal = false
        readable = false
        check(!readyToRevoke())
        check(!txn.hide() && writes == 0)
        readable = true
        failMode = true
        check(!txn.hide() && full == 0 && !recovery)
        failMode = false
        check(txn.hide() && read() == BarTransaction.HIDDEN && recovery)
        check(!readyToRevoke())
        check(!txn.hide())
        failFull = true
        check(!txn.restore() && recovery && mode == 0)
        check(!readyToRevoke())
        failFull = false
        check(BarTransaction(store).restore() && !recovery && read() == BarTransaction.BUTTONS)
        check(txn.hide())
        mode = 0
        full = 0
        check(!readyToRevoke())
        val count = writes
        check(txn.restore() && !recovery && writes == count)
        check(readyToRevoke())
        check(txn.hide())
        check(txn.restore() && !recovery && read() == BarTransaction.BUTTONS)
    }
    println("Navigation journal, partial failures and recovery passed")
}
