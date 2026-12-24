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

        // One key is reset while SystemUI applies the other. A foreground
        // trial may repair that key once, without extending the trial.
        for (resetFull in listOf(true, false)) {
            check(txn.hide())
            if (resetFull) full = 0 else mode = 0
            val before = writes
            check(!txn.clearIfRestored() && recovery)
            check(!BarTransaction(store).checkHidden(retryPartial = true) && writes == before)
            check(!txn.checkHidden(retryPartial = false) && writes == before)
            check(txn.checkHidden(retryPartial = true) && writes == before + 1)
            check(read() == BarTransaction.HIDDEN)
            if (resetFull) full = 0 else mode = 0
            check(!txn.checkHidden(retryPartial = true) && writes == before + 1)
            check(txn.restore() && readyToRevoke())
        }
        check(txn.hide())
        full = 0
        mode = 0
        val before = writes
        check(!txn.checkHidden(retryPartial = true))
        check(txn.clearIfRestored() && readyToRevoke() && writes == before)
        check(!txn.checkHidden(retryPartial = true) && !txn.clearIfRestored())
        check(txn.hide())
        readable = false
        val hiddenWrites = writes
        check(!txn.checkHidden(retryPartial = true) && !txn.clearIfRestored() && recovery)
        readable = true
        mode = 1
        check(!BarTransaction(store).checkHidden(retryPartial = true) && writes == hiddenWrites)
        check(txn.restore() && readyToRevoke())
    }
    println("Navigation journal, partial failures and recovery passed")
}
