// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.Chain
import io.github.rexstarbsv.simplysats.core.ChainRig
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.LedgerRig
import io.github.rexstarbsv.simplysats.core.Tx
import io.github.rexstarbsv.simplysats.core.bridge.BridgeBroadcast
import io.github.rexstarbsv.simplysats.core.bridge.BroadcastExtra
import io.github.rexstarbsv.simplysats.core.payment
import kotlin.test.Test
import kotlin.test.assertEquals

/** What the sweep's broadcast tells the typed key's owner: taken, may be out, or rejected. */
class SweepBroadcastFixTest {
    private fun broadcast(
        r: LedgerRig, tx: Tx, min: () -> Int = { 2 }, extra: BroadcastExtra? = null,
    ): BroadcastOutcome = LedgerSweepNetwork(Chain.REGTEST, r.service, r.engine(), { r.now }, extra = { extra }, minSources = min).open().use {
        it.broadcast(tx.serialize(), tx.txidHex())
    }

    private val a = byteArrayOf(0x51)
    private val b = byteArrayOf(0x52)

    @Test
    fun `operators that only say they already knew the transaction have not taken it`() = LedgerRig().use { r ->
        val tx = payment(1, listOf(a to 1_000L))
        r.rig.add(tx)
        assertEquals(BroadcastOutcome.Lost, broadcast(r, tx))
    }

    @Test
    fun `a minimum of one source is honoured by the sweep`() = LedgerRig().use { r ->
        val tx = payment(2, listOf(a to 1_000L))
        assertEquals(BroadcastOutcome.Accepted, broadcast(r, tx, min = { 1 }))
        assertEquals(1, r.rig.count(ChainRig.BROADCAST))
    }

    @Test
    fun `two sources are asked by default`() = LedgerRig().use { r ->
        val tx = payment(3, listOf(a to 1_000L))
        assertEquals(BroadcastOutcome.Accepted, broadcast(r, tx))
        assertEquals(2, r.rig.count(ChainRig.BROADCAST))
    }

    @Test
    fun `operators that refuse while a bridge got the bytes and did not confirm are not a plain rejection`() = LedgerRig().use { r ->
        r.rig.add(payment(4, listOf(a to 1_000L)))
        val other = payment(4, listOf(b to 900L))
        assertEquals(BroadcastOutcome.Rejected, broadcast(r, other))
        assertEquals(BroadcastOutcome.Lost, broadcast(r, other, extra = BroadcastExtra { _, _ -> BridgeBroadcast.Charges }))
    }
}
