// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.electrum.Scripthash
import io.github.rexstarbsv.simplysats.core.ledger.CoinState
import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import io.github.rexstarbsv.simplysats.core.ledger.PendingSpend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The held-coin rules: a flagged hold is settled only by proof, "already known" is not "sent", and a payment never handed over is not held. */
class HeldCoinsFixTest {
    private fun stored(r: SendFlowRig) = (r.lr.store.load("w1") as LedgerStore.Loaded.Ok).state

    @Test
    fun `a refused payment listed once by the party that holds it keeps its hold when the listing stops`() {
        SendFlowRig().use { r ->
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            r.rig.lie = { m, _, _ -> if (m == ChainRig.BROADCAST) Reply.Error(1, "bad-txns-inputs-missingorspent") else null }
            assertIs<SendResult.Rejected>(r.spender.send("w1", quote, PIN, ""))
            val tx = r.sentTxs.last(); val txid = tx.txidHex()
            val changeHash = Scripthash.ofScript(r.lr.script(1, 0))
            r.rig.lie = { m, p, _ -> when {
                m == ChainRig.HISTORY && p[0] == changeHash -> Reply.Result("""[{"height":0,"tx_hash":"$txid"}]""")
                m == "blockchain.transaction.get" && p[0] == txid -> Reply.Result("\"${tx.toHex()}\"")
                else -> null } }
            r.ledger.refresh()
            assertEquals(1, r.ledger.pending().size, "an unproven listing settled the hold")
            r.rig.lie = { _, _, _ -> null }
            r.ledger.refresh()
            assertEquals(1, r.ledger.pending().size)
            assertTrue(r.ledger.pending().single().mayHaveGoneOut)
            assertTrue(r.prepare(100_000) !is Prepared.Ready, "the held coins were offered again")
        }
    }

    @Test
    fun `an operator that only says it already knows the transaction does not make it sent`() {
        SendFlowRig().use { r ->
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            r.rig.lie = { m, _, _ -> if (m == ChainRig.BROADCAST) Reply.Error(1, "txn-already-known") else null }
            assertIs<SendResult.MayHaveGoneOut>(r.spender.send("w1", quote, PIN, ""))
            assertTrue(r.ledger.pending().single().mayHaveGoneOut)
            r.rig.lie = { _, _, _ -> null }
            r.lr.now += PendingSpend.MAX_AGE_MS * 3
            r.ledger.refresh()
            assertEquals(1, r.ledger.pending().size, "age freed a flagged hold")
        }
    }

    @Test
    fun `an unmined listing of an unflagged payment does not free its coins`() {
        SendFlowRig().use { r ->
            r.fund(0, 1_000_000)
            assertIs<SendResult.Sent>(r.spender.send("w1", r.ready(100_000), PIN, ""))
            val tx = r.sentTxs.last(); val txid = tx.txidHex()
            val changeHash = Scripthash.ofScript(r.lr.script(1, 0))
            r.rig.lie = { m, p, _ -> when {
                m == ChainRig.HISTORY && p[0] == changeHash -> Reply.Result("""[{"height":0,"tx_hash":"$txid"}]""")
                m == "blockchain.transaction.get" && p[0] == txid -> Reply.Result("\"${tx.toHex()}\"")
                else -> null } }
            r.ledger.refresh()
            assertEquals(1, r.ledger.pending().size, "an unmined listing settled the hold")
            r.rig.lie = { m, _, _ -> if (m == ChainRig.HISTORY) Reply.Result("[]") else null }
            r.ledger.refresh()
            assertEquals(1, r.ledger.pending().size, "the hold went when the listing stopped")
            assertTrue(r.prepare(100_000) !is Prepared.Ready, "the held coins were offered again")
        }
    }

    @Test
    fun `a verdict from an operator after another took the payment holds the coins and says the verdict`() {
        SendFlowRig(operators = 2).use { r ->
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            var seen = 0
            r.rig.lie = { m, _, _ -> if (m == ChainRig.BROADCAST && seen++ == 1) Reply.Error(1, "txn-mempool-conflict") else null }
            val out = r.spender.send("w1", quote, PIN, "")
            assertIs<SendResult.MayHaveGoneOut>(out)
            assertTrue(out.reason.contains("txn-mempool-conflict"), out.reason)
            assertTrue(r.ledger.pending().single().mayHaveGoneOut)
        }
    }

    @Test
    fun `a sent payment no pass reports after a day is flagged, not freed`() {
        SendFlowRig().use { r ->
            r.fund(0, 1_000_000)
            assertIs<SendResult.Sent>(r.spender.send("w1", r.ready(100_000), PIN, ""))
            assertEquals(false, r.ledger.pending().single().mayHaveGoneOut)
            r.rig.lie = { m, _, _ -> if (m == ChainRig.HISTORY) Reply.Result("[]") else null }
            r.lr.now += PendingSpend.MAX_AGE_MS + 1
            r.ledger.refresh()
            assertTrue(r.ledger.pending().single().mayHaveGoneOut, "the payment was dropped without a word")
            assertEquals(1, r.ledger.releaseMayHaveGoneOut())
        }
    }

    @Test
    fun `the hand-over is saved before the first request and cleared when an operator takes the payment`() {
        SendFlowRig().use { r ->
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            var atBroadcast: PendingSpend? = null
            r.rig.lie = { m, _, _ ->
                if (m == ChainRig.BROADCAST && atBroadcast == null) atBroadcast = stored(r).pending.singleOrNull()
                null
            }
            assertIs<SendResult.Sent>(r.spender.send("w1", quote, PIN, ""))
            val seen = atBroadcast!!
            assertTrue(seen.handedOver && seen.mayHaveGoneOut, "nothing was saved before the bytes left")
            val after = stored(r).pending.single()
            assertTrue(after.handedOver && !after.mayHaveGoneOut)
        }
    }

    @Test
    fun `a death in the middle of the hand-over leaves a hold, and one before it leaves none`() {
        SendFlowRig().use { r ->
            r.fund(0, 1_000_000)
            val coin = r.ledger.snapshot().state.coins.single()
            val signedOnly = r.ledger.reserve(listOf(coin.txid to coin.vout), null, 0, -1, 1)!!
            r.ledger.attach(signedOnly, "ab".repeat(32))
            assertEquals(1, stored(r).pending.size)
            val restarted = r.lr.ledger()
            assertEquals(0, restarted.pending().size, "a payment never handed over is held on after a restart")
            assertEquals(0, stored(r).pending.size)

            val out = restarted.reserve(listOf(coin.txid to coin.vout), null, 0, -1, 1)!!
            restarted.attach(out, "cd".repeat(32))
            restarted.handOver(out)
            val again = r.lr.ledger().pending().single()
            assertTrue(again.mayHaveGoneOut && again.handedOver, "a payment that was being handed over must stay held")
        }
    }

    @Test
    fun `a signed payment that was never handed over is not counted as sent`() {
        SendFlowRig().use { r ->
            r.fund(0, 1_000_000)
            val coin = r.ledger.snapshot().state.coins.single()
            val id = r.ledger.reserve(listOf(coin.txid to coin.vout), null, 0, -1, 1)!!
            r.ledger.attach(id, "ab".repeat(32))
            val held = r.ledger.pending()
            assertEquals(0, held.count { !it.mayHaveGoneOut && it.handedOver })
            r.ledger.handOver(id); r.ledger.taken(id)
            assertEquals(1, r.ledger.pending().count { !it.mayHaveGoneOut && it.handedOver })
        }
    }

    @Test
    fun `a retry after nothing was handed over starts clean`() {
        SendFlowRig().use { r ->
            r.fund(0, 1_000_000)
            val coin = r.ledger.snapshot().state.coins.single()
            val id = r.ledger.reserve(listOf(coin.txid to coin.vout), null, 0, -1, 1)!!
            r.ledger.attach(id, "ab".repeat(32)); r.ledger.handOver(id); r.ledger.handBack(id)
            val p = r.ledger.pending().single()
            assertTrue(!p.handedOver && !p.mayHaveGoneOut)
            assertEquals(CoinState.PROVEN, r.ledger.snapshot().state.coins.firstOrNull()?.state ?: CoinState.PROVEN)
        }
    }
}
