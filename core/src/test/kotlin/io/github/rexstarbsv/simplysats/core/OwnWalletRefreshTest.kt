// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.LedgerStatus
import io.github.rexstarbsv.simplysats.core.data.LedgerView
import io.github.rexstarbsv.simplysats.core.data.NoLedger
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.net.NetworkSession
import io.github.rexstarbsv.simplysats.core.vm.SendViewModel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Picking one of your own wallets: the refresh runs off the screen's thread, and the address is called fresh only when the pass completed. */
class OwnWalletRefreshTest {

    private class Ledger(val notice: Notice, val age: Long?, val onRefresh: () -> Unit = {}) : LedgerView by NoLedger {
        override fun refresh(walletId: String) = onRefresh()
        override fun status(walletId: String) = LedgerStatus(notice, age, false)
    }

    private fun rig(ledger: LedgerView): Pair<SendViewModel, TestEnv> {
        val env = TestEnv(seeded = 2)
        val services = env.services.withLedger(ledger).also { it.net = NetworkSession(startOnline = true) }
        return SendViewModel(services, env.settings) to env
    }

    @Test fun a_failed_pass_leaves_the_address_marked_unrefreshed() {
        for (l in listOf(Ledger(Notice.NO_HEADERS, 0), Ledger(Notice.NONE, null), Ledger(Notice.NONE, 3_600_000))) {
            val (s, _) = rig(l)
            val d = s.ownDestinations().first()
            s.chooseOwnWallet(d)
            if (s.state.pendingOwnDestination != null) s.confirmOwnWallet()
            assertNotNull(s.state.ownDestination, "the wallet was filled in")
            assertTrue(s.state.ownAddressUnrefreshed, "a pass that did not complete is not a refresh")
        }
    }

    @Test fun a_completed_pass_marks_the_address_refreshed() {
        val (s, _) = rig(Ledger(Notice.NONE, 0))
        s.chooseOwnWallet(s.ownDestinations().first())
        if (s.state.pendingOwnDestination != null) s.confirmOwnWallet()
        assertNotNull(s.state.ownDestination)
        assertFalse(s.state.ownAddressUnrefreshed)
    }

    @Test fun the_form_is_busy_during_the_pass_and_a_later_edit_wins_over_its_result() {
        val inPass = CountDownLatch(1)
        val release = CountDownLatch(1)
        val (s, _) = rig(Ledger(Notice.NONE, 0) { inPass.countDown(); release.await(10, TimeUnit.SECONDS) })
        val d = s.ownDestinations().first()
        val t = Thread { s.chooseOwnWallet(d); if (s.state.pendingOwnDestination != null) s.confirmOwnWallet() }
        t.start()
        if (s.state.pendingOwnDestination != null || !inPass.await(2, TimeUnit.SECONDS)) {
            // the warning came first: agree to it on the screen's thread, then wait for the pass
            t.join()
            val again = Thread { s.confirmOwnWallet() }
            again.start()
            assertTrue(inPass.await(5, TimeUnit.SECONDS))
            check(s, release, again)
        } else check(s, release, t)
    }

    @Test fun a_wipe_during_the_pass_wins_over_its_result_and_frees_the_form() {
        val inPass = CountDownLatch(1)
        val release = CountDownLatch(1)
        val (s, _) = rig(Ledger(Notice.NONE, 0) { inPass.countDown(); release.await(10, TimeUnit.SECONDS) })
        val d = s.ownDestinations().first()
        val t = Thread { s.chooseOwnWallet(d); if (s.state.pendingOwnDestination != null) s.confirmOwnWallet() }
        t.start()
        if (!inPass.await(2, TimeUnit.SECONDS)) {
            t.join()
            val again = Thread { s.confirmOwnWallet() }
            again.start()
            assertTrue(inPass.await(5, TimeUnit.SECONDS))
            wipeAndRelease(s, release, again)
        } else wipeAndRelease(s, release, t)
    }

    private fun wipeAndRelease(s: SendViewModel, release: CountDownLatch, t: Thread) {
        assertTrue(s.state.working)
        s.wipe()
        assertFalse(s.state.working, "the wipe frees the form")
        release.countDown()
        t.join(10_000)
        assertEquals("", s.state.input, "the late pick wrote nothing after the wipe")
        assertEquals(null, s.state.ownDestination)
        assertFalse(s.state.working)
    }

    private fun check(s: SendViewModel, release: CountDownLatch, t: Thread) {
        assertTrue(s.state.working, "Send is disabled while the pass runs")
        s.setInput("typed by hand")
        release.countDown()
        t.join(10_000)
        assertEquals("typed by hand", s.state.input, "the late pick did not overwrite the edit")
        assertEquals(null, s.state.ownDestination)
        assertFalse(s.state.working, "the form is free again")
    }
}
