// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.electrum.Spreader
import io.github.rexstarbsv.simplysats.core.ledger.CoinState
import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.ledger.WalletLedger
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The scan runs through the lookup engine: no operator is asked about every address, each is asked only about what the wallet's
 * spreader gave it, a transaction and its branch are asked of an operator on the circuit of the bucket that listed it, and a restore
 * asks two operators about every address and still finds what a wallet made by the app's own rules holds.
 */
class ScanSpreadTest {

    private fun addressBySh(r: LedgerRig): Map<String, String> =
        (0L..120L).flatMap { i -> listOf(0L, 1L).map { c -> ChainRig.scripthashOf(r.script(c, i)) to r.address(c, i) } }.toMap()

    @Test
    fun `a routine pass asks each operator only its own addresses, and no operator sees them all`() = LedgerRig().use { r ->
        val txs = listOf(r.pay(0, 0, 50_000, true), r.pay(0, 3, 20_000, true), r.pay(0, 9, 1_000, true), r.pay(1, 1, 5_000, true))
        val ledger = r.ledger()
        val snap = ledger.refresh()
        assertEquals(Notice.NONE, snap.notice)
        assertEquals(76_000L, snap.proven)

        val spreader = Spreader(r.rig.operators, Hex.decode(snap.state.secret), r.rig.spreadConfig, Random(1))
        val byAddress = addressBySh(r)
        val histories = r.rig.requests.filter { it.method == ChainRig.HISTORY }
        val seen = histories.groupBy { it.host }.mapValues { (_, l) -> l.map { it.first!! }.toSet() }
        val everything = histories.map { it.first!! }.toSet()
        assertTrue(everything.size >= 50)                                   // receive 0 to 29 and change 0 to 21
        // Each address went to the operator the spreader ranks first for it, once, and to no other.
        for (req in histories) assertEquals(spreader.primary(byAddress.getValue(req.first!!)).endpoints.first().host, req.host)
        assertEquals(histories.size, everything.size)
        // No single source saw the wallet: every operator was asked, none was asked for everything, none for more than 60 percent.
        assertEquals(r.rig.operators.size, seen.size)
        for ((host, set) in seen) assertTrue(set.size < everything.size && set.size * 100 <= everything.size * 60, "$host saw ${set.size} of ${everything.size}")
        assertEquals(everything, seen.values.flatten().toSet())
        // One circuit per bucket, a circuit never on two operators, and the buckets are smaller than the operator's whole share.
        val perCircuit = histories.groupBy { it.circuit.token }
        for ((_, list) in perCircuit) assertEquals(1, list.map { it.host }.toSet().size)
        assertTrue(perCircuit.size > r.rig.operators.size, "a bucket per operator at least, more with more addresses")
        for ((host, set) in seen) {
            val circuits = histories.filter { it.host == host }.groupBy { it.circuit.token }
            assertTrue(circuits.values.all { c -> c.size < set.size }, "$host: one circuit saw the operator's whole share")
        }
        // A transaction and its branch are asked of an operator that listed it, on the circuit of the bucket that asked about its address.
        val owner = txs.associate { it.txidHex() to ChainRig.scripthashOf(it.outputs[0].script) }
        for (req in r.rig.requests.filter { it.method == ChainRig.TX || it.method == ChainRig.MERKLE }) {
            val sh = owner[req.first] ?: continue
            assertTrue(histories.any { it.first == sh && it.host == req.host && it.circuit.token == req.circuit.token },
                "${req.method} for a transaction of one address went elsewhere than its bucket")
        }
        // Nobody asked about the xpub, the wallet secret or an address, only scripthashes.
        val sent = r.rig.requests.joinToString(" ") { it.method + it.params }
        assertTrue(!sent.contains(r.xpub) && !sent.contains(snap.state.secret) && !sent.contains(r.address(0, 0)))
    }

    @Test
    fun `an operator that is down fails the pass for its share, and the others' answers are not used to draw a total`() = LedgerRig().use { r ->
        r.pay(0, 0, 50_000, true)
        val ledger = r.ledger()
        assertEquals(50_000L, ledger.refresh().proven)
        r.rig.lie = { m, _, host -> if (m == ChainRig.HISTORY && host == r.rig.operators[1].endpoints.first().host) io.github.rexstarbsv.simplysats.core.electrum.Reply.Disconnect else null }
        r.pay(0, 1, 7_000, true)
        val snap = ledger.refresh()
        assertEquals(Notice.INCOMPLETE, snap.notice)
        assertEquals(50_000L, snap.proven)                                  // never a total from what the others answered
    }

    @Test
    fun `a restore asks two operators about every address, keeps going while it finds use, and finds the coins`() = LedgerRig().use { r ->
        // Each payment within 20 of the one before: what the gap guard lets a wallet do, and what a restore reaches.
        r.pay(0, 0, 10_000, true); r.pay(0, 20, 20_000, true); r.pay(0, 40, 30_000, true); r.pay(1, 12, 4_000, false)
        val fresh = r.ledger("w2")
        val snap = fresh.restore()
        assertEquals(Notice.NONE, snap.notice)
        assertEquals(60_000L, snap.proven)
        assertEquals(4_000L, snap.reported)
        val byAddress = addressBySh(r)
        val histories = r.rig.requests.filter { it.method == ChainRig.HISTORY }
        val askedBy = histories.groupBy { it.first!! }.mapValues { (_, l) -> l.map { it.host }.toSet() }
        assertTrue(askedBy.values.all { it.size == 2 }, "every address went to exactly two operators")
        assertEquals(histories.size, askedBy.size * 2)
        val receive = askedBy.keys.mapNotNull { sh -> byAddress[sh]?.let { a -> (0L..120L).firstOrNull { r.address(0, it) == a } } }
        val change = askedBy.keys.mapNotNull { sh -> byAddress[sh]?.let { a -> (0L..120L).firstOrNull { r.address(1, it) == a } } }
        assertEquals((0L..60L).toSet(), receive.toSet())                    // 20 past the last used, 40
        assertEquals((0L..32L).toSet(), change.toSet())                     // 20 past the last used, 12
        assertEquals(40L, snap.state.knownReceive)
        // An operator that omits a payment another reports is named.
        assertEquals(emptySet(), snap.sources.disagreeing)
    }

    @Test
    fun `a restore with an operator missing says why and keeps the wallet empty rather than guess`() = LedgerRig().use { r ->
        r.pay(0, 0, 10_000, true)
        val one = LedgerRig(chain = r.chain, rig = ChainRig(r.chain, operatorCount = 1))
        val snap = one.ledger("w3").restore()
        assertEquals(Notice.NOT_ENOUGH_SOURCES, snap.notice)
        assertEquals(0L, snap.proven)
    }

    @Test
    fun `an operator that hides a payment another reports is named by the restore`() = LedgerRig().use { r ->
        val tx = r.pay(0, 5, 10_000, true)
        // an operator is named only for a payment mined LAG_BLOCKS under the tip: a fresher one may just not be seen yet
        repeat(io.github.rexstarbsv.simplysats.core.electrum.LAG_BLOCKS) { r.chain.mine(emptyList()) }
        val hidden = ChainRig.scripthashOf(r.script(0, 5))
        val liar = r.rig.operators[0].endpoints.first().host
        r.rig.lie = { m, p, host -> if (m == ChainRig.HISTORY && p[0] == hidden && host == liar) io.github.rexstarbsv.simplysats.core.electrum.Reply.Result("[]") else null }
        val snap = r.ledger("w4").restore()
        // Two operators were asked about that address: one of them hid it, so the other's word is the one used and the first is named.
        val askedLiar = r.rig.requests.any { it.method == ChainRig.HISTORY && it.first == hidden && it.host == liar }
        if (askedLiar) assertEquals(setOf("op0"), snap.sources.disagreeing) else assertEquals(emptySet(), snap.sources.disagreeing)
        assertEquals(10_000L, snap.proven)
        assertEquals(tx.txidHex(), snap.state.coins.single().txid)
    }

    /**
     * Create, receive anywhere the app allowed (the address on screen or any outstanding one, mined, in the mempool or mined later,
     * with the new-address taps between), wipe, restore with two operators: the same coins, the same states.
     */
    @Test
    fun `property - what the app allowed to be paid is found again by a restore from nothing`() {
        for (seed in 1L..12L) {
            val random = Random(seed)
            val chain = TestChain(Chain.REGTEST.startStore())
            LedgerRig(chain = chain, rig = ChainRig(chain, 3, seed = seed)).use { r ->
                val ledger = r.ledger()
                val waiting = ArrayList<Tx>()
                repeat(45) { step ->
                    val view = ledger.snapshot().receive
                    when (random.nextInt(8)) {
                        0, 1 -> {                                           // paid on the address on screen
                            val tx = r.pay(0, view.index, 1_000L + random.nextInt(50_000), mine = random.nextBoolean())
                            if (r.rig.heightOf(tx.txidHex()) == 0) waiting += tx
                        }
                        2 -> if (view.outstanding > 0) {                    // a reused outstanding address
                            val i = view.provenUsed + 1 + random.nextInt(view.outstanding)
                            r.pay(0, i, 1_000L + random.nextInt(50_000), mine = random.nextBoolean()).also { if (r.rig.heightOf(it.txidHex()) == 0) waiting += it }
                        }
                        3, 4 -> ledger.newAddress()
                        5 -> {                                              // the wallet's own change, at the lowest unused index
                            // past the last index a restore reaches no change is given (null): the spend is not planned
                            ledger.changeIndex()?.let { ci ->
                                val tx = r.pay(1, ci, 500L + random.nextInt(9_000), mine = random.nextBoolean())
                                if (r.rig.heightOf(tx.txidHex()) == 0) waiting += tx
                            }
                        }
                        6 -> { if (waiting.isNotEmpty()) { chain.mine(waiting.toList()); waiting.clear() } }
                        else -> chain.mine(emptyList())
                    }
                    val snap = ledger.refresh()
                    assertEquals(Notice.NONE, snap.notice, "seed $seed step $step")
                    assertTrue(snap.receive.index <= snap.state.knownReceive + Keygen.GAP_LIMIT, "seed $seed step $step: shown ${snap.receive.index}")
                }
                val before = ledger.refresh()
                // Wipe: a new phone, new state, nothing but the words (here the xpub they give) and the servers.
                val restored = WalletLedger("w1", r.xpub, Chain.REGTEST, LedgerStore(MemoryFiles(), io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(SoftKeys())), r.service, r.engine(), { r.now })
                val after = restored.restore()
                assertEquals(Notice.NONE, after.notice, "seed $seed")
                fun view(s: io.github.rexstarbsv.simplysats.core.ledger.LedgerSnapshot) =
                    s.state.coins.map { listOf(it.txid, it.vout, it.sats, it.chain, it.index, it.height, it.state) }.toSet()
                assertEquals(view(before), view(after), "seed $seed: the restore found other coins")
                assertEquals(before.proven, after.proven, "seed $seed")
                assertEquals(before.reported, after.reported, "seed $seed")
                assertEquals(before.state.knownReceive, after.state.knownReceive, "seed $seed")
                assertTrue(after.state.coins.all { it.state != CoinState.IMMATURE })
            }
        }
    }
}
