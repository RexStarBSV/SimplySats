// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.Chain
import io.github.rexstarbsv.simplysats.core.ChainRig
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.ImportKeys
import io.github.rexstarbsv.simplysats.core.LedgerRig
import io.github.rexstarbsv.simplysats.core.TestChain
import io.github.rexstarbsv.simplysats.core.TxBuilder
import io.github.rexstarbsv.simplysats.core.data.BatchOut
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.electrum.Scripthash
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.ledger.ReceiveGuard
import io.github.rexstarbsv.simplysats.core.vm.ImportPhase
import io.github.rexstarbsv.simplysats.core.vm.ImportViewModel
import io.github.rexstarbsv.simplysats.core.vm.SweepError
import io.github.rexstarbsv.simplysats.core.vm.UnsentWhy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Keep apart in ONE round: every old address with coins gets its own transaction and its own fresh receive address, all at once, however
 * many there are, and a restore from the words still finds every coin because every address of the batch is paid by it.
 */
class OneRoundSweepTest {
    private val broadcast = "blockchain.transaction.broadcast"
    private val words = "glimpse basket south private later black flush you rocket arm stool castle"

    private fun account() = ImportKeys.account(ImportKeys.parse(words), true)

    private fun script(a: io.github.rexstarbsv.simplysats.core.Bip32, c: Long, i: Long) = TxBuilder.p2pkhScript(a.child(c).child(i).pubKey)

    /** [n] old addresses of the standard account, each with its own amount. */
    private fun fund(s: SweepRig, n: Int, from: Int = 0) {
        val std = account()
        s.payAll(*(from until from + n).map { script(std, 0, it.toLong()) to (100_000L + it * 1_000L) }.toTypedArray())
    }

    private fun scanned(s: SweepRig): ImportViewModel = s.importVm().also { it.setBox(words); it.read(); it.scan() }

    /** Makes the broadcast of the transactions at these places (in the order the sweep sends them) not reach any source: the answer is lost. */
    private fun lose(s: SweepRig, which: (Int) -> Boolean): List<String> {
        val order = ArrayList<String>()
        s.r.rig.lie = { m, p, _ ->
            if (m == broadcast) {
                val h = p[0] as String
                synchronized(order) { if (h !in order) order += h }
                if (which(synchronized(order) { order.indexOf(h) })) Reply.Delay(1) else null
            } else null
        }
        return order
    }

    private fun refuse(s: SweepRig, which: (Int) -> Boolean) {
        val order = ArrayList<String>()
        s.r.rig.lie = { m, p, _ ->
            if (m == broadcast) {
                val h = p[0] as String
                synchronized(order) { if (h !in order) order += h }
                if (which(synchronized(order) { order.indexOf(h) })) Reply.Error(1, "refused") else null
            } else null
        }
    }

    private fun destinations(s: SweepRig): Set<String> = s.sentAll().map { Hex.encode(it.outputs.single().script) }.toSet()

    private fun receiveScripts(s: SweepRig, range: IntRange): Set<String> = range.map { Hex.encode(s.r.script(0, it.toLong())) }.toSet()

    // ── the guard rules ──

    @Test
    fun `a batch is reachable when no address lies more than the limit past the used one below it, however long the batch`() {
        assertTrue(ReceiveGuard.batchReachable((0L..49L).toList(), emptySet()))
        assertTrue(ReceiveGuard.batchReachable(listOf(19L), emptySet()))
        assertFalse(ReceiveGuard.batchReachable(listOf(20L), emptySet()))
        assertFalse(ReceiveGuard.batchReachable(listOf(5L, 30L), emptySet()))
        assertTrue(ReceiveGuard.batchReachable(listOf(5L, 24L), emptySet()))
        assertTrue(ReceiveGuard.batchReachable(listOf(40L, 41L), setOf(30L)))
        assertFalse(ReceiveGuard.batchReachable(listOf(41L, 40L), setOf(30L)), "address order")
        assertFalse(ReceiveGuard.batchReachable(emptyList(), emptySet()))
    }

    @Test
    fun `twenty unused in a row before a used address is a restore risk, nineteen is not`() {
        assertTrue(ReceiveGuard.gapRisk(setOf(20L)))
        assertFalse(ReceiveGuard.gapRisk(setOf(19L)))
        assertTrue(ReceiveGuard.gapRisk(setOf(3L, 24L)))
        assertFalse(ReceiveGuard.gapRisk(setOf(3L, 23L)))
        assertFalse(ReceiveGuard.gapRisk(emptySet()))
    }

    @Test
    fun `a reserved address is kept only where it bridges a gap, or while its sweep may be on the network`() {
        val proven = setOf(20L)
        assertEquals(setOf(0L, 1L), ReceiveGuard.keepReserved(setOf(0L, 1L), emptySet(), proven, proven), "twenty unused in a row before a used one: they bridge")
        assertEquals(emptySet(), ReceiveGuard.keepReserved(setOf(5L), emptySet(), setOf(4L, 6L), setOf(4L, 6L)), "one unused between used ones: no gap to bridge")
        assertEquals(emptySet(), ReceiveGuard.keepReserved(setOf(30L), emptySet(), proven, proven), "above every used index")
        assertEquals(setOf(5L), ReceiveGuard.keepReserved(setOf(5L), setOf(5L), setOf(4L, 6L), setOf(4L, 6L)), "claimed by a sweep that may be out")
        assertEquals(setOf(3L), ReceiveGuard.keepReserved(setOf(3L), emptySet(), setOf(2L), setOf(2L, 40L)), "a payment seen at 40 is out of reach of the proven 2 until something bridges")
    }

    @Test
    fun `a hole beyond what a restore reaches is not shown, the waiting state is`() {
        val near = ReceiveGuard.view(-1, -1, 30, holes = listOf(15L))
        assertEquals(15L, near.index)
        assertFalse(near.waiting)
        assertTrue(near.mayHaveBeenUsed, "a reserved address may have been paid")
        val far = ReceiveGuard.view(-1, -1, 60, holes = listOf(25L))
        assertTrue(far.waiting, "20 past the proven depth is the last a restore reaches")
        assertNull(ReceiveGuard.next(far))
        val landed = ReceiveGuard.view(-1, 49, 50, hidden = (0L..49L).toSet())
        assertTrue(landed.waiting, "the ceiling lies inside a sweep batch: no address, no list")
        assertTrue(landed.outstandingIndices.isEmpty())
        assertNull(ReceiveGuard.next(landed))
    }

    // ── 50 groups, one round ──

    @Test
    fun `fifty old addresses go in one round to fifty consecutive fresh addresses`() = SweepRig().use { s ->
        fund(s, 50)
        val vm = scanned(s)
        val rv = vm.state.review!!
        assertEquals(50, rv.lines.size)
        assertEquals(0, rv.uncovered.size)
        assertEquals((0L..49L).map { s.wallet.address(0, it) }, rv.lines.map { it.address }, "fifty consecutive unused addresses")
        assertEquals(50, rv.choices.first { it.mode == SweepBuilder.Mode.KEEP_APART }.txCount)
        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        assertEquals(50, vm.state.txids.size)
        assertEquals(50, s.sentAll().size)
        assertEquals(receiveScripts(s, 0..49), destinations(s))
        assertEquals(0L, vm.state.stillSats)
        assertTrue(vm.state.showNextStep)
        assertEquals(50L, s.wallet.snapshot().state.cursor)
    }

    @Test
    fun `remaining counts from the limit, not from the addresses listed, and the highest reachable hole is shown while a restore could miss coins`() {
        val v = ReceiveGuard.view(-1, -1, 10, hidden = (0L..4L).toSet())
        assertEquals(10L, v.index)
        assertEquals(9, v.remaining, "ten given out, the limit is nineteen")
        val risk = ReceiveGuard.view(24, -1, 0, holes = (0L..19L).toList(), gapRisk = true, reach = -1L)
        assertEquals(19L, risk.index)
        val none = ReceiveGuard.view(24, -1, 0, holes = (0L..19L).toList(), gapRisk = false)
        assertEquals(0L, none.index, "without the risk the lowest is shown as before")
    }

    // ── a failure in the middle ──

    @Test
    fun `a transaction whose answer was lost keeps its address held back, not a hole, not shown, and Send again pays the same address`() = SweepRig().use { s ->
        fund(s, 5)
        val vm = scanned(s)
        lose(s) { it == 2 }
        vm.confirm()
        assertEquals(ImportPhase.UNSEEN, vm.state.phase)
        val u = vm.state.unsent.single()
        assertEquals(3, u.number)
        assertEquals(UnsentWhy.ANSWER_LOST, u.why)
        s.wallet.refresh()
        val v = s.wallet.snapshot().receive
        assertEquals(0, v.holes, "it may have gone out: it is not offered to anyone")
        assertTrue(2L in s.wallet.snapshot().state.outgoing.keys)
        assertTrue(s.wallet.receiveHoles().isEmpty())
        assertEquals(s.wallet.address(0, 5), s.hub.receiveAddress(s.walletId)!!.address, "the address after the batch is the one shown")
        assertTrue(2L !in s.hub.outstanding(s.walletId).map { it.index.toLong() }, "and the held one is never listed")

        s.r.rig.lie = { _, _, _ -> null }
        vm.retry()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        assertEquals(5, s.sentAll().size)
        assertEquals(receiveScripts(s, 0..4), destinations(s), "the same five addresses, the retried one at its own")
        s.wallet.refresh()
        assertEquals(0, s.wallet.snapshot().receive.holes)
        assertEquals(5L, s.wallet.snapshot().receive.index, "the next new address follows the batch")
    }

    /** The rig's network whose sessions lose the route on demand: asking a source or sending then throws, as with no circuit. */
    private class Flaky(private val real: SweepNetwork) : SweepNetwork {
        @Volatile var down = false
        override val chain get() = real.chain
        override fun open(): SweepSession {
            val r = real.open()
            return object : SweepSession by r {
                override fun seen(txid: String): Boolean { if (down) throw SweepUnavailable(Notice.NO_ROUTE); return r.seen(txid) }
                override fun broadcast(raw: ByteArray, txid: String): BroadcastOutcome { if (down) throw SweepUnavailable(Notice.NO_ROUTE); return r.broadcast(raw, txid) }
            }
        }
    }

    @Test
    fun `a transaction whose answer was lost keeps its hold when a later try finds no route and the screen is left`() = SweepRig().use { s ->
        fund(s, 5)
        val flaky = Flaky(s.net)
        s.services.sweepNet = flaky
        val vm = scanned(s)
        lose(s) { it == 2 }
        vm.confirm()
        assertEquals(ImportPhase.UNSEEN, vm.state.phase)
        flaky.down = true
        vm.retry()
        assertEquals(UnsentWhy.NO_ROUTE, vm.state.unsent.single().why)
        assertTrue(2L in s.wallet.snapshot().state.outgoing.keys)
        vm.wipe()
        assertTrue(2L in s.wallet.snapshot().state.outgoing.keys, "it may be out: its hold ends by proof only")
        assertTrue(s.wallet.receiveHoles().isEmpty(), "never a hole the next import would put a group on")
        assertEquals(listOf(5L, 6L), s.wallet.peekBatch(2))
    }

    @Test
    fun `a transaction whose answer was lost keeps its hold when the retry is refused, and the screen is left`() = SweepRig().use { s ->
        fund(s, 5)
        val vm = scanned(s)
        lose(s) { it == 2 }
        vm.confirm()
        refuse(s) { true }
        vm.retry()
        vm.wipe()
        assertTrue(2L in s.wallet.snapshot().state.outgoing.keys)
        assertTrue(s.wallet.receiveHoles().isEmpty())
    }

    @Test
    fun `a refused transaction frees its address, and a reserved address that bridges no gap is let go at the next pass`() = SweepRig().use { s ->
        fund(s, 4)
        val vm = scanned(s)
        refuse(s) { it == 1 }
        vm.confirm()
        assertEquals(ImportPhase.UNSEEN, vm.state.phase)
        assertEquals(UnsentWhy.REFUSED, vm.state.unsent.single().why)
        assertFalse(vm.state.unsent.single().canSendAgain)
        val first = s.sentAll().map { it.txidHex() }.toSet()
        s.r.chain.mine(s.sentAll())
        s.wallet.refresh()
        assertEquals(0, s.hub.gap(s.walletId).holes, "one unused address between used ones leaves no restore gap: it does not hold New address up")
        assertEquals(4L, s.wallet.snapshot().receive.index)

        s.r.rig.lie = { _, _, _ -> null }
        fund(s, 1, from = 9)
        val again = scanned(s)
        val lines = again.state.review!!.lines
        assertEquals(2, lines.size, "the refused old address and the new one")
        assertEquals(setOf(s.wallet.address(0, 4), s.wallet.address(0, 5)), lines.map { it.address }.toSet(), "the next sweep takes the next two new addresses")
        again.confirm()
        assertEquals(ImportPhase.DONE, again.state.phase)
        s.r.chain.mine(s.sentAll().filter { it.txidHex() !in first })
        s.wallet.refresh()
        assertEquals(0, s.wallet.snapshot().receive.holes)
        assertEquals(6L, s.wallet.snapshot().receive.index)
    }

    @Test
    fun `no transaction is tried that would leave twenty unused addresses in a row before it`() = SweepRig().use { s ->
        fund(s, 22)
        val vm = scanned(s)
        val order = lose(s) { it < 20 }
        vm.confirm()
        assertEquals(ImportPhase.UNSEEN, vm.state.phase)
        assertEquals(20, synchronized(order) { order.size }, "the last two were never tried")
        assertEquals(20, vm.state.unsent.count { it.why == UnsentWhy.ANSWER_LOST })
        assertEquals(listOf(21, 22), vm.state.unsent.filter { it.why == UnsentWhy.WAITING }.map { it.number })
        assertTrue(vm.state.unsent.all { it.canSendAgain })
        assertTrue(s.sentAll().isEmpty(), "nothing is on the network: no used address lies after a run of twenty unused ones")
        s.r.rig.lie = { _, _, _ -> null }
        vm.retry()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        assertEquals(receiveScripts(s, 0..21), destinations(s))
    }

    // ── a restore from the words ──

    private fun <T> restoring(block: (SweepRig, LedgerRig) -> T): T {
        val chain = TestChain(Chain.REGTEST.startStore())
        return LedgerRig(chain = chain, rig = ChainRig(chain, 3, seed = 4)).use { lr -> SweepRig(lr).use { s -> block(s, lr) } }
    }

    @Test
    fun `a restore from the words finds every coin of a thirty destination batch`() = restoring { s, lr ->
        fund(s, 30)
        val vm = scanned(s)
        val expected = vm.state.outputSats
        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        assertEquals(30, s.sentAll().size)
        lr.chain.mine(s.sentAll())
        val restored = lr.ledger("restored").restore()
        assertEquals(expected, restored.proven, "all thirty were found, past the limit of twenty")
        assertEquals(30, restored.state.coins.count { it.chain == 0L })
        assertEquals(29L, restored.state.knownReceive)
    }

    @Test
    fun `a restore finds every coin with one transaction missing in the middle, and again after it is retried`() = restoring { s, lr ->
        fund(s, 30)
        val vm = scanned(s)
        val lines = vm.state.review!!.lines
        val expected = vm.state.outputSats
        lose(s) { it == 14 }
        vm.confirm()
        assertEquals(ImportPhase.UNSEEN, vm.state.phase)
        assertEquals(29, s.sentAll().size)
        val mined = HashSet<String>()
        fun mineNew() { val fresh = s.sentAll().filter { mined.add(it.txidHex()) }; lr.chain.mine(fresh) }
        mineNew()
        val partial = lr.ledger("restored").restore()
        assertEquals(expected - lines[14].outSats, partial.proven, "every coin but the one not sent is found: one unused address in a row does not stop a restore")
        assertEquals(29L, partial.state.knownReceive)

        s.r.rig.lie = { _, _, _ -> null }
        vm.retry()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        mineNew()
        val full = lr.ledger("restored again").restore()
        assertEquals(expected, full.proven)
        assertEquals(receiveScripts(s, 0..29), destinations(s))
    }

    // ── beyond what a restore reaches ──

    @Test
    fun `the wallet's own scan looks as far as its reserved addresses reach, and says when a restore could miss a coin`() = SweepRig().use { s ->
        val w = s.walletId
        val batch = s.hub.peekReceive(w, 26)!!
        assertTrue(s.hub.reserveReceive(w, batch))
        s.hub.batchSent(w, batch, emptyList(), notOut = batch.entries.indices.toList())    // none of them went out
        s.r.pay(0, 25, 70_000, mine = true)
        s.wallet.refresh()
        val snap = s.wallet.snapshot()
        assertTrue(snap.state.coins.any { it.chain == 0L && it.index == 25L }, "found past the plain gap because the batch reserved up to there")
        assertTrue(snap.receive.gapRisk)
        assertTrue(s.hub.gap(w).gapRisk)
        assertNotNull(snap.receive.holes.takeIf { it == 25 })

        val plain = s.r.ledger("plain")
        plain.refresh()
        assertTrue(plain.snapshot().state.coins.none { it.index == 25L }, "an ordinary scan stops 20 past the last used address")
    }

    // ── the record of what went out ──

    private val history = ChainRig.HISTORY
    private val unspent = ChainRig.UNSPENT

    private fun hideUnmined(s: SweepRig, range: IntRange) {
        val hide = range.map { Scripthash.ofScript(s.r.script(0, it.toLong())) }.toSet()
        s.r.rig.lie = { m, p, _ -> if ((m == history || m == unspent) && p[0] in hide) Reply.Result("[]") else null }
    }

    @Test
    fun `a sent transaction no source lists yet is never a hole and never offered to the next batch, also after a restart`() = SweepRig().use { s ->
        fund(s, 5)
        val vm = scanned(s)
        hideUnmined(s, 0..4)
        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        s.wallet.refresh()
        assertEquals(5, s.sentAll().size)
        assertEquals((0L..4L).toSet(), s.wallet.snapshot().state.outgoing.keys, "the pass saw nothing of them: they stay on the record")
        assertEquals(0, s.wallet.snapshot().receive.holes)
        assertTrue(s.wallet.receiveHoles().isEmpty())
        assertEquals(listOf(5L, 6L), s.wallet.peekBatch(2), "another old group is never put on an address a sweep may have paid")
        assertEquals(s.wallet.address(0, 5), s.hub.receiveAddress(s.walletId)!!.address)

        val restarted = s.r.ledger("w1")
        assertEquals((0L..4L).toSet(), restarted.snapshot().state.outgoing.keys)
        assertEquals(vm.state.txids.toSet(), restarted.snapshot().state.outgoing.values.map { it.txid }.toSet(), "each address keeps the id of the transaction sent to it")
        assertTrue(restarted.receiveHoles().isEmpty())
        assertEquals(listOf(5L, 6L), restarted.peekBatch(2))
    }

    @Test
    fun `a restart in the middle of a batch keeps every address of it held, and what became of each is kept too`() = SweepRig().use { s ->
        val w = s.walletId
        val b = s.hub.peekReceive(w, 3)!!
        assertTrue(s.hub.reserveReceive(w, b))
        val mid = s.r.ledger("w1")
        assertEquals(setOf(0L, 1L, 2L), mid.snapshot().state.reserved)
        assertEquals(setOf(0L, 1L, 2L), mid.snapshot().state.outgoing.keys, "being sent: held from the moment of the claim")
        assertTrue(mid.receiveHoles().isEmpty())

        val a = "aa".repeat(32)
        val spend = "bb".repeat(32) + ":1"
        s.hub.batchSent(w, b, listOf(BatchOut(0, a, listOf(spend)), BatchOut(1, "cc".repeat(32))), notOut = listOf(2))
        val after = s.r.ledger("w1").snapshot().state
        assertEquals(setOf(0L, 1L), after.outgoing.keys)
        assertEquals(a, after.outgoing.getValue(0).txid)
        assertEquals(listOf(spend), after.outgoing.getValue(0).spends)
        assertEquals(listOf(2L), s.r.ledger("w1").receiveHoles(), "the one that certainly did not go is free to be paid")
    }

    @Test
    fun `while a batch is unproven Receive never shows one of its addresses, in the send or after, and a second sweep and One payment are refused`() = SweepRig().use { s ->
        val w = s.walletId
        fund(s, 50)
        val vm = scanned(s)
        val shown = ArrayList<String?>()
        s.r.rig.lie = { m, _, _ -> if (m == broadcast) synchronized(shown) { shown += s.hub.receiveAddress(w)?.address }; null }
        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        assertEquals(50, s.sentAll().size)
        assertTrue(synchronized(shown) { shown.isNotEmpty() && shown.all { it == null } }, "during the send no destination is given out")
        assertNull(s.hub.receiveAddress(w), "nothing is shown until the sweep confirms")
        val g = s.hub.gap(w)
        assertTrue(g.waiting)
        assertFalse(g.stopped)
        assertTrue(s.hub.outstanding(w).isEmpty(), "and none of its addresses is listed to reuse")
        assertNull(s.hub.nextAddress(w))
        assertNull(s.hub.peekReceive(w, 2), "a second batch is not planned over the first")

        val key = s.key(31)
        s.pay(s.script(s.pubs(key, true)[0]), 50_000)
        val paper = s.sweepVm()
        paper.setKey(s.wif(key, true)); paper.lookup()
        assertEquals(SweepError.RECEIVE_WAITING, paper.state.error, "One payment would pay a destination of the first sweep: refused with that reason")
        assertEquals(50, s.sentAll().size)

        s.r.chain.mine(s.sentAll())
        s.wallet.refresh()
        assertFalse(s.hub.gap(w).waiting)
        assertEquals(s.wallet.address(0, 50), s.hub.receiveAddress(w)!!.address)
    }

    @Test
    fun `a second sweep of the coins of a dropped transaction pays each group the address it had`() = SweepRig().use { s ->
        fund(s, 4)
        val vm = scanned(s)
        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        fun byCoin(): Map<String, String> = s.sentAll().associate { tx -> "${Hex.encode(tx.inputs.first().prevHash)}:${tx.inputs.first().prevIndex}" to Hex.encode(tx.outputs.single().script) }
        val first = byCoin()
        s.r.rig.drop(s.sentAll().map { it.txidHex() }.toSet())
        s.r.now += 25 * 3_600_000L
        s.wallet.refresh()
        assertEquals(4, s.hub.lapsedHolds(s.walletId).size)
        val again = scanned(s)
        again.confirm()
        assertEquals(ImportPhase.DONE, again.state.phase)
        val second = byCoin()
        assertTrue(second.keys.containsAll(first.keys))
        for ((coin, dest) in first) assertEquals(dest, second[coin], "the group of $coin goes to the same address again")
    }

    @Test
    fun `while the receive address is waiting the sheet is made without its receive card and the print screen says why`() = SweepRig().use { s ->
        fund(s, 50)
        val vm = scanned(s)
        vm.confirm()
        assertTrue(s.hub.gap(s.walletId).waiting)
        val print = io.github.rexstarbsv.simplysats.core.vm.PrintViewModel(s.services)
        assertTrue(print.receiveWaiting)
        val doc = print.standardDocument(io.github.rexstarbsv.simplysats.core.print.Paper.A4)
        assertNotNull(doc, "the sheet is still printable: it just has no receive card")
        Unit
    }

    @Test
    fun `a refresh at once after a send, with a source that has not indexed the transaction, does not turn its address into a hole`() = SweepRig().use { s ->
        fund(s, 3)
        val vm = scanned(s)
        hideUnmined(s, 0..2)
        vm.confirm()
        // finish() refreshed straight away: the sources showed nothing
        assertEquals(setOf(0L, 1L, 2L), s.wallet.snapshot().state.outgoing.keys)
        s.r.rig.lie = { _, _, _ -> null }
        s.wallet.refresh()
        assertEquals(setOf(0L, 1L, 2L), s.wallet.snapshot().state.outgoing.keys, "listed now, not proven: still held")
        s.r.chain.mine(s.sentAll())
        s.wallet.refresh()
        assertTrue(s.wallet.snapshot().state.outgoing.isEmpty(), "proven paid: let go")
        assertTrue(s.wallet.snapshot().state.reserved.isEmpty())
    }

    @Test
    fun `a transaction that confirmed spending the sweep's coins ends its hold`() = SweepRig().use { s ->
        s.r.pay(0, 0, 80_000, mine = true)
        s.wallet.refresh()
        val coin = s.wallet.snapshot().state.coins.single()
        val b = s.hub.peekReceive(s.walletId, 1)!!
        assertTrue(s.hub.reserveReceive(s.walletId, b))
        val index = b.entries.single().index.toLong()
        s.hub.batchSent(s.walletId, b, listOf(BatchOut(0, "dd".repeat(32), listOf("${coin.txid}:${coin.vout}"))))
        s.wallet.refresh()
        assertTrue(index in s.wallet.snapshot().state.outgoing.keys, "unlisted and the coin unspent: held")
        val takes = io.github.rexstarbsv.simplysats.core.TxBuilder.p2pkhScript(s.r.account.child(1).child(0).pubKey)
        val took = io.github.rexstarbsv.simplysats.core.spending(listOf(coin.txid to coin.vout), listOf(takes to 70_000L))
        s.r.rig.add(took)
        s.r.chain.mine(listOf(took))
        s.wallet.refresh()
        assertFalse(index in s.wallet.snapshot().state.outgoing.keys, "a confirmed transaction took the coin: the sweep can no longer be mined")
    }


    @Test
    fun `twenty dropped transactions in the middle, held a day, then holes, the lowest is shown, one payment to it closes the gap and a restore finds everything`() = restoring { s, lr ->
        fund(s, 25)
        val vm = scanned(s)
        val lines = vm.state.review!!.lines
        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        val sweeps = s.sentAll()
        assertEquals(25, sweeps.size)
        lr.rig.drop(sweeps.take(20).map { it.txidHex() }.toSet())
        lr.chain.mine(sweeps.drop(20))
        s.wallet.refresh()
        assertTrue(s.wallet.snapshot().receive.gapRisk, "twenty unused in a row before a used one")
        assertTrue(s.wallet.receiveHoles().isEmpty(), "a source not listing it is no proof yet: held, not a hole")
        assertTrue(s.wallet.snapshot().receive.waiting, "the only address a restore reaches is a destination of the sweep: nothing is shown")
        assertEquals(0, s.hub.gap(s.walletId).holes)
        assertNull(s.wallet.peekBatch(2), "a second import is not planned past a gap a restore cannot cross")
        assertNull(s.hub.peekReceive(s.walletId, 2))

        lr.now += 25 * 3_600_000L
        s.wallet.refresh()
        val v = s.wallet.snapshot().receive
        assertEquals(20, v.holes, "a day later, still unlisted: they are holes now")
        assertEquals(19L, v.index, "the highest hole a restore reaches is the address shown")
        assertTrue(v.gapRisk)
        assertEquals(s.wallet.address(0, 19), s.hub.receiveAddress(s.walletId)!!.address)
        assertEquals(0L, lr.ledger("missed").restore().proven, "a restore now misses the five coins")

        lr.pay(0, 19, 40_000, mine = true)
        s.wallet.refresh()
        assertFalse(s.wallet.snapshot().receive.gapRisk, "one payment to the highest reachable hole bridges the gap")
        assertEquals(0, s.wallet.snapshot().receive.holes, "the rest bridge nothing and are let go")
        val restored = lr.ledger("found").restore()
        assertEquals(lines.drop(20).sumOf { it.outSats } + 40_000L, restored.proven)
        assertEquals(6, restored.state.coins.count { it.chain == 0L })
    }

    @Test
    fun `a hold kept alive only by an unconfirmed listing ends after seven days, and its coins keep its address for a later batch`() = SweepRig().use { s ->
        fund(s, 3)
        val vm = scanned(s)
        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        s.wallet.refresh()
        assertEquals(setOf(0L, 1L, 2L), s.wallet.snapshot().state.outgoing.keys)
        s.r.now += 25 * 3_600_000L
        s.wallet.refresh()
        assertEquals(setOf(0L, 1L, 2L), s.wallet.snapshot().state.outgoing.keys, "listed: a day is not enough")
        s.r.now += 7 * 24 * 3_600_000L
        s.wallet.refresh()
        assertTrue(s.wallet.snapshot().state.outgoing.isEmpty(), "seven days of an unconfirmed listing prove nothing")
        val lapsed = s.hub.lapsedHolds(s.walletId)
        assertEquals(setOf(0, 1, 2), lapsed.keys)
        assertTrue(lapsed.values.all { it.isNotEmpty() })
        assertEquals(3, s.hub.peekReceive(s.walletId, 1)!!.entries.single().index, "without the coins, a new address")
        assertEquals(2, s.hub.peekReceive(s.walletId, 1, setOf(2))!!.entries.single().index, "a group whose coins index 2 was to take is paid there again")
        val b = s.hub.peekReceive(s.walletId, 1, setOf(2))!!
        assertEquals(1, b.holes)
        assertTrue(s.hub.reserveReceive(s.walletId, b))
    }

    @Test
    fun `when twenty refused transactions block the rest, Send again is not offered and the rest say why`() = SweepRig().use { s ->
        fund(s, 22)
        val vm = scanned(s)
        refuse(s) { it < 20 }
        vm.confirm()
        val whys = vm.state.unsent.map { it.why }
        assertEquals(List(20) { UnsentWhy.REFUSED } + List(2) { UnsentWhy.BLOCKED }, whys)
        assertTrue(vm.state.unsent.none { it.canSendAgain }, "nothing a second try could do")
    }
}

/** The automatic History note of every sweep transaction that went out. */
class SweepNotesTest {
    private val broadcast = "blockchain.transaction.broadcast"
    private val words = "glimpse basket south private later black flush you rocket arm stool castle"

    private fun fund(s: SweepRig, n: Int) {
        val a = ImportKeys.account(ImportKeys.parse(words), true)
        s.payAll(*(0 until n).map { TxBuilder.p2pkhScript(a.child(0).child(it.toLong()).pubKey) to (100_000L + it * 1_000L) }.toTypedArray())
    }

    private fun wire(s: SweepRig, store: io.github.rexstarbsv.simplysats.core.model.MemoryTxNoteStore): io.github.rexstarbsv.simplysats.core.vm.AddressBookViewModel {
        val book = io.github.rexstarbsv.simplysats.core.vm.AddressBookViewModel(noteStore = store)
        s.services.autoNote = { id, kind, part, total ->
            val base = if (kind == io.github.rexstarbsv.simplysats.core.vm.NoteKind.IMPORT) "From SimplyCash import" else "From paper key"
            book.addNoteIfAbsent(id, if (part > 0) "$base, part $part of $total" else base)
        }
        return book
    }

    @Test
    fun `each transaction of an import is noted with its part, a partial batch too, and a note the user wrote stays`() = SweepRig().use { s ->
        val store = io.github.rexstarbsv.simplysats.core.model.MemoryTxNoteStore()
        val book = wire(s, store)
        fund(s, 3)
        val vm = s.importVm().also { it.setBox(words); it.read(); it.scan() }
        val order = ArrayList<String>()
        s.r.rig.lie = { m, p, _ ->
            if (m == broadcast) { val h = p[0] as String; synchronized(order) { if (h !in order) order += h }; if (synchronized(order) { order.indexOf(h) } == 1) Reply.Delay(1) else null } else null
        }
        vm.confirm()
        assertEquals(io.github.rexstarbsv.simplysats.core.vm.ImportPhase.UNSEEN, vm.state.phase)
        val sent = s.sentAll().map { it.txidHex() }
        assertEquals(2, sent.size)
        assertEquals(2, store.load().size, "the transaction whose answer was lost may never exist: it gets no note yet")
        val notes = sent.map { book.note(it) }
        assertEquals(setOf("From SimplyCash import, part 1 of 3", "From SimplyCash import, part 3 of 3"), notes.toSet())
        // a note the user writes is kept when Send again runs
        book.setNote(sent[0], "mine")
        s.r.rig.lie = { _, _, _ -> null }
        vm.retry()
        assertEquals("mine", book.note(sent[0]))
        assertEquals(3, s.sentAll().size)
        assertEquals(setOf("From SimplyCash import, part 2 of 3"), s.sentAll().map { it.txidHex() }.filter { it !in sent }.map { book.note(it) }.toSet())
    }

    @Test
    fun `a paper key sweep is noted and one payment has no part`() = SweepRig().use { s ->
        val book = wire(s, io.github.rexstarbsv.simplysats.core.model.MemoryTxNoteStore())
        val key = s.key(31)
        s.pay(s.script(s.pubs(key, true)[0]), 50_000)
        val vm = s.sweepVm()
        vm.setKey(s.wif(key, true)); vm.lookup(); vm.confirm()
        assertEquals("From paper key", book.note(s.sentAll().single().txidHex()))
    }
}
