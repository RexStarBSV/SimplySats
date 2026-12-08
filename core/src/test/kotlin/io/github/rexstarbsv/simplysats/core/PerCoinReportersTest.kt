// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A coin's reporters are the operators that listed its transaction at the coin's own address, not at every address the transaction touches. */
class PerCoinReportersTest {
    @Test
    fun `with two operators a change coin of a payment spent from the other operator's address can be checked`() {
        for (seed in 1L..6L) {
            SendFlowRig(seed = seed, operators = 2).use { r ->
                val change = r.ledger.address(1, 0)
                val idx = (0L..15L).first { r.routineHost(r.ledger.address(0, it)) != r.routineHost(change) }
                r.fund(idx, 1_000_000)
                assertIs<SendResult.Sent>(r.spender.send("w1", r.ready(300_000), PIN, ""))
                r.mineSent()
                val coin = r.ledger.snapshot().state.coins.single()
                assertEquals(1, r.ledger.reportersOf(coin.txid, coin.vout).size)
                assertIs<Prepared.Ready>(r.prepare(100_000))
                assertIs<Prepared.Ready>(r.prepare(null))
                r.ledger.refresh()
                assertIs<Prepared.Ready>(r.prepare(100_000))
            }
        }
    }

    @Test
    fun `the per-coin reporters survive a restart`() {
        SendFlowRig(operators = 2).use { r ->
            val change = r.ledger.address(1, 0)
            val idx = (0L..15L).first { r.routineHost(r.ledger.address(0, it)) != r.routineHost(change) }
            r.fund(idx, 1_000_000)
            assertIs<SendResult.Sent>(r.spender.send("w1", r.ready(300_000), PIN, ""))
            r.mineSent()
            val coin = r.ledger.snapshot().state.coins.single()
            val saved = (r.lr.store.load("w1") as LedgerStore.Loaded.Ok).state
            assertTrue(saved.reporters.keys.all { it.endsWith(":${coin.vout}") || it.endsWith(":0") })
            assertEquals(r.ledger.reportersOf(coin.txid, coin.vout), r.lr.ledger().reportersOf(coin.txid, coin.vout))
        }
    }

    @Test
    fun `a file saved with a reporter per transaction still reads and covers each of its coins until a pass rewrites it`() {
        SendFlowRig(operators = 2).use { r ->
            r.fund(0, 500_000)
            val coin = r.ledger.snapshot().state.coins.single()
            val saved = (r.lr.store.load("w1") as LedgerStore.Loaded.Ok).state
            r.lr.store.save("w1", saved.copy(reporters = mapOf(coin.txid to setOf("old-op"))))
            val reread = r.lr.ledger()
            assertEquals(setOf("old-op"), reread.reportersOf(coin.txid, coin.vout))
            reread.refresh()
            assertTrue(reread.reportersOf(coin.txid, coin.vout) != setOf("old-op"))
        }
    }
}
