// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.scale

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.Chain
import io.github.rexstarbsv.simplysats.core.ChainRig
import io.github.rexstarbsv.simplysats.core.LedgerRig
import io.github.rexstarbsv.simplysats.core.TestChain
import io.github.rexstarbsv.simplysats.core.Tx
import io.github.rexstarbsv.simplysats.core.electrum.EngineConfig
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.electrum.Scripthash
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.payment
import io.github.rexstarbsv.simplysats.core.seededRandom
import io.github.rexstarbsv.simplysats.core.sweep.LedgerSweepNetwork
import io.github.rexstarbsv.simplysats.core.sweep.ScanOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Plan groups O (a slow and a lagging honest operator) and I (the import of a deep history) at the pass level. An honest operator that is
 * only slow or late is not a bad source and is not named; an import walks consecutive used addresses on a chain.
 */
class OperatorsImportScaleTest {
    private var tag = 20_000

    private fun ledgerRig(config: EngineConfig? = null): LedgerRig {
        val chain = TestChain(Chain.REGTEST.startStore())
        return LedgerRig(chain, ChainRig(chain, config = config))
    }

    private fun pay(r: LedgerRig, index: Long, sats: Long): Tx = payment(tag++, listOf(r.script(0, index) to sats)).also { r.rig.add(it) }

    /** Operator [host] lists only what is at least [lag] blocks below the tip, and answers every other request as the honest server does. */
    private fun lag(r: LedgerRig, host: String, lag: Int) {
        val before = r.rig.lie
        r.rig.lie = { m, p, h ->
            if (h == host && m == ChainRig.HISTORY) {
                val sh = p[0] as String
                val tip = r.chain.store.tipHeight
                val rows = r.rig.knownTxs().filter { tx -> tx.outputs.any { Scripthash.ofScript(it.script) == sh } }
                    .map { it to r.rig.heightOf(it.txidHex()) }.filter { (_, height) -> height in 1..(tip - lag) }
                Reply.Result(rows.joinToString(",", "[", "]") { (tx, height) -> """{"height":$height,"tx_hash":"${tx.txidHex()}"}""" })
            } else before(m, p, h)
        }
    }

    private fun slow(r: LedgerRig, host: String) {
        val before = r.rig.lie
        r.rig.lie = { m, p, h -> if (h == host && m != "server.version") Reply.Delay(25_000) else before(m, p, h) }
    }

    private fun scenario(r: LedgerRig) {
        val old = (0L..4L).map { pay(r, it, 10_000) }
        r.chain.mine(old)
        repeat(8) { r.chain.mine(emptyList()) }
        val fresh = (5L..6L).map { pay(r, it, 20_000) }
        r.chain.mine(fresh)
    }

    private fun namesOf(restore: Boolean, world: (LedgerRig) -> Unit = ::scenario, seed: Long = 1L, setup: (LedgerRig) -> Unit): Triple<Set<String>, Map<String, Int>, Notice> {
        ledgerRig().use { r ->
            world(r)
            setup(r)
            val ledger = r.ledger(random = seededRandom(seed))
            val snap = if (restore) ledger.restore() else ledger.refresh()
            var last = snap
            repeat(5) { last = ledger.refresh() }
            return Triple(snap.sources.disagreeing + last.sources.disagreeing, snap.sources.badProof + last.sources.badProof, snap.notice)
        }
    }

    @Test
    fun `O-06 a slow honest operator is not named in a restore or a routine pass`() {
        for (restore in listOf(true, false)) {
            val (named, bad, notice) = namesOf(restore) { slow(it, "op1.invalid") }
            ScaleReport.record("O-06", "restore" to restore, "namedDisagreeing" to named.sorted().joinToString("+"), "badProof" to bad.size, "notice" to notice)
            assertTrue(named.isEmpty() && bad.isEmpty(), "restore=$restore named $named bad $bad")
        }
    }

    /** In how many of [tries] wallets (each with its own random spread of addresses over operators) the honest laggard is named. */
    private fun namedCount(restore: Boolean, blocks: Int, tries: Int = 8): Int =
        (1..tries).count { seed ->
            val (named, bad, _) = namesOf(restore, seed = seed.toLong()) { lag(it, "op1.invalid", blocks) }
            assertTrue(bad.isEmpty(), "lag $blocks restore=$restore: bad proofs $bad")
            "op1" in named
        }

    @Test
    fun `O-02 an honest operator behind by 1, 3 and 6 blocks is named by no restore and no routine pass`() {
        for (blocks in listOf(1, 3, 6)) {
            val r = namedCount(true, blocks)
            val p = namedCount(false, blocks)
            ScaleReport.record("O-02", "lagBlocks" to blocks, "restoreNamedOf8" to r, "routineNamedOf8" to p)
            assertEquals(0, p, "routine pass, lag $blocks")
            assertEquals(0, r, "restore, lag $blocks")
        }
    }

    @Test
    fun `O-02 an operator that leaves out payments mined 9 blocks and more under the tip is still named by a restore`() {
        // behind by 10 blocks: it lists nothing of the old payments (9 deep) or the fresh ones; the old are past the LAG_BLOCKS window
        val named = namedCount(true, 10, tries = 12)
        ScaleReport.record("O-02-deep", "lagBlocks" to 10, "restoreNamedOf12" to named)
        assertTrue(named > 0, "the rule went blind: a hider of old payments is never named")
    }

    @Test
    fun `O-02 a payment only one operator has seen in the mempool names nobody`() {
        val mempool: (LedgerRig) -> Unit = { r ->
            r.chain.mine((0L..2L).map { pay(r, it, 10_000) })
            pay(r, 3, 20_000)                              // unmined: operator op1 does not list it yet
        }
        for (restore in listOf(true, false)) {
            repeat(8) {
                val (named, bad, _) = namesOf(restore, mempool) { lag(it, "op1.invalid", 0) }
                assertTrue(named.isEmpty() && bad.isEmpty(), "restore=$restore named $named bad $bad")
            }
        }
    }

    @Test
    fun `O-02 a liar that invents a mined line gets no honest operator named`() {
        val world: (LedgerRig) -> Unit = { r -> r.chain.mine((0L..2L).map { pay(r, it, 10_000) }); repeat(8) { r.chain.mine(emptyList()) } }
        repeat(8) {
            val (named, bad, _) = namesOf(true, world) { r ->
                val before = r.rig.lie
                val sh = Scripthash.ofScript(r.script(0, 4))
                val liar = "op0.invalid"
                r.rig.lie = { m, p, h ->
                    if (h == liar && m == ChainRig.HISTORY && p[0] == sh) Reply.Result("""[{"height":2,"tx_hash":"${"ab".repeat(32)}"}]""") else before(m, p, h)
                }
            }
            assertTrue(named.isEmpty(), "named $named for a line nobody can prove")
            assertTrue(bad.isEmpty(), "bad $bad")
        }
    }

    // ---- I: the import of a deep history ----

    private fun importRig(n: Int, config: EngineConfig?): Pair<LedgerRig, LedgerSweepNetwork> {
        val r = ledgerRig(config)
        val txs = (0 until n).map { pay(r, it.toLong(), 1_000) }
        txs.chunked(250).forEach { r.chain.mine(it) }
        return r to LedgerSweepNetwork(Chain.REGTEST, r.service, r.engine(), { r.now })
    }

    @Test
    fun `I-01 an import of consecutive used addresses finds every coin, with no pacing`() {
        val sizes = if (ScaleReport.long) listOf(50, 240, 500, 1_500) else listOf(50, 240)
        for (n in sizes) {
            val (r, net) = importRig(n, null)
            r.use {
                val t0 = System.nanoTime()
                val b0 = r.rig.replyBytes.get()
                var known = -1L to -1L
                var rounds = 0
                var out: ScanOutcome
                do {
                    out = net.open().scanAccount(r.xpub, 30, known)
                    rounds++
                    if (out is ScanOutcome.Unavailable) known = out.known
                } while (out is ScanOutcome.Unavailable && rounds < 30)
                assertTrue(out is ScanOutcome.Done, "$n addresses: ${(out as? ScanOutcome.Unavailable)?.notice}")
                assertEquals(n, (out as ScanOutcome.Done).coins.size)
                ScaleReport.record("I-01", "usedAddresses" to n, "scanCalls" to rounds, "requests" to r.rig.requests.size,
                    "replyBytes" to r.rig.replyBytes.get() - b0, "wallMs" to (System.nanoTime() - t0) / 1_000_000)
            }
        }
    }

    /** Production pacing on the fake clock: the depth reached by each scan call, until it stops moving. */
    private fun pacedDepths(n: Int): List<Long> {
        val (r, net) = importRig(n, EngineConfig())
        r.use {
            var known = -1L to -1L
            val depths = ArrayList<Long>()
            repeat(12) {
                val out = net.open().scanAccount(r.xpub, 30, known)
                when (out) {
                    is ScanOutcome.Done -> { depths.add(out.known.first); return depths }
                    is ScanOutcome.Unavailable -> { depths.add(out.known.first); known = out.known }
                }
            }
            ScaleReport.record("I-02", "usedAddresses" to n, "depths" to depths.joinToString(","), "fakeClockSeconds" to r.rig.clock.ms / 1000)
            return depths
        }
    }

    @Test
    fun `I-02 an import over production pacing on a fake clock reaches the end of 120 used addresses (400 in the long run) in one call`() {
        val n = if (ScaleReport.long) 400 else 120
        val depths = pacedDepths(n)
        ScaleReport.record("I-02-depths", "usedAddresses" to n, "depths" to depths.joinToString(","), "calls" to depths.size)
        // predicted finding I1 is refuted for the engine's own pacing and deadline (fake clock); the scan's 20 minute deadline reads the real clock and is not covered here
        assertEquals(listOf(n - 1L), depths)
    }
}
