// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.ledger.LedgerHub
import io.github.rexstarbsv.simplysats.core.ledger.LedgerNetwork
import io.github.rexstarbsv.simplysats.core.ledger.StateUnavailable
import io.github.rexstarbsv.simplysats.core.model.Balance
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.radio.QuietRadios
import io.github.rexstarbsv.simplysats.core.send.SecondOperatorCheck
import io.github.rexstarbsv.simplysats.core.send.SpendCheck
import io.github.rexstarbsv.simplysats.core.send.WalletSpender
import io.github.rexstarbsv.simplysats.core.vault.DeviceSeal
import io.github.rexstarbsv.simplysats.core.vm.AddressesViewModel
import io.github.rexstarbsv.simplysats.core.vm.HistoryViewModel
import io.github.rexstarbsv.simplysats.core.vm.HomeViewModel
import io.github.rexstarbsv.simplysats.core.vm.MoveBannerState
import io.github.rexstarbsv.simplysats.core.vm.SendError
import io.github.rexstarbsv.simplysats.core.vm.SendViewModel
import io.github.rexstarbsv.simplysats.core.vm.WalletFigure
import java.io.File
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A wallet whose saved history cannot be read shows no figure anywhere, refuses to send, and recovers on Retry. */
class HistoryUnavailableTest {
    private val goodAddress = "1BoatSLRHtKNngkdXEeobR76b53LETtpyT"

    private fun info(r: LedgerRig) = WalletInfo(
        "w1", "W", ColdLevel.ONE, TestnetSeals.wallet(r.account.pubKey), true, true, 24, false,
    )

    private class Faulty { var fault = true }

    private fun hubOver(r: LedgerRig, f: Faulty, now: () -> Long): LedgerHub {
        val seals = TestnetSeals
        return LedgerHub({ listOf(info(r)) }, { r.xpub }, seals, r.store, now) { _, _ ->
            if (f.fault) throw StateUnavailable() else r.ledger()
        }
    }

    private val inner = object : io.github.rexstarbsv.simplysats.core.data.WalletNetwork {
        override fun balance(id: String) = Balance(13_581_678, 180_000)
        override fun route() = RouteState.TOR
        override fun retryRoute() {}
    }

    @Test
    fun `an unreadable saved history is no balance at all, never zero, and nothing is taken from the inner network`() {
        LedgerRig().use { r ->
            val f = Faulty()
            val hub = hubOver(r, f) { 0L }
            val net = LedgerNetwork(inner, hub)
            assertNull(net.balance("w1"))
            assertTrue(hub.unreadable("w1"))
            assertNull(hub.receiveAddress("w1"))
            assertTrue(hub.page("w1", 0, 10).isEmpty())
        }
    }

    @Test
    fun `a seal fault is unreadable too`() {
        LedgerRig().use { r ->
            val seals = TestnetSeals
            val hub = LedgerHub({ listOf(info(r)) }, { r.xpub }, seals, r.store, { 0L }) { _, _ -> throw DeviceSeal.SealFault(IllegalStateException("busy")) }
            assertNull(LedgerNetwork(inner, hub).balance("w1"))
        }
    }

    @Test
    fun `a wallet with no scan by design is not unreadable`() {
        LedgerRig().use { r ->
            val seals = TestnetSeals
            val notYet = info(r).copy(backupPassed = false)
            val hub = LedgerHub({ listOf(notYet) }, { r.xpub }, seals, r.store, { 0L }) { _, _ -> throw StateUnavailable() }
            assertFalse(hub.unreadable("w1"))
            assertEquals(Balance(0, 0), LedgerNetwork(inner, hub).balance("w1"))
            assertFalse(hub.unreadable("nobody"))
        }
    }

    @Test
    fun `Retry reads the state again at once and recovers, the pause alone does not`() {
        LedgerRig().use { r ->
            r.pay(0, 0, 25_000, mine = true)
            r.ledger().refresh()
            val f = Faulty()
            val now = 1_000L
            val hub = hubOver(r, f) { now }
            val net = LedgerNetwork(inner, hub)
            assertNull(net.balance("w1"))
            f.fault = false
            assertNull(net.balance("w1"), "inside the pause the hub does not ask again")
            hub.retryHistory("w1")
            assertEquals(25_000L, net.balance("w1")!!.proven)
            assertFalse(hub.unreadable("w1"))
            assertNotNull(hub.receiveAddress("w1"))
        }
    }

    @Test
    fun `a send is refused with the same plain answer and nothing is planned or sent`() {
        SendFlowRig().use { r ->
            r.fund(0, 1_000_000)
            val sent = ArrayList<String>()
            fun spender(info: WalletInfo) = WalletSpender(
                { info }, { null }, { r.lr.xpub }, r.accounts, { _, _ -> sent += "broadcast"; throw AssertionError("no broadcast") },
                r.seals, r.addressVersion, r.secrets, SpendCheck { e, c, h -> SecondOperatorCheck.run(e, c, allowOne = false, held = h) }, { r.lr.now },
                { a, f -> WalletSpender.signFrozen(a, f) }, null, QuietRadios, { null }, { _, _ -> null }, { true },
            )
            val spender = spender(r.info)
            assertEquals(Prepared.HistoryUnavailable, spender.prepare("w1", r.outside, 200_000))
            assertEquals(Prepared.HistoryUnavailable, spender.prepare("w1", r.outside, null))
            assertEquals(Prepared.HistoryUnavailable, spender.preparePayMail("w1", "ann@example.org", 200_000, false))
            assertTrue(sent.isEmpty())
            assertEquals(
                Prepared.NotSupported, spender(r.info.copy(watchOnly = true)).prepare("w1", r.outside, 200_000),
                "a wallet that never sends keeps its own answer",
            )
        }
    }

    @Test
    fun `Home shows no balance, no address and no request while the history is unreadable, and Retry brings them back`() {
        val env = TestEnv(seeded = 1)
        val home = HomeViewModel(env.services, env.settings)
        assertNotNull(home.state.balance)
        env.backend.historyUnavailable = true
        home.refresh()
        assertNull(home.state.balance)
        assertTrue(home.state.historyUnavailable)
        assertNull(home.state.address)
        assertNull(home.qrPayload)
        assertNull(home.fiatBalance(Locale.US))
        home.openActions(); assertFalse(home.state.actionsOpen)
        home.openRequest(); assertFalse(home.state.requestOpen)
        home.newAddress(); assertFalse(home.state.guardBlocked, "no 'gap limit' notice for a history that cannot be read")
        home.showGuard(); assertFalse(home.state.guardBlocked)
        env.backend.historyUnavailable = false
        home.retryHistory()
        assertFalse(home.state.historyUnavailable)
        assertNotNull(home.state.balance)
        assertNotNull(home.state.address)
    }

    @Test
    fun `the wallet list says unavailable, never a number, for an unreadable wallet`() {
        val env = TestEnv(seeded = 1)
        val home = HomeViewModel(env.services, env.settings)
        val id = home.state.current!!.id
        env.backend.historyUnavailable = true
        assertNull(home.walletProven(id))
        assertNull(home.fiatWallet(id, Locale.US))
        assertEquals(WalletFigure.Unavailable, home.walletFigure(id, Locale.US))
    }

    @Test
    fun `a pending move is never offered as finished while the history cannot be read`() {
        val env = TestEnv(seeded = 1)
        val w = env.backend.wallets().first().copy(movePending = true)
        val status = io.github.rexstarbsv.simplysats.core.data.LedgerStatus(io.github.rexstarbsv.simplysats.core.ledger.Notice.NONE, 1_000L, false)
        assertEquals(MoveBannerState.CAN_FINISH, io.github.rexstarbsv.simplysats.core.vm.moveBannerState(w, Balance(0, 0), status))
        assertEquals(MoveBannerState.WAITING, io.github.rexstarbsv.simplysats.core.vm.moveBannerState(w, null, status))
    }

    @Test
    fun `History shows no figure and no row while unreadable, and Retry reads it again`() {
        val env = TestEnv(seeded = 1)
        env.backend.historyUnavailable = true
        val h = HistoryViewModel(env.services, env.settings)
        assertTrue(h.state.unavailable)
        assertNull(h.balance)
        assertTrue(h.state.rows.isEmpty())
        assertNull(h.fiatBalance(Locale.US))
        h.loadMore()
        assertTrue(h.state.rows.isEmpty())
        env.backend.historyUnavailable = false
        h.retryHistory()
        assertFalse(h.state.unavailable)
        assertNotNull(h.balance)
        assertTrue(h.state.rows.isNotEmpty())
    }

    @Test
    fun `the address lists show nothing while unreadable`() {
        val env = TestEnv(seeded = 1)
        val a = AddressesViewModel(env.services)
        assertTrue(a.rows().isNotEmpty())
        env.backend.historyUnavailable = true
        assertTrue(a.historyUnavailable)
        assertTrue(a.rows().isEmpty())
        env.backend.historyUnavailable = false
        a.retryHistory()
        assertFalse(a.historyUnavailable)
    }

    @Test
    fun `Send max and Send are refused with the plain answer, and Retry clears it`() {
        val env = TestEnv(seeded = 1)
        env.backend.historyUnavailable = true
        val s = SendViewModel(env.services, env.settings)
        assertTrue(s.historyUnavailable)
        assertNull(s.maxSats)
        s.sendMax()
        assertEquals(SendError.HISTORY_UNAVAILABLE, s.state.error)
        assertEquals("", s.state.amountText)
        assertFalse(s.state.max)
        s.setInput(goodAddress); s.setAmount("0.001"); s.send()
        assertEquals(SendError.HISTORY_UNAVAILABLE, s.state.error)
        assertNull(s.state.quote)
        env.backend.historyUnavailable = false
        s.retryHistory()
        assertNull(s.state.error)
        s.send()
        assertNotNull(s.state.quote)
        assertIs<Long>(s.maxSats)
    }

    @Test
    fun `the planner's answer reaches the screen even when the check before it passed`() {
        val env = TestEnv(seeded = 1)
        val s = SendViewModel(env.services, env.settings)
        s.setInput(goodAddress); s.setAmount("0.001")
        env.backend.historyUnavailable = true
        s.send()
        assertEquals(SendError.HISTORY_UNAVAILABLE, s.state.error)
    }

    @Test
    fun `no screen reads a figure from an unavailable state, and no code turns the missing history into zero`() {
        val main = listOf(File("src/main/kotlin"), File("../app/src/main/kotlin"))
        val texts = main.flatMap { dir -> dir.walkTopDown().filter { it.extension == "kt" }.map { it.path to it.readText() }.toList() }
        val sentinel = Regex("""balance\([^)]*\)\s*(\?:|!!)|\.balance\s*(\?:|!!)|hub\.balance\([^)]*\)\s*\?:""")
        for ((path, text) in texts) assertFalse(sentinel.containsMatchIn(text), "$path turns an unavailable balance into a number")
        val screens = File("../app/src/main/kotlin/io/github/rexstarbsv/simplysats/ui")
        val home = File(screens, "HomeScreen.kt").readText()
        assertTrue(home.contains("val balance = st.balance") && home.contains("if (balance == null)"), "Home draws the balance only from a known one")
        assertFalse(home.contains("st.balance.proven") || home.contains("st.balance.reportedOnly") || home.contains("st.balance.immature"))
        val hist = File(screens, "HistoryScreen.kt").readText()
        assertTrue(hist.contains("val balance = vm.balance") && hist.contains("if (balance == null)") && hist.contains("return@ScreenScaffold"), "History stops before any figure")
        val send = File(screens, "SendScreens.kt").readText()
        assertTrue(send.contains("vm.maxSats?.let"), "Send max shows a figure only from a known maximum")
        val addresses = File(screens, "AddressScreens.kt").readText()
        assertTrue(addresses.contains("vm.historyUnavailable") && addresses.contains("return@ScreenScaffold"))
    }
}
