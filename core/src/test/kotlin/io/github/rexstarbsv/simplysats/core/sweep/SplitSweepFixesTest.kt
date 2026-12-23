// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.ImportKeys
import io.github.rexstarbsv.simplysats.core.TxBuilder
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.ledger.ReceiveGuard
import io.github.rexstarbsv.simplysats.core.vm.ImportPhase
import io.github.rexstarbsv.simplysats.core.vm.ImportViewModel
import io.github.rexstarbsv.simplysats.core.vm.SweepError
import io.github.rexstarbsv.simplysats.core.vm.SweepPhase
import io.github.rexstarbsv.simplysats.core.vm.UnsentWhy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The review fixes of Keep apart and One payment: what Done keeps of what is left, why a transaction is not out, one claim of the addresses, the real address book. */
class SplitSweepFixesTest {
    private val broadcast = "blockchain.transaction.broadcast"
    private val words = "glimpse basket south private later black flush you rocket arm stool castle"

    private fun rig(seeded: Int = 1, block: (SweepRig) -> Unit) = SweepRig(seeded = seeded).use(block)

    private fun account() = ImportKeys.account(ImportKeys.parse(words), true)

    private fun script(a: io.github.rexstarbsv.simplysats.core.Bip32, c: Long, i: Long) = TxBuilder.p2pkhScript(a.child(c).child(i).pubKey)

    /** [n] old addresses of the standard account, the first the biggest: 100 000, 90 000, 80 000 ... */
    private fun fund(s: SweepRig, n: Int) {
        val std = account()
        s.payAll(*(0 until n).map { script(std, 0, it.toLong()) to (100_000L - it * 10_000L) }.toTypedArray())
    }

    private fun scanned(s: SweepRig): ImportViewModel = s.importVm().also { it.setBox(words); it.read(); it.scan() }

    // ── the real address book (LedgerHub), not a copy of it ──

    @Test
    fun `the hub peeks consecutive addresses from the current one and moves nothing, however many`() = rig { s ->
        val w = s.walletId
        repeat(5) { s.wallet.newAddress() }
        val peek = s.hub.peekReceive(w, 3)!!
        assertEquals(listOf(5, 6, 7), peek.entries.map { it.index })
        assertEquals((5L..7L).map { s.wallet.address(0, it) }, peek.entries.map { it.address })
        assertEquals(5L, s.wallet.snapshot().receive.index)
        assertEquals(50, s.hub.peekReceive(w, 50)!!.entries.size, "past the gap limit: every one of them is a destination of the batch")
        assertNull(s.hub.peekReceive(w, 0))
    }

    @Test
    fun `the hub reserves a batch once, whatever its size, and only from where the wallet would go on`() = rig { s ->
        val w = s.walletId
        val one = s.hub.peekReceive(w, 1)!!
        assertTrue(s.hub.reserveReceive(w, one))
        assertEquals(1L, s.wallet.snapshot().state.cursor, "one address is claimed too: the next round pays another")
        assertFalse(s.hub.reserveReceive(w, one), "a second claim of the same address is refused")
        s.hub.batchSent(w, one, listOf(0).map { io.github.rexstarbsv.simplysats.core.data.BatchOut(it, "%02x".format(it + 1).repeat(32)) })
        val three = s.hub.peekReceive(w, 3)!!
        assertEquals(listOf(1, 2, 3), three.entries.map { it.index })
        assertTrue(s.hub.reserveReceive(w, three))
        s.hub.batchSent(w, three, listOf(0, 1, 2).map { io.github.rexstarbsv.simplysats.core.data.BatchOut(it, "%02x".format(it + 1).repeat(32)) })
        assertEquals(4L, s.wallet.snapshot().state.cursor)
        assertFalse(s.hub.reserveReceive(w, three))
        val many = s.hub.peekReceive(w, 40)!!
        assertEquals(4, many.entries.first().index)
        assertTrue(s.hub.reserveReceive(w, many))
        assertEquals(44L, s.wallet.snapshot().state.cursor, "the cursor is past all forty")
    }

    @Test
    fun `a reservation is given back when the receive screen never showed the address after it, and kept when it did`() = rig { s ->
        val w = s.walletId
        val b = s.hub.peekReceive(w, 3)!!
        s.hub.reserveReceive(w, b)
        s.hub.releaseReceive(w, b)
        assertEquals(0L, s.wallet.snapshot().receive.index, "nothing showed it: the cursor goes back")
        assertTrue(s.wallet.snapshot().state.reserved.isEmpty())

        val b2 = s.hub.peekReceive(w, 3)!!
        s.hub.reserveReceive(w, b2)
        s.hub.batchSent(w, b2, listOf(0, 1, 2).map { io.github.rexstarbsv.simplysats.core.data.BatchOut(it, "%02x".format(it + 1).repeat(32)) })
        assertEquals(s.wallet.address(0, 3), s.hub.receiveAddress(w)!!.address, "the receive screen shows the address after the reservation")
        s.hub.releaseReceive(w, b2)
        assertEquals(3L, s.wallet.snapshot().receive.index, "a payer may hold it: the cursor stays, it only costs gap")
        assertEquals(s.wallet.address(0, 3), s.hub.receiveAddress(w)!!.address)
    }

    // ── 3: Keep apart always reserves, so a repeated round cannot pay the same address ──

    @Test
    fun `a single old address in Keep apart claims its destination, and the next round pays another address`() = rig { s ->
        val index0 = s.wallet.snapshot().receive.index
        val std = account()
        s.pay(script(std, 0, 0), 50_000)
        val one = scanned(s)
        assertEquals(SweepBuilder.Mode.KEEP_APART, one.state.mode)
        assertEquals(1, one.state.review!!.lines.size)
        assertFalse(one.state.review!!.choiceShown, "one old address: no choice to offer")
        one.confirm()
        assertEquals(ImportPhase.DONE, one.state.phase)
        assertEquals(index0 + 1, s.wallet.snapshot().receive.index, "the one address was claimed")
        val firstTo = Hex.encode(s.sentAll().single().outputs.single().script)

        s.r.chain.mine(s.sentAll())
        s.pay(script(std, 0, 1), 60_000)
        val two = scanned(s)
        two.confirm()
        assertEquals(ImportPhase.DONE, two.state.phase)
        val to = s.sentAll().map { Hex.encode(it.outputs.single().script) }
        assertEquals(2, to.size)
        assertEquals(2, to.toSet().size, "the second round did not pay the address of the first")
        assertEquals(firstTo, to.first())
    }

    @Test
    fun `at the limit Keep apart still goes in one round from the last reachable address, every address paid by the batch`() = rig { s ->
        val max = ReceiveGuard.maxIndex(-1)
        repeat(max.toInt()) { s.wallet.newAddress() }
        fund(s, 2)
        val vm = scanned(s)
        val rv = vm.state.review!!
        assertEquals(SweepBuilder.Mode.KEEP_APART, rv.mode)
        assertEquals(listOf(max, max + 1).map { s.wallet.address(0, it) }, rv.lines.map { it.address })
        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        assertEquals(2, s.sentAll().size)
    }

    // ── 1: Done keeps what is left ──

    @Test
    fun `an import with more old addresses than the limit leaves nothing for another round`() = rig { s ->
        repeat(16) { s.wallet.newAddress() }
        fund(s, 5)
        val vm = scanned(s)
        val rv = vm.state.review!!
        assertEquals(5, rv.lines.size)
        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        val st = vm.state
        assertEquals(0L, st.stillSats)
        assertFalse(st.anythingLeft)
        assertTrue(st.showNextStep)
        assertEquals(400_000L, st.provenSats, "the scan found all five")
        assertEquals(400_000L, st.sweptSats)
    }

    @Test
    fun `an import that sweeps everything keeps the retire note`() = rig { s ->
        fund(s, 3)
        val vm = scanned(s)
        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        assertFalse(vm.state.anythingLeft)
        assertTrue(vm.state.showNextStep)
        assertEquals(0L, vm.state.stillSats)
    }

    @Test
    fun `an import with a coin left under the words keeps them too`() = rig { s ->
        fund(s, 2)
        s.pay(script(account(), 0, 7), 40_000, mine = false)     // reported, not proven: left behind
        val vm = scanned(s)
        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        assertEquals(40_000L, vm.state.leftSats)
        assertTrue(vm.state.anythingLeft)
        assertFalse(vm.state.showNextStep)
    }

    @Test
    fun `a paper key with an address too small for its own fee says at Done what is left`() = rig { s ->
        val key = s.key(21)
        val (uncompressed, compressed) = s.pubs(key, false)
        s.payAll(s.script(uncompressed) to 20_000L, s.script(compressed) to 60L)
        val vm = s.sweepVm()
        vm.setKey(s.wif(key, false)); vm.lookup()
        assertEquals(1, vm.state.review!!.lines.size)
        assertEquals(1, vm.state.review!!.uncovered.size)
        vm.confirm()
        assertEquals(SweepPhase.DONE, vm.state.phase)
        assertEquals(60L, vm.state.stillSats)
        assertEquals(1, vm.state.stillAddresses)
        assertTrue(vm.state.anythingLeft)
        assertEquals(20_060L, vm.state.provenSats, "the whole scan, not only what this round sweeps")
        assertEquals(20_000L, vm.state.sweptSats)
    }

    @Test
    fun `a paper key swept whole leaves nothing to say`() = rig { s ->
        val key = s.key(22)
        s.pay(s.script(s.pubs(key, true)[0]), 50_000)
        val vm = s.sweepVm()
        vm.setKey(s.wif(key, true)); vm.lookup()
        vm.confirm()
        assertEquals(SweepPhase.DONE, vm.state.phase)
        assertFalse(vm.state.anythingLeft)
        assertEquals(vm.state.provenSats, vm.state.sweptSats)
    }

    // ── 7: the review's proven total is the scan, the swept total its own ──

    @Test
    fun `the review sweeps the whole scan in the one round, and One payment moves the same coins`() = rig { s ->
        repeat(16) { s.wallet.newAddress() }
        fund(s, 5)
        val vm = scanned(s)
        val st = vm.state
        assertEquals(400_000L, st.provenSats)
        assertEquals(st.review!!.totalInSats, st.sweptSats)
        assertEquals(400_000L, st.sweptSats, "all five old addresses")
        vm.setMode(SweepBuilder.Mode.ONE_PAYMENT)
        assertEquals(400_000L, vm.state.provenSats, "switching the choice does not change what was found")
        assertEquals(400_000L, vm.state.sweptSats)
        assertEquals(io.github.rexstarbsv.simplysats.core.FeePolicy.warnedSharePercent(vm.state.feeSats, vm.state.sweptSats), vm.state.feeSharePercent, "the fee share is of what is swept")
    }

    // ── 2: each transaction that is not out says why ──

    private fun refuseFirst(s: SweepRig) {
        var victim: String? = null
        s.r.rig.lie = { m, p, _ ->
            if (m == broadcast) {
                val h = p[0] as String
                if (victim == null) victim = h
                if (h == victim) Reply.Error(1, "refused") else null
            } else null
        }
    }

    @Test
    fun `a refused transaction of a batch is named as refused, its coins may have moved, and Send again is not the cure`() = rig { s ->
        fund(s, 3)
        val vm = scanned(s)
        refuseFirst(s)
        vm.confirm()
        assertEquals(ImportPhase.UNSEEN, vm.state.phase)
        val u = vm.state.unsent.single()
        assertEquals(UnsentWhy.REFUSED, u.why)
        assertEquals(3, u.total)
        assertFalse(u.canSendAgain, "a refusal does not go away when the same bytes are sent again")
        assertEquals(2, vm.state.txids.size)
    }

    @Test
    fun `an answer that never came back is named as lost, and Send again is offered for it`() = rig { s ->
        fund(s, 2)
        val vm = scanned(s)
        s.r.rig.actBeforeLie = true
        s.r.rig.lie = { m, _, _ -> if (m == broadcast) Reply.Delay(1) else null }
        vm.confirm()
        s.r.rig.actBeforeLie = false
        assertEquals(ImportPhase.UNSEEN, vm.state.phase)
        assertEquals(listOf(UnsentWhy.ANSWER_LOST, UnsentWhy.ANSWER_LOST), vm.state.unsent.map { it.why })
        assertTrue(vm.state.unsent.all { it.canSendAgain })
        assertEquals(listOf(1, 2), vm.state.unsent.map { it.number })
        s.r.rig.lie = { _, _, _ -> null }
        vm.retry()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        assertTrue(vm.state.unsent.isEmpty())
    }

    @Test
    fun `a paper key batch names its refused transaction too`() = rig { s ->
        val key = s.key(23)
        val (uncompressed, compressed) = s.pubs(key, false)
        s.payAll(s.script(uncompressed) to 20_000L, s.script(compressed) to 30_000L)
        val vm = s.sweepVm()
        vm.setKey(s.wif(key, false)); vm.lookup()
        refuseFirst(s)
        vm.confirm()
        assertEquals(SweepPhase.UNSEEN, vm.state.phase)
        assertEquals(UnsentWhy.REFUSED, vm.state.unsent.single().why)
        assertEquals(1, vm.state.txids.size)
    }

    // ── 4: one confirm at a time ──

    @Test
    fun `a second confirm that was already past its checks does nothing once the first has finished`() = rig { s ->
        fund(s, 2)
        val vm = scanned(s)
        vm.setMode(SweepBuilder.Mode.ONE_PAYMENT)
        val phases = ArrayList<ImportPhase>()
        vm.subscribe { phases += vm.state.phase }
        val firstIn = java.util.concurrent.CountDownLatch(1)
        val firstMayGo = java.util.concurrent.CountDownLatch(1)
        var calls = 0
        s.routeHook = {
            if (synchronized(this) { ++calls } == 1) { firstIn.countDown(); firstMayGo.await(20, java.util.concurrent.TimeUnit.SECONDS) }
        }
        val a = Thread { vm.confirm() }
        a.start()
        assertTrue(firstIn.await(20, java.util.concurrent.TimeUnit.SECONDS))
        vm.confirm()                                              // the second confirm runs to its end while the first waits at its check
        assertEquals(ImportPhase.DONE, vm.state.phase)
        val broadcasts = s.r.rig.count(broadcast)
        phases.clear()
        firstMayGo.countDown()
        a.join(20_000)
        assertEquals(ImportPhase.DONE, vm.state.phase)
        assertTrue(ImportPhase.SENDING !in phases, "the late confirm did not put a finished sweep back to sending: $phases")
        assertEquals(broadcasts, s.r.rig.count(broadcast))
        assertEquals(1, s.sentAll().size)
    }

    // ── 5: the wallet the review was made for ──

    @Test
    fun `a confirm for another wallet than the review was made for makes the review again and moves nothing`() = rig(seeded = 2) { s ->
        assertEquals("w2", s.walletId)
        fund(s, 3)
        val vm = scanned(s)
        val index0 = s.wallet.snapshot().receive.index
        s.services.wallets.select("w1")
        vm.confirm()
        assertEquals(ImportPhase.RESULT, vm.state.phase)
        assertEquals(SweepError.ADDRESSES_CHANGED, vm.state.error)
        assertTrue(s.sentAll().isEmpty())
        assertEquals(index0, s.wallet.snapshot().receive.index, "nothing was reserved for the wrong wallet")
        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase, "the new review belongs to the wallet now selected")
    }

    // ── 6: a reservation given back never rewinds past an address the receive screen showed ──

    @Test
    fun `a batch that all failed is given back, and the screen never shows an address inside it while it is out`() = rig { s ->
        fund(s, 3)
        val vm = scanned(s)
        val index0 = s.wallet.snapshot().receive.index
        val shown = ArrayList<String?>()
        s.r.rig.lie = { m, _, _ ->
            if (m == broadcast) { synchronized(shown) { shown += s.hub.receiveAddress(s.walletId)?.address }; Reply.Error(1, "refused") } else null
        }
        vm.confirm()
        assertEquals(ImportPhase.RESULT, vm.state.phase)
        val inside = (0L..2L).map { s.wallet.address(0, it) }.toSet()
        assertTrue(synchronized(shown) { shown.isNotEmpty() && shown.none { it in inside } }, "an address of the batch is never shown while its transaction is on its way")
        assertTrue(s.wallet.snapshot().state.outgoing.isEmpty(), "nothing went out: nothing is held")
        assertEquals(index0 + 3, s.wallet.snapshot().state.cursor, "the screen showed the address after the batch: it stays handed out")
    }

    @Test
    fun `a batch that all failed and was never looked at is given back whole`() = rig { s ->
        fund(s, 3)
        val vm = scanned(s)
        val index0 = s.wallet.snapshot().receive.index
        s.r.rig.lie = { m, _, _ -> if (m == broadcast) Reply.Error(1, "refused") else null }
        vm.confirm()
        assertEquals(ImportPhase.RESULT, vm.state.phase)
        assertEquals(index0, s.wallet.snapshot().receive.index, "the cursor goes back")
        assertTrue(s.wallet.snapshot().state.reserved.isEmpty())
        assertTrue(s.wallet.snapshot().state.outgoing.isEmpty())
    }

    // ── restore after a Keep apart batch near the gap limit ──

    @Test
    fun `a restore from the words finds every coin of a Keep apart batch paid at the last indexes inside the limit`() {
        val chain = io.github.rexstarbsv.simplysats.core.TestChain(io.github.rexstarbsv.simplysats.core.Chain.REGTEST.startStore())
        io.github.rexstarbsv.simplysats.core.LedgerRig(chain = chain, rig = io.github.rexstarbsv.simplysats.core.ChainRig(chain, 3, seed = 4)).use { lr ->
            SweepRig(lr).use { s ->
                repeat(16) { s.wallet.newAddress() }
                fund(s, 3)
                val vm = scanned(s)
                val rv = vm.state.review!!
                assertEquals(listOf(16, 17, 18), (0 until 3).map { s.wallet.snapshot().receive.index.toInt() + it })
                assertEquals((16L..18L).map { s.wallet.address(0, it) }, rv.lines.map { it.address })
                val expected = vm.state.outputSats
                vm.confirm()
                assertEquals(ImportPhase.DONE, vm.state.phase)
                assertEquals(19L, s.wallet.snapshot().receive.index)
                lr.chain.mine(s.sentAll())
                val restored = lr.ledger("restored").restore()
                assertEquals(expected, restored.proven, "all three destinations were found by a restore")
            }
        }
    }
}
