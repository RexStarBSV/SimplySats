// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.LedgerStatus
import io.github.rexstarbsv.simplysats.core.data.LedgerView
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.model.Age
import io.github.rexstarbsv.simplysats.core.model.ScanProgress
import io.github.rexstarbsv.simplysats.core.net.NetworkSession
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScanProgressTest {
    @Test
    fun `the line reads total, the split only once both chains began, and the time in the age units`() {
        assertFalse(ScanProgress().started)
        assertTrue(ScanProgress(0, 0, 3).started)
        val p = ScanProgress(receive = 220, change = 0, elapsedSeconds = 150)
        assertEquals(220, p.total)
        assertFalse(p.split, "the change side has not begun")
        assertEquals(Age(Age.AgeUnit.MINUTES, 2), p.elapsed)
        val q = ScanProgress(receive = 220, change = 120, elapsedSeconds = 240)
        assertEquals(340, q.total)
        assertTrue(q.split)
        assertEquals(Age(Age.AgeUnit.MINUTES, 4), q.elapsed, "Checked 340 addresses, 4 min")
        assertEquals(Age(Age.AgeUnit.SECONDS, 45), ScanProgress(1, 0, 45).elapsed)
    }

    @Test
    fun `a later reading never takes a figure back`() {
        val p = ScanProgress(100, 20, 30).with(80, 40, 20)
        assertEquals(ScanProgress(100, 40, 30), p)
    }

    private class Scan : LedgerView {
        var receive = 0
        var change = 0
        var during: () -> Unit = {}
        override fun status(walletId: String) = LedgerStatus(Notice.NONE, null, false, checkedReceive = receive, checkedChange = change)
        override fun refresh(walletId: String) {}
        override fun restore(walletId: String) { during() }
    }

    @Test
    fun `the screen's refresh takes the scan's own counters and the clock, and only while the scan runs`() {
        val env = TestEnv()
        val scan = Scan()
        val src = TestEnv().setup
        src.chooseNew(); src.nextFromOptions(); src.nextFromPassphrase()
        val words = src.state.shownWords
        val setup = SetupViewModel(env.services.withLedger(scan).also { it.net = NetworkSession(startOnline = true) })
        setup.chooseRestore()
        words.forEachIndexed { i, w -> setup.setWord(i, w) }
        setup.submitRestoreWords(); setup.confirmRestoreSeal()

        scan.receive = 99
        setup.refreshScanProgress()
        assertEquals(ScanProgress(), setup.state.scanProgress, "no scan runs: nothing is read")

        var ran = false
        scan.receive = 0
        scan.during = {
            ran = true
            scan.receive = 20; env.now += 5_000; setup.refreshScanProgress()
            assertEquals(ScanProgress(20, 0, 5), setup.state.scanProgress)
            scan.receive = 60; scan.change = 20; env.now += 62_000; setup.refreshScanProgress()
            assertEquals(ScanProgress(60, 20, 67), setup.state.scanProgress)
            scan.receive = 40; env.now += 1_000; setup.refreshScanProgress()
            assertEquals(ScanProgress(60, 20, 68), setup.state.scanProgress, "monotonic even if a reading is lower")
        }
        setup.runRestoreScan()
        assertTrue(ran)
        scan.receive = 500
        setup.refreshScanProgress()
        assertEquals(ScanProgress(60, 20, 68), setup.state.scanProgress, "after the scan the figures stay as they were")
    }
}
