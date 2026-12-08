// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A payment with several outputs puts its change after them: the unconfirmed change is listed where it really is. */
class ChangeVoutOverlayTest {
    private val txid = "ab".repeat(32)

    @Test
    fun `the change of a two-output payment is the coin at output 2`() = LedgerRig().use { r ->
        r.pay(0, 0, 25_000, mine = true)
        val l = r.ledger()
        l.refresh()
        val coin = l.snapshot().state.coins.single()
        val id = l.reserve(listOf(coin.txid to coin.vout), 0, 5_000, -20_000, changeVout = 2)!!
        l.handOver(id)
        l.attach(id, txid)
        val coins = l.snapshot().state.coins.filter { it.txid == txid }
        assertEquals(listOf(2), coins.map { it.vout })
        val paid = l.snapshot().state.txs.single { it.txid == txid }.paid
        assertEquals(listOf(2L), paid.map { it.first })
        val again = r.ledger()
        assertEquals(listOf(2), again.snapshot().state.coins.filter { it.txid == txid }.map { it.vout }, "kept over a restart")
        assertTrue((r.store.load("w1") as LedgerStore.Loaded.Ok).state.pending.single().changeVout == 2)
    }

    @Test
    fun `a single payment keeps its change at output 1`() = LedgerRig().use { r ->
        r.pay(0, 0, 25_000, mine = true)
        val l = r.ledger()
        l.refresh()
        val coin = l.snapshot().state.coins.single()
        val id = l.reserve(listOf(coin.txid to coin.vout), 0, 5_000, -20_000, 1)!!
        l.attach(id, txid)
        assertEquals(listOf(1), l.snapshot().state.coins.filter { it.txid == txid }.map { it.vout })
    }
}
