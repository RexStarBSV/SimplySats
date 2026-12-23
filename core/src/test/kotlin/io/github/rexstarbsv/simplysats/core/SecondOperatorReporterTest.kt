// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.electrum.Operator
import io.github.rexstarbsv.simplysats.core.electrum.Spreader
import io.github.rexstarbsv.simplysats.core.ledger.CoinState
import io.github.rexstarbsv.simplysats.core.send.CheckCoin
import io.github.rexstarbsv.simplysats.core.send.CoinVerdict
import io.github.rexstarbsv.simplysats.core.send.SecondOperatorCheck
import io.github.rexstarbsv.simplysats.core.send.SpendCheckResult
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The second operator is picked by who reported the coin, never by the ranking at the moment of the check. */
class SecondOperatorReporterTest {

    @Test
    fun `an operator added between a pass and a send is never the one that confirms its own coin`() {
        val chain = TestChain(Chain.REGTEST.startStore())
        lateinit var all: List<Operator>
        var live: List<Operator> = List(3) { Operator("op$it", listOf(io.github.rexstarbsv.simplysats.core.electrum.Endpoint("op$it.invalid", 50002))) }
        val rig = ChainRig(chain, operatorCount = 4, liveOperators = { live })
        all = rig.operators
        live = all.take(3)
        LedgerRig(chain = chain, rig = rig).use { r ->
            val ledger = r.ledger(random = seededRandom(1))
            val secret = Hex.decode(ledger.snapshot().state.secret)
            val four = Spreader(all, secret, rig.spreadConfig, Random(1))
            val index = (0L..15L).first { four.primary(r.address(0, it)).id == "op3" }
            r.pay(0, index, 40_000, true)
            assertEquals(CoinState.PROVEN, ledger.refresh().state.coins.single().state)
            val address = r.address(0, index)
            val reporter = Spreader(live, secret, rig.spreadConfig, Random(1)).primary(address)
            // the list changes before any new pass: the added operator now ranks first for the address
            live = all
            assertEquals("op3", four.ranked(address)[0].id)
            assertEquals(reporter.id, four.ranked(address)[1].id, "the old first is now second, where the old rule asked it")

            rig.requests.clear()
            var asked: List<CheckCoin> = emptyList()
            ledger.checkWithSecondSource { engine, coins ->
                asked = coins
                val c = coins.single()
                assertEquals(setOf(reporter.id), c.reportedBy)
                assertEquals(SpendCheckResult.Clear, SecondOperatorCheck.run(engine, coins, allowOne = false, held = ledger.heldTip()))
                mapOf((c.txid to c.vout) to CoinVerdict.STILL_UNSPENT)
            }
            assertNotNull(asked.singleOrNull())
            val unspent = rig.requests.filter { it.method == ChainRig.UNSPENT }
            assertTrue(unspent.isNotEmpty())
            val reporterHost = reporter.endpoints.first().host
            assertTrue(unspent.none { it.host == reporterHost }, "the reporter was asked to confirm its own coin")
        }
    }

    @Test
    fun `the reporter survives a restart, and with no pass since the start the check still never asks it`() {
        val chain = TestChain(Chain.REGTEST.startStore())
        var live: List<Operator> = List(3) { Operator("op$it", listOf(io.github.rexstarbsv.simplysats.core.electrum.Endpoint("op$it.invalid", 50002))) }
        val rig = ChainRig(chain, operatorCount = 4, liveOperators = { live })
        val all = rig.operators
        LedgerRig(chain = chain, rig = rig).use { r ->
            val first = r.ledger(random = seededRandom(1))
            val secret = Hex.decode(first.snapshot().state.secret)
            val four = Spreader(all, secret, rig.spreadConfig, Random(1))
            val index = (0L..15L).first { four.primary(r.address(0, it)).id == "op3" }
            val tx = r.pay(0, index, 40_000, true)
            first.refresh()
            val reporter = Spreader(live, secret, rig.spreadConfig, Random(1)).primary(r.address(0, index)).id
            live = all
            // a restart: a new ledger over the same state file, and no pass yet
            val second = r.ledger()
            assertEquals(setOf(reporter), second.reportersOf(tx.txidHex(), second.snapshot().state.coins.single().vout))
            rig.requests.clear()
            second.checkWithSecondSource { engine, coins ->
                assertEquals(SpendCheckResult.Clear, SecondOperatorCheck.run(engine, coins, allowOne = false, held = second.heldTip()))
                emptyMap()
            }
            val reporterHost = all.first { it.id == reporter }.endpoints.first().host
            assertTrue(rig.requests.filter { it.method == ChainRig.UNSPENT }.none { it.host == reporterHost })
        }
    }

    @Test
    fun `a state file from before reporters were kept reads as unknown, so it cannot check and nobody is guessed`() {
        val chain = TestChain(Chain.REGTEST.startStore())
        LedgerRig(chain = chain, rig = ChainRig(chain)).use { r ->
            r.pay(0, 0, 40_000, true)
            val first = r.ledger()
            first.refresh()
            val old = r.store.load("w1") as io.github.rexstarbsv.simplysats.core.ledger.LedgerStore.Loaded.Ok
            r.store.save("w1", old.state.copy(reporters = emptyMap()))
            val ledger = r.ledger()
            val coin = ledger.snapshot().state.coins.single()
            assertEquals(emptySet(), ledger.reportersOf(coin.txid, coin.vout))
            val c = CheckCoin(coin.txid, coin.vout, coin.sats, r.address(0, 0), coin.height, ledger.reportersOf(coin.txid, coin.vout))
            r.rig.requests.clear()
            assertEquals(SpendCheckResult.CannotCheck, SecondOperatorCheck.run(ledger.checkEngine(), listOf(c), allowOne = false, held = r.held()))
            assertEquals(SpendCheckResult.CannotCheck, SecondOperatorCheck.run(ledger.checkEngine(), listOf(c), allowOne = true, held = r.held()))
            assertEquals(null, io.github.rexstarbsv.simplysats.core.send.SecondSourceCheck.check(ledger.checkEngine(), listOf(c), r.held()))
            assertEquals(0, r.rig.requests.count { it.method == ChainRig.UNSPENT })
        }
    }

    @Test
    fun `P4 the plan asks nobody for an address whose reporter is unknown`() {
        val ops = listOf("gorillapool", "satoshi-io", "own-aaaa").map { Operator(it, listOf(io.github.rexstarbsv.simplysats.core.electrum.Endpoint("$it.invalid", 50002))) }
        val spreader = Spreader(ops, ByteArray(32) { it.toByte() })
        val a = io.github.rexstarbsv.simplysats.core.electrum.Sample.receive(10).first()
        assertEquals(0, spreader.plan(listOf(a), io.github.rexstarbsv.simplysats.core.electrum.Purpose.PRE_SPEND, 1) { emptySet() }.batches.size)
        val known = spreader.plan(listOf(a), io.github.rexstarbsv.simplysats.core.electrum.Purpose.PRE_SPEND, 1) { setOf("gorillapool") }.batches.single().operator.id
        assertTrue(known != "gorillapool")
    }
}
