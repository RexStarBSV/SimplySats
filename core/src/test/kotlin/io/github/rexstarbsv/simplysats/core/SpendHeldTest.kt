// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** D1: a coin proven earlier at an address a later pass set aside is held, outside the balance, and spent only by "spend anyway" with its own tick. */
class SpendHeldTest {
    private fun lines(count: Int) = (0 until count).joinToString(",", "[", "]") { """{"height":1,"tx_hash":"%064x"}""".format(it.toLong() + 0x5000_0000_0000L) }
    private fun rows(count: Int) = (0 until count).joinToString(",", "[", "]") { """{"height":1,"tx_hash":"%064x","tx_pos":0,"value":1}""".format(it.toLong() + 0x6000_0000_0000L) }

    /** A wallet with 20,000 proven at receive 0 and 10,000 at receive 3, which both operators then refuse as too long. */
    private fun flooded(): SendFlowRig {
        val r = SendFlowRig()
        r.fund(0, 20_000)
        r.fund(3, 10_000)
        assertEquals(30_000L, r.ledger.snapshot().proven)
        val sh = io.github.rexstarbsv.simplysats.core.electrum.Scripthash.ofScript(r.lr.script(0, 3))
        val before = r.rig.lie
        r.rig.lie = { m, p, h ->
            when {
                m == ChainRig.HISTORY && p[0] == sh -> Reply.Result(lines(10_001))
                m == ChainRig.UNSPENT && p[0] == sh -> Reply.Result(rows(10_001))
                else -> before(m, p, h)
            }
        }
        return r
    }

    @Test
    fun `a held coin is outside the balance and is not spent unless the user says spend anyway`() {
        flooded().use { r ->
            val snap = r.ledger.refresh()
            assertEquals(Notice.PARTIAL, snap.notice)
            assertEquals(20_000L, snap.proven)
            assertEquals(10_000L, snap.heldSats)
            assertEquals(10_000L, r.spender.heldSats("w1"))
            // 25,000 does not fit in the 20,000 that is proven: held coins are never taken by themselves
            assertIs<Prepared.Insufficient>(r.prepare(25_000))
            assertTrue(r.spender.maxSendable("w1") < 20_000L, "the most sendable is below the proven 20,000 once the fee is taken")
        }
    }

    @Test
    fun `spend anyway takes the held coin, says so in the review, asks no operator about it, and needs its own tick`() {
        flooded().use { r ->
            r.ledger.refresh()
            r.spender.spendHeldAnyway("w1", true)
            r.events.clear()
            val n0 = r.rig.requests.size
            val quote = r.ready(25_000)
            assertTrue(quote.heldCoins)
            assertFalse(quote.heldTicked)
            // the proven coin at receive 0 was asked of a second operator; the held one was not
            val asked = r.rig.requests.drop(n0).filter { it.method == ChainRig.UNSPENT }.map { it.first }
            assertTrue(asked.isNotEmpty() && Scripthash3.of(r, 0) in asked, "the proven coin was checked")
            assertTrue(Scripthash3.of(r, 3) !in asked, "the held coin's address was asked in the pre-spend check")
            assertEquals(SendResult.HeldNotTicked, r.spender.send("w1", quote, PIN, ""))
            assertTrue(r.sentTxs.isEmpty())
            val sent = r.spender.send("w1", quote.copy(heldTicked = true), PIN, "")
            assertIs<SendResult.Sent>(sent)
            assertEquals(1, r.sentTxs.size)
            // the held coin is now spoken for: gone from the held list as the ledger lays the payment over it
            assertTrue(r.ledger.snapshot().held.isEmpty())
        }
    }

    @Test
    fun `spend anyway off again, a plan never takes held coins`() {
        flooded().use { r ->
            r.ledger.refresh()
            r.spender.spendHeldAnyway("w1", true)
            r.spender.spendHeldAnyway("w1", false)
            assertIs<Prepared.Insufficient>(r.prepare(25_000))
        }
    }

    @Test
    fun `turning spend anyway off throws away a review made with held coins`() {
        flooded().use { r ->
            r.ledger.refresh()
            r.spender.spendHeldAnyway("w1", true)
            val quote = r.ready(25_000)
            r.spender.spendHeldAnyway("w1", false)
            assertEquals(SendResult.Stale, r.spender.send("w1", quote.copy(heldTicked = true), PIN, ""))
            assertTrue(r.sentTxs.isEmpty())
        }
    }

    private object Scripthash3 {
        fun of(r: SendFlowRig, index: Long) = io.github.rexstarbsv.simplysats.core.electrum.Scripthash.ofScript(r.lr.script(0, index))
    }
}
