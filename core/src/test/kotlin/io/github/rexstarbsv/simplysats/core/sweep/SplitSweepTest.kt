// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.ImportKeys
import io.github.rexstarbsv.simplysats.core.Secp256k1
import io.github.rexstarbsv.simplysats.core.TxBuilder
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.vm.ImportPhase
import io.github.rexstarbsv.simplysats.core.vm.ImportViewModel
import io.github.rexstarbsv.simplysats.core.vm.SweepError
import io.github.rexstarbsv.simplysats.core.vm.SweepPhase
import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Keep apart (one transaction per old address, each to its own fresh receive address) and One payment, through the builder and the view models. */
class SplitSweepTest {
    private val broadcast = "blockchain.transaction.broadcast"
    private val words = "glimpse basket south private later black flush you rocket arm stool castle"

    private fun rig(block: (SweepRig) -> Unit) = SweepRig().use(block)

    // ── the builder ──
    private fun input(seed: Long, sats: Long, vout: Int = 0): SweepBuilder.Input {
        val k = BigInteger(1, java.security.MessageDigest.getInstance("SHA-256").digest("split-$seed".toByteArray()))
        val pub = Secp256k1.pubKey(k)
        return SweepBuilder.Input(TxBuilder.Utxo(Hex.encode(ByteArray(32) { (seed * 7 + vout).toByte() }), vout.toLong(), sats, TxBuilder.p2pkhScript(pub)),
            SweepBuilder.SigningKey(k, pub))
    }

    @Test
    fun `coins are grouped by the old address that holds them, each group pays its own fee`() {
        val inputs = listOf(input(1, 10_000, 0), input(1, 5_000, 1), input(2, 20_000), input(3, 30_000))
        assertEquals(3, SweepBuilder.groups(inputs).size)
        val apart = SweepBuilder.plan(inputs, SweepBuilder.Mode.KEEP_APART)
        assertEquals(3, apart.parts.size)
        assertEquals(setOf(1, 2), apart.parts.map { it.inputs.size }.toSet())
        for (p in apart.parts) {
            assertEquals(1, p.inputs.map { Hex.encode(it.utxo.scriptPubKey) }.toSet().size, "no part spends two old addresses")
            assertEquals(SweepBuilder.estimate(p.inputs).feeSats, p.estimate.feeSats)
        }
        val one = SweepBuilder.plan(inputs, SweepBuilder.Mode.ONE_PAYMENT)
        assertEquals(1, one.parts.size)
        assertEquals(4, one.parts[0].inputs.size)
        assertTrue(apart.feeSats > one.feeSats, "separate transactions cost more in all")
        assertEquals(65_000L, apart.totalSats)
        assertEquals(65_000L, one.totalSats)
    }

    @Test
    fun `a group that does not cover its own fee is reported and never merged into another group`() {
        val inputs = listOf(input(1, 60), input(2, 20_000), input(3, 30_000))
        val apart = SweepBuilder.plan(inputs, SweepBuilder.Mode.KEEP_APART)
        assertEquals(2, apart.parts.size)
        assertEquals(listOf(60L), apart.uncovered.map { it.totalSats })
        assertEquals(50_000L, apart.totalSats, "the small group's coins are in no transaction")
        assertEquals(3, SweepBuilder.plan(inputs, SweepBuilder.Mode.ONE_PAYMENT).parts[0].inputs.size, "One payment takes them in")
        assertFailsWith<SweepBuilder.TooSmall> { SweepBuilder.plan(listOf(input(1, 60), input(2, 70)), SweepBuilder.Mode.KEEP_APART) }
        assertFailsWith<IllegalArgumentException> { SweepBuilder.plan(listOf(input(1, 1)), SweepBuilder.Mode.KEEP_APART) }
    }

    @Test
    fun `every group that covers its own fee is a transaction of the one round, the biggest first`() {
        val inputs = (1L..50L).map { input(it, 10_000L + it * 100L) }
        val p = SweepBuilder.plan(inputs, SweepBuilder.Mode.KEEP_APART)
        assertEquals(50, p.parts.size)
        assertTrue(p.uncovered.isEmpty())
        assertTrue(p.parts.zipWithNext().all { (x, y) -> x.estimate.outputSats >= y.estimate.outputSats })
    }

    // ── the view models over the regtest chain ──
    private fun threeAccountsRig(s: SweepRig): ImportViewModel {
        val std = ImportKeys.account(ImportKeys.parse(words), true)
        val old = ImportKeys.account(ImportKeys.parse(words), false)
        val handle = std.child(2).child(0)
        fun sc(a: io.github.rexstarbsv.simplysats.core.Bip32, c: Long, i: Long) = TxBuilder.p2pkhScript(a.child(c).child(i).pubKey)
        s.payAll(sc(std, 0, 3) to 50_000L, sc(old, 1, 5) to 30_000L, TxBuilder.p2pkhScript(handle.pubKey) to 20_000L)
        return s.importVm().also { it.setBox(words); it.read(); it.scan() }
    }

    @Test
    fun `Keep apart is the default and sweeps three old addresses to three distinct fresh receive addresses`() = rig { s ->
        val vm = threeAccountsRig(s)
        val st = vm.state
        assertEquals(ImportPhase.RESULT, st.phase)
        assertEquals(SweepBuilder.Mode.KEEP_APART, st.mode)
        val rv = st.review!!
        assertEquals(3, rv.lines.size)
        assertEquals(3, rv.lines.map { it.address }.toSet().size)
        val index0 = s.wallet.snapshot().receive.index
        assertEquals((0 until 3).map { s.wallet.address(0, index0 + it) }, rv.lines.map { it.address }, "consecutive unused receive addresses")
        assertEquals(setOf(SweepBuilder.Mode.KEEP_APART, SweepBuilder.Mode.ONE_PAYMENT), rv.choices.map { it.mode }.toSet())
        val apart = rv.choices.first { it.mode == SweepBuilder.Mode.KEEP_APART }
        val one = rv.choices.first { it.mode == SweepBuilder.Mode.ONE_PAYMENT }
        assertEquals(3, apart.txCount); assertEquals(1, one.txCount)
        assertEquals(rv.totalFeeSats, apart.feeSats)
        assertTrue(apart.feeSats > one.feeSats)

        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        assertEquals(3, vm.state.txids.size)
        val txs = s.sentAll()
        assertEquals(3, txs.size)
        val receiveScripts = (0 until 3).map { Hex.encode(TxBuilder.p2pkhScript(io.github.rexstarbsv.simplysats.core.WatchOnly.publicKeyAt(s.r.xpub, 0, index0 + it))) }
        assertEquals(receiveScripts.toSet(), txs.map { Hex.encode(it.outputs.single().script) }.toSet())
        assertTrue(txs.all { it.outputs.size == 1 })
        assertEquals(index0 + 3, s.wallet.snapshot().receive.index, "the receive screen moved past the three")
    }

    @Test
    fun `One payment is today's single transaction to the current receive address`() = rig { s ->
        val vm = threeAccountsRig(s)
        vm.setMode(SweepBuilder.Mode.ONE_PAYMENT)
        val index0 = s.wallet.snapshot().receive.index
        assertEquals(1, vm.state.review!!.lines.size)
        assertEquals(s.wallet.address(0, index0), vm.state.receiveAddress)
        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        val tx = s.sent()!!
        assertEquals(3, tx.inputs.size)
        assertEquals(1, tx.outputs.size)
        assertEquals(1, s.sentAll().size)
        assertEquals(index0, s.wallet.snapshot().receive.index)
    }

    @Test
    fun `when one transaction of a batch is refused the others go, the retry sends only the refused one`() = rig { s ->
        val vm = threeAccountsRig(s)
        var victim: String? = null
        s.r.rig.lie = { m, p, _ ->
            if (m == broadcast) {
                val h = p[0] as String
                if (victim == null) victim = h
                if (h == victim) Reply.Error(1, "refused") else null
            } else null
        }
        vm.confirm()
        assertEquals(ImportPhase.UNSEEN, vm.state.phase, "a partial batch waits for the rest")
        assertEquals(2, vm.state.txids.size)
        assertEquals(SweepError.REJECTED, vm.state.error)
        assertEquals(2, s.sentAll().size)
        val sentBefore = s.sentAll().map { it.txidHex() }.toSet()
        s.r.rig.lie = { _, _, _ -> null }
        val count = s.r.rig.count(broadcast)
        vm.retry()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        assertEquals(3, vm.state.txids.size)
        assertEquals(3, s.sentAll().size)
        assertTrue(sentBefore.all { it in vm.state.txids }, "the ones that went stay in the list")
        assertTrue(s.r.rig.count(broadcast) - count <= 3, "the retry sends the one that is left (once to each source), not the three again")
    }

    @Test
    fun `when every transaction of a batch is refused nothing is kept reserved`() = rig { s ->
        val vm = threeAccountsRig(s)
        val index0 = s.wallet.snapshot().receive.index
        s.r.rig.lie = { m, _, _ -> if (m == broadcast) Reply.Error(1, "refused") else null }
        vm.confirm()
        assertEquals(ImportPhase.RESULT, vm.state.phase)
        assertEquals(SweepError.REJECTED, vm.state.error)
        assertEquals(index0, s.wallet.snapshot().receive.index, "the reservation is given back")
        s.r.rig.lie = { _, _, _ -> null }
        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        assertEquals(index0 + 3, s.wallet.snapshot().receive.index)
    }

    @Test
    fun `a receive address handed out between the review and the confirm makes the review again`() = rig { s ->
        val vm = threeAccountsRig(s)
        val first = vm.state.review!!.lines.map { it.address }
        s.wallet.newAddress()
        vm.confirm()
        assertEquals(ImportPhase.RESULT, vm.state.phase)
        assertEquals(SweepError.ADDRESSES_CHANGED, vm.state.error)
        assertTrue(vm.state.review!!.lines.map { it.address }.none { it in first.take(1) }, "the new review starts past the address handed out")
        assertTrue(s.sentAll().isEmpty())
        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase)
    }

    @Test
    fun `a batch that reaches past the gap limit is still one round, every address a destination of its own transaction`() = rig { s ->
        repeat(18) { s.wallet.newAddress() }                  // the screen is at 18, the limit is 19: two addresses fit, three are needed
        val vm = threeAccountsRig(s)
        val rv = vm.state.review!!
        assertEquals(3, rv.lines.size)
        assertEquals((18L..20L).map { s.wallet.address(0, it) }, rv.lines.map { it.address })
        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase)
        assertEquals(3, s.sentAll().size)
        assertEquals(0L, vm.state.stillSats, "nothing is left for another round")
    }

    @Test
    fun `a paper key of two addresses sweeps apart by default and in one payment by choice`() = rig { s ->
        val key = s.key(2)
        val (uncompressed, compressed) = s.pubs(key, false)
        s.payAll(s.script(uncompressed) to 20_000L, s.script(compressed) to 10_000L)
        val vm = s.sweepVm()
        vm.setKey(s.wif(key, false)); vm.lookup()
        assertEquals(SweepBuilder.Mode.KEEP_APART, vm.state.mode)
        assertEquals(2, vm.state.review!!.lines.size)
        assertTrue(vm.state.review!!.choiceShown)
        vm.confirm()
        assertEquals(SweepPhase.DONE, vm.state.phase)
        val txs = s.sentAll()
        assertEquals(2, txs.size)
        assertTrue(txs.all { it.inputs.size == 1 })
        assertEquals(2, txs.map { Hex.encode(it.outputs.single().script) }.toSet().size)
        assertNull(vm.state.error)
        assertNotNull(vm.state.txid)
    }
}
