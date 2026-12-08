// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Prepared
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import io.github.rexstarbsv.simplysats.core.electrum.Reply

/** A payment beaten by a mined conflicting spend is dropped at the first pass, flagged or not; send max needs no change index. */
class BeatenAndMaxTest {

    @Test
    fun `an unflagged payment beaten by a mined conflict is dropped at the first pass`() {
        SendFlowRig(operators = 2).use { r ->
            val fund = r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            r.rig.swallowBroadcast = true
            r.spender.send("w1", quote, PIN, "")
            r.rig.swallowBroadcast = false
            val outsideScript = Address.scriptForP2pkhAddress(r.outside, r.addressVersion)!!
            val conflict = spending(listOf(fund.txidHex() to 0), listOf(outsideScript to 999_000L))
            r.rig.add(conflict)
            r.chain.mine(listOf(conflict))
            r.ledger.refresh()
            assertEquals(0, r.ledger.pending().size, "the dead payment is gone at the first pass after the block")
        }
    }

    @Test
    fun `send max is not blocked when no change index is free`() {
        SendFlowRig().use { r ->
            r.fund(0, 100_000)
            val scripts = (0..59).associate { ChainRig.scripthashOf(r.lr.script(1, it.toLong())) to r.lr.script(1, it.toLong()) }
            ScanFixesTest().invent(r.lr, scripts, 95_000)
            r.ledger.refresh()
            assertEquals(Prepared.ChangeBlocked, r.prepare(10_000))
            val max = assertIs<Prepared.Ready>(r.prepare(null))
            assertEquals(null, max.quote.change)
        }
    }

    private fun keepsHold(mined: Boolean, noProof: Boolean) {
        SendFlowRig(operators = 2).use { r ->
            val fund = r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            r.rig.swallowBroadcast = true
            r.spender.send("w1", quote, PIN, "")
            r.rig.swallowBroadcast = false
            val outsideScript = Address.scriptForP2pkhAddress(r.outside, r.addressVersion)!!
            val conflict = spending(listOf(fund.txidHex() to 0), listOf(outsideScript to 999_000L))
            r.rig.add(conflict)
            if (mined) r.chain.mine(listOf(conflict))
            if (noProof) r.rig.lie = { m, _, _ -> if (m == ChainRig.MERKLE) Reply.Error(2) else null }
            r.ledger.refresh()
            assertEquals(1, r.ledger.pending().size, "mined=$mined noProof=$noProof: the hold stays without a proven mined conflict")
            assertTrue(r.prepare(100_000) !is Prepared.Ready, "the held coins are not offered")
        }
    }

    @Test
    fun `an unflagged payment keeps its hold when the conflict is unmined`() = keepsHold(mined = false, noProof = false)

    @Test
    fun `an unflagged payment keeps its hold when the conflict claims a height with no proof`() = keepsHold(mined = true, noProof = true)
}
