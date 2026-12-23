// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.*
import io.github.rexstarbsv.simplysats.core.data.*
import io.github.rexstarbsv.simplysats.core.electrum.*
import io.github.rexstarbsv.simplysats.core.ledger.WalletLedger
import io.github.rexstarbsv.simplysats.core.model.*
import io.github.rexstarbsv.simplysats.core.net.NetworkSession
import io.github.rexstarbsv.simplysats.core.paymail.*
import io.github.rexstarbsv.simplysats.core.radio.FakeRadios
import io.github.rexstarbsv.simplysats.core.send.*
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import io.github.rexstarbsv.simplysats.core.vm.*
import io.github.rexstarbsv.simplysats.core.Chain
import io.github.rexstarbsv.simplysats.core.Endpoint
import java.util.Random
import kotlin.test.*

/** an operator takes the post, then the answer is lost. Real transport, real session gate, fake Tor proxy. */
class LostAnswerHoldTest {
    enum class Ev { DROP, OFFLINE, TOR_STOPS }
    private val words = "legal winner thank year wave sausage worth useful legal winner thank yellow"
    private val hosts = (0 until 3).map { Endpoint.onionFor(ByteArray(32) { i -> (i * 7 + it + 3).toByte() }) }
    private val outside = Address.p2pkh(Bip32.fromSeed(ByteArray(32) { 9 }).pubKey, Address.P2PKH_TESTNET)

    private class W(val r: LedgerRig, val net: NetworkSession, val tor: PoolSocks) {
        @Volatile var torUp = true
        val electrum = TorElectrumTransport({ net.torProxy { if (torUp) tor.proxy else null } }, allowances = net::allowances, gate = net)
        @Volatile var locked = false
        val radios = FakeRadios()
        fun fire(e: Ev) { when (e) { Ev.DROP -> {}; Ev.OFFLINE -> net.goOffline(); Ev.TOR_STOPS -> torUp = false } }
        fun back() { net.goOnline(); torUp = true }
    }

    private fun world(account: Bip32? = null, block: (W) -> Unit) {
        val chain = TestChain(Chain.REGTEST.startStore())
        val rig = ChainRig(chain, 3, hosts = hosts)
        (if (account == null) LedgerRig(chain, rig) else LedgerRig(chain, rig, account = account)).use { r ->
            rig.actBeforeLie = true
            PoolSocks(serve = { h, _, s -> rig.serveSocket(h, s) }).use { tor -> block(W(r, NetworkSession(startOnline = true), tor)) }
        }
    }

    private fun spender(w: W, ledger: WalletLedger, level: ColdLevel = ColdLevel.ONE, host: PayMailHost? = null): WalletSpender {
        val info = WalletInfo("w1", "W", level, TestnetSeals.wallet(w.r.account.pubKey), false, true, 12, false)
        val acc = object : AccountOpener {
            override fun <T> open(walletId: String, secret: String, passphrase: String, block: (Bip32) -> T) = VaultOutcome.Done(block(w.r.account))
        }
        val b = Broadcaster(w.electrum, w.r.rig.operators, Random(2))
        return WalletSpender({ info }, { ledger }, { w.r.xpub }, acc, { t, c -> b.send(t, c) }, TestnetSeals, Address.P2PKH_TESTNET, SelectionSecrets(),
            payMail = host, radios = w.radios, sessionLocked = { w.locked })
    }

    private fun checkHeld(w: W, ledger: WalletLedger, s: WalletSpender, name: String) {
        assertTrue(ledger.pending().single().let { it.mayHaveGoneOut && it.handedOver }, name)
        assertEquals(0L, s.maxSendable("w1"), name)
        w.back()
        assertIs<Prepared.Insufficient>(s.prepare("w1", outside, 100_000), "$name: a second payment must not be possible")
        val again = w.r.ledger()
        assertTrue(again.pending().single().mayHaveGoneOut, "$name restart")
        again.refresh()
        assertEquals(1, again.pending().size, "$name: listed or not, still held")
        assertIs<Prepared.Insufficient>(spender(w, again).prepare("w1", outside, 100_000))
    }

    @Test fun `level 1, own wallet and app lock in flight, for every event`() {
        for (e in Ev.values()) for (second in listOf("same", "refuses")) world { w ->
            w.r.pay(0, 0, 400_000, true)
            val ledger = w.r.ledger().also { it.refresh() }
            val s = spender(w, ledger)
            val q = assertIs<Prepared.Ready>(s.prepare("w1", outside, 100_000)).quote
            var n = 0
            w.r.rig.lie = { m, _, _ ->
                if (m != ChainRig.BROADCAST) null else if (n++ == 0) {
                    // killed here: what a new process would read
                    val dead = w.r.ledger()
                    assertTrue(dead.pending().single().let { it.mayHaveGoneOut && it.handedOver }, "kill in flight keeps the hold")
                    assertEquals(0, ledger.releaseMayHaveGoneOut(), "nothing in flight can be released")
                    w.locked = true
                    s.discard("w1")
                    w.fire(e)
                    Reply.Disconnect
                } else if (second == "refuses") Reply.Error(1, "txn-mempool-conflict") else Reply.Disconnect
            }
            val res = s.send("w1", q, "x", "")
            assertIs<SendResult.MayHaveGoneOut>(res)
            assertTrue(n >= 1)
            w.r.rig.lie = { _, _, _ -> null }
            w.locked = false
            checkHeld(w, ledger, s, "level1 $e/$second")
        }
    }

    @Test fun `nothing left - offline before the post`() {
        for (e in listOf(Ev.OFFLINE, Ev.TOR_STOPS)) world { w ->
            w.r.pay(0, 0, 400_000, true)
            val ledger = w.r.ledger().also { it.refresh() }
            val s = spender(w, ledger)
            val q = assertIs<Prepared.Ready>(s.prepare("w1", outside, 100_000)).quote
            w.fire(e)
            val before = w.r.rig.count(ChainRig.BROADCAST)
            assertIs<SendResult.NotSent>(s.send("w1", q, "x", ""))
            assertEquals(before, w.r.rig.count(ChainRig.BROADCAST))
            assertTrue(ledger.pending().isEmpty())
        }
    }

    @Test fun `level 2, screen left in flight`() {
        for (e in Ev.values()) world(Keygen.account(words, "")) { w ->
            w.r.pay(0, 0, 400_000, true)
            val ledger = w.r.ledger().also { it.refresh() }
            val s = spender(w, ledger, ColdLevel.TWO)
            val q = assertIs<Prepared.Ready>(s.prepare("w1", outside, 100_000)).quote
            assertIs<PaperSignResult.Signed>(s.sign("w1", q, words.toCharArray(), CharArray(0)))
            w.radios.set(wifi = true)
            var n = 0
            w.r.rig.lie = { m, _, _ -> if (m != ChainRig.BROADCAST) null else { if (n++ == 0) { s.keepThroughAbsence("w1"); s.discard("w1"); w.fire(e) }; Reply.Disconnect } }
            val res = s.broadcast("w1")
            assertIs<SendResult.MayHaveGoneOut>(res)
            assertFalse(s.hasSigned("w1"))
            w.r.rig.lie = { _, _, _ -> null }
            assertTrue(ledger.pending().single().mayHaveGoneOut)
            s.discard("w1")
            assertEquals(1, ledger.pending().size)
            assertEquals(1, w.r.ledger().pending().size)
        }
    }

    @Test fun `PayMail host has it, then no route`() {
        for (e in listOf(Ev.OFFLINE, Ev.TOR_STOPS)) for (hold in listOf(true, false)) world { w ->
            w.r.pay(0, 0, 400_000, true)
            val ledger = w.r.ledger().also { it.refresh() }
            val host = object : PayMailHost {
                override fun offer(name: PayMailName, sats: Long, direct: Boolean) = PayMailOffer(name, sats,
                    listOf(HostOutput(Address.scriptForP2pkhAddress(outside, Address.P2PKH_TESTNET)!!, sats)), "r", HostUrl("host.example", "/tx"), null, "0123456789abcdef", direct)
                override fun submit(offer: PayMailOffer, txid: String, rawHex: String, beefHex: String?): HostAnswer { w.fire(e); return HostAnswer.Lost(hold) }
            }
            val s = spender(w, ledger, host = host)
            val q = assertIs<Prepared.Ready>(s.preparePayMail("w1", "alice@host.example", 100_000, false)).quote
            val res = s.send("w1", q, "x", "")
            if (hold) { assertIs<SendResult.MayHaveGoneOut>(res); checkHeld(w, ledger, s, "paymail $e") }
            else { assertIs<SendResult.NotSent>(res); assertTrue(ledger.pending().isEmpty()) }
        }
    }

    private fun sweep(e: Ev, mode: SweepBuilder.Mode, answer: (Int, W) -> Reply, after: (SweepRig, ImportViewModel, W) -> Unit) = world { w ->
        SweepRig(w.r).use { s ->
            s.services.sweepNet = LedgerSweepNetwork(Chain.REGTEST, w.r.service, { a, v -> w.r.rig.engineOver(w.electrum, a, v) }, { w.r.now })
            val acc = Keygen.account(words, "")
            for (i in 0L..2L) s.pay(s.script(acc.child(0).child(i).pubKey), 40_000 + i)
            val vm = s.importVm()
            vm.setBox(words); vm.read(); vm.scan()
            if (vm.state.mode != mode) vm.setMode(mode)
            assertTrue(vm.state.provenSats > 0, "found ${vm.state}")
            var n = 0
            w.r.rig.lie = { m, _, _ -> if (m != ChainRig.BROADCAST) null else answer(n++, w) }
            vm.confirm()
            after(s, vm, w)
        }
    }

    @Test fun `sweep keep apart and one payment, lost, then send again offline and online`() {
        for (e in Ev.values()) for (mode in SweepBuilder.Mode.values()) sweep(e, mode, { n, w -> if (n == 0) w.fire(e); Reply.Disconnect }) { s, vm, w ->
            assertEquals(ImportPhase.UNSEEN, vm.state.phase)
            assertNotNull(vm.state.txid)
            w.net.goOffline()
            vm.retry()
            assertEquals(ImportPhase.UNSEEN, vm.state.phase)
            w.back(); w.r.rig.lie = { _, _, _ -> null }
            vm.retry()
            assertEquals(ImportPhase.DONE, vm.state.phase)
            assertEquals(if (mode == SweepBuilder.Mode.ONE_PAYMENT) 1 else 3, s.sentAll().map { it.txidHex() }.toSet().size)
        }
    }

    @Test fun `sweep reverse - a source refuses after taking the bytes`() {
        sweep(Ev.DROP, SweepBuilder.Mode.ONE_PAYMENT, { _, _ -> Reply.Error(1, "bad-txns-inputs-missingorspent") }) { s, vm, _ ->
            assertEquals(SweepError.REJECTED, vm.state.error)
        }
        sweep(Ev.OFFLINE, SweepBuilder.Mode.ONE_PAYMENT, { n, w -> if (n == 0) { Thread { Thread.sleep(150); }.start() }; if (n == 0) w.torUp = false; Reply.Error(1, "x") }) { s, vm, _ ->
            assertEquals(ImportPhase.UNSEEN, vm.state.phase)
            assertNotEquals(SweepError.NO_ROUTE, vm.state.error)
        }
    }
}
