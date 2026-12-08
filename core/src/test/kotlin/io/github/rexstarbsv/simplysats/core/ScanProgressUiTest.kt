// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.LedgerStatus
import io.github.rexstarbsv.simplysats.core.data.ScanProgress
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.vm.ScanUi
import io.github.rexstarbsv.simplysats.core.vm.cancellable
import io.github.rexstarbsv.simplysats.core.vm.scanUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The states of the progress line: idle, determinate, indeterminate, long read, stalled, cancelled, done, partial. */
class ScanProgressUiTest {
    private fun running(p: ScanProgress, setAside: Int = 0) = LedgerStatus(Notice.NONE, null, true, progress = p, setAsideHistory = setAside)

    @Test
    fun `nothing is shown for a pass under three seconds, or when nothing runs`() {
        assertEquals(ScanUi.Idle, scanUi(null, 10_000))
        assertEquals(ScanUi.Idle, scanUi(LedgerStatus(Notice.NONE, null, false), 10_000))
        assertEquals(ScanUi.Idle, scanUi(running(ScanProgress(startedMillis = 9_000, read = 5, wanted = 20)), 10_000))
        assertFalse(ScanUi.Idle.cancellable)
    }

    @Test
    fun `a known total is determinate, an unknown one indeterminate with the time so far`() {
        assertEquals(ScanUi.Determinate(34, 80, 0), scanUi(running(ScanProgress(startedMillis = 0, read = 34, wanted = 80)), 4_000))
        assertEquals(ScanUi.Determinate(80, 80, 0), scanUi(running(ScanProgress(startedMillis = 0, read = 90, wanted = 80)), 4_000), "never past its total")
        assertEquals(ScanUi.Indeterminate(12, 0, 0), scanUi(running(ScanProgress(startedMillis = 0)), 12_000))
        assertEquals(ScanUi.Indeterminate(4, 34, 0), scanUi(running(ScanProgress(startedMillis = 0, read = 34)), 4_000))
        assertTrue(scanUi(running(ScanProgress(startedMillis = 0, read = 3, wanted = 20)), 4_000).cancellable)
    }

    @Test
    fun `a long read says how much and from which server, and the set-aside count rides along`() {
        assertEquals(ScanUi.LongRead(12, 1, 2), scanUi(running(ScanProgress(startedMillis = 0, longReadBytes = 12_400_000, server = 1, read = 5, wanted = 9), setAside = 2), 4_000))
    }

    @Test
    fun `a request with no answer for five seconds is stalled, and wins over the rest`() {
        assertEquals(ScanUi.Stalled(20, 0), scanUi(running(ScanProgress(startedMillis = 0, read = 3, wanted = 20, waitingMs = 20_500, longReadBytes = 5_000_000)), 30_000))
        assertEquals(ScanUi.Determinate(3, 20, 0), scanUi(running(ScanProgress(startedMillis = 0, read = 3, wanted = 20, waitingMs = 4_000)), 30_000))
    }

    @Test
    fun `a pass the user called off says so and stays until the next one`() {
        val s = LedgerStatus(Notice.INCOMPLETE, null, false, progress = ScanProgress(startedMillis = 0, cancelled = true, finishedMillis = 9_000))
        assertEquals(ScanUi.Cancelled, scanUi(s, 10_000))
        assertEquals(ScanUi.Cancelled, scanUi(s, 900_000))
        assertFalse(ScanUi.Cancelled.cancellable)
    }

    @Test
    fun `a clean finish shows done for five seconds, one that set something aside shows partial with the count`() {
        val done = LedgerStatus(Notice.NONE, 0, false, progress = ScanProgress(startedMillis = 0, finishedMillis = 10_000))
        assertEquals(ScanUi.Done, scanUi(done, 12_000))
        assertEquals(ScanUi.Idle, scanUi(done, 16_000))
        val partial = LedgerStatus(Notice.PARTIAL, 0, false, progress = ScanProgress(startedMillis = 0, finishedMillis = 10_000), setAsideHistory = 1, setAsideLong = 2)
        assertEquals(ScanUi.Partial(3), scanUi(partial, 600_000))
    }
}
