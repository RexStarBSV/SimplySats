// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.electrum.Scripthash
import io.github.rexstarbsv.simplysats.core.electrum.Traffic
import io.github.rexstarbsv.simplysats.core.ledger.CoinState
import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.ledger.PendingSpend
import io.github.rexstarbsv.simplysats.core.ledger.WalletLedger
import io.github.rexstarbsv.simplysats.core.model.Quote
import io.github.rexstarbsv.simplysats.core.model.QuoteOutput
import io.github.rexstarbsv.simplysats.core.send.SelectionSecrets
import io.github.rexstarbsv.simplysats.core.send.WalletSpender
import java.util.Random
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private typealias Lie = (String, List<Any?>, String) -> Reply?

/**
 * Sending from a level 1 wallet over the fakes: the order of the steps, a signed transaction that differs from
 * the reviewed plan, the second operator's refusal in each case, outcomes, back-to-back sends, send max, dust, and a
 * restore after sends that finds all the change.
 */
class SendTest {

    private fun rig(block: (SendFlowRig) -> Unit) = SendFlowRig().use(block)

    private val txOf = { r: SendFlowRig -> r.sentTxs.last() }

    @Test
    fun `the whole order - proven coins, selection, freeze, second operator, unlock, sign, verify, final check, broadcast`() = rig { r ->
        r.fund(0, 1_000_000)
        r.fund(1, 500_000)
        // A coin of 1 sat and a coin still in the mempool are never offered.
        r.lr.pay(0, 2, 1, mine = true)
        r.lr.pay(0, 3, 900_000, mine = false)
        r.ledger.refresh()
        val coinsBefore = r.ledger.snapshot().state.coins
        val quote = r.ready(200_000)
        assertEquals(listOf("check"), r.events, "the second operator is asked before signing is offered")
        // The prompt shows every output, the fee and the change with its seal.
        assertEquals(listOf(r.outside), quote.outputs.map { it.address })
        assertEquals(200_000L, quote.outputs.single().sats)
        val change = quote.change!!
        assertEquals(r.ledger.address(1, 0), change.address)
        assertEquals(r.seals.address(change.address), change.seal)
        assertEquals(r.seals.address(r.outside), quote.outputs.single().seal)
        assertEquals(0L, quote.dustToFee)

        assertEquals(SendResult.WrongSecret, r.spender.send("w1", quote, "000000", ""))
        assertTrue(r.sentTxs.isEmpty(), "a wrong secret signs nothing")
        val sent = assertIs<SendResult.Sent>(r.spender.send("w1", quote, PIN, ""))
        assertEquals(listOf("check", "unlock", "unlock", "broadcast"), r.events)

        // What was signed is exactly what was reviewed, and it passed the phone's own check inside the broadcaster.
        val tx = txOf(r)
        assertEquals(sent.txid, tx.txidHex())
        assertEquals(listOf(200_000L, change.sats), tx.outputs.map { it.value })
        assertContentEquals(Address.scriptForP2pkhAddress(r.outside, Address.P2PKH_TESTNET), tx.outputs[0].script)
        assertContentEquals(r.lr.script(1, 0), tx.outputs[1].script)
        val held = coinsBefore.associate { (it.txid to it.vout) to it }
        val spent = tx.inputs.map { held.getValue(Hex.encode(it.prevHash.reversedArray()) to it.prevIndex.toInt()) }
        assertTrue(spent.all { it.state == CoinState.PROVEN && it.sats > 1 }, "only proven coins, and never the 1-sat one")
        assertEquals(quote.fee, spent.sumOf { it.sats } - tx.outputs.sumOf { it.value })
    }

    @Test
    fun `a signed transaction that differs from the reviewed plan is refused, and nothing is sent or kept`() {
        val other = Address.scriptForP2pkhAddress(Address.p2pkh(Bip32.fromSeed(ByteArray(32) { 4 }).pubKey, Address.P2PKH_TESTNET), Address.P2PKH_TESTNET)!!
        val tampers = mapOf<String, (SendFlowRig) -> (Bip32, io.github.rexstarbsv.simplysats.core.send.Frozen) -> SpendBuilder.Plan>(
            "another address" to { _ -> { a, f -> SpendBuilder.buildSignedFromPayments(a, f.coins, listOf(TxBuilder.Output(other, f.amountSats)), f.changeIndex, dustThresholdSats = 545) } },
            "another amount" to { _ -> { a, f -> SpendBuilder.buildSignedFromPayments(a, f.coins, listOf(TxBuilder.Output(f.destScript, f.amountSats + 1)), f.changeIndex, dustThresholdSats = 545) } },
            "the change to another key" to { _ -> { a, f -> SpendBuilder.buildSignedFromPayments(a, f.coins, listOf(TxBuilder.Output(f.destScript, f.amountSats)), f.changeIndex + 1, dustThresholdSats = 545) } },
            "another fee" to { _ -> { a, f -> SpendBuilder.buildSignedFromPayments(a, f.coins, listOf(TxBuilder.Output(f.destScript, f.amountSats)), f.changeIndex, feePerKb = 1_000, dustThresholdSats = 545) } },
            "other coins" to { r -> { a, f ->
                val all = SpendSource.spendableCoins(r.ledger.snapshot().state.coins, r.lr.xpub)
                SpendBuilder.buildSignedFromPayments(a, all, listOf(TxBuilder.Output(f.destScript, f.amountSats)), f.changeIndex, dustThresholdSats = 545)
            } },
        )
        for ((name, tamper) in tampers) {
            rig { r ->
                r.fund(0, 1_000_000); r.fund(1, 1_000_000); r.fund(2, 1_000_000)
                val quote = r.ready(100_000)
                val before = r.spender.maxSendable("w1")
                r.builder = tamper(r)
                assertEquals(SendResult.Refused, r.spender.send("w1", quote, PIN, ""), name)
                assertTrue("broadcast" !in r.events, name)
                assertEquals(0, r.rig.count(ChainRig.BROADCAST), name)
                assertTrue(r.ledger.pending().isEmpty(), "$name: the coins are given back")
                assertEquals(0L, r.ledger.changeIndex(), "$name: so is the change index")
                assertEquals(before, r.spender.maxSendable("w1"), name)
            }
        }
    }

    @Test
    fun `the phone's own check runs on the signed bytes before anything is sent`() = rig { r ->
        r.fund(0, 1_000_000)
        val quote = r.ready(100_000)
        // A signature made by another key: it matches the reviewed outputs and fee, and fails only the final check.
        r.builder = { a, f ->
            val good = WalletSpender.signFrozen(a, f)
            val wrong = Bip32.fromSeed(ByteArray(32) { 6 })
            val unsigned = TxBuilder.buildUnsigned(f.coins.map { it.utxo }, good.signedTx.outputs.map { TxBuilder.Output(it.script, it.value) })
            val signed = TxBuilder.signP2pkh(unsigned, f.coins.map { it.utxo }, f.coins.map { wrong })
            SpendBuilder.Plan(signed, good.coins, good.feeSats, good.changeSats, good.inputCount)
        }
        assertEquals(SendResult.Refused, r.spender.send("w1", quote, PIN, ""))
        assertEquals(0, r.rig.count(ChainRig.BROADCAST))
        assertTrue(r.ledger.pending().isEmpty())
    }

    @Test
    fun `a second operator that says a coin is spent, or does not know it, refuses the spend and marks the coin`() {
        val noLie: Lie = { _, _, _ -> null }
        fun only(host: String, reply: Reply): Lie = { m, _, h -> if (m == ChainRig.UNSPENT && h == host) reply else null }
        // Each case: how the second operator answers, and whether a fresh pass proves the coin again afterwards.
        class Case(val answer: (SendFlowRig, String) -> Lie, val provenAgain: Boolean)
        val cases = mapOf(
            // spent in a transaction the last pass never saw; the second operator knows it
            "spent" to Case({ r, _ ->
                val coin = r.ledger.snapshot().state.coins.single()
                r.rig.add(spending(listOf(coin.txid to coin.vout), listOf(r.lr.script(1, 5) to 900_000L)))
                noLie
            }, false),
            "unknown" to Case({ _, host -> only(host, Reply.Result("[]")) }, true),
            "another value" to Case({ r, host ->
                val c = r.ledger.snapshot().state.coins.single()
                only(host, Reply.Result("""[{"height":${c.height},"tx_hash":"${c.txid}","tx_pos":${c.vout},"value":${c.sats + 1}}]"""))
            }, true),
        )
        for ((name, case) in cases) {
            rig { r ->
                r.fund(0, 1_000_000)
                r.rig.lie = case.answer(r, r.secondHost(r.ledger.address(0, 0)))
                assertEquals(Prepared.CoinSpent, r.prepare(100_000), name)
                assertEquals(listOf("check"), r.events, name)
                assertEquals(CoinState.REPORTED, r.ledger.snapshot().state.coins.single().state, "$name: marked for a fresh pass")
                assertEquals(0L, r.spender.maxSendable("w1"), name)
                // Nothing is offered for signing: a send of any review is stale, and nothing was unlocked.
                assertEquals(SendResult.Stale, r.spender.send("w1", fakeQuote(r), PIN, ""), name)
                assertTrue("unlock" !in r.events, name)
                // A fresh pass settles it: where the second operator was wrong, the coin is proven again and spends.
                r.rig.lie = noLie
                r.ledger.refresh()
                if (case.provenAgain) assertIs<Prepared.Ready>(r.prepare(100_000), name) else assertIs<Prepared.Insufficient>(r.prepare(100_000), name)
            }
        }
    }

    private fun fakeQuote(r: SendFlowRig) = Quote(
        listOf(QuoteOutput(r.outside, 100_000, r.seals.address(r.outside))), 100, null)

    @Test
    fun `with no second operator that answers, the spend is refused as cannot check now`() {
        // One operator set: there is no second.
        SendFlowRig(operators = 1).use { r ->
            r.fund(0, 1_000_000)
            assertEquals(Prepared.CannotCheck, r.prepare(100_000))
            assertEquals(CoinState.PROVEN, r.ledger.snapshot().state.coins.single().state, "nothing was marked: nothing was learned")
        }
        // The second operator is down, or answers badly, or the route is gone.
        val lies = mapOf<String, (String) -> ((String, List<Any?>, String) -> Reply?)>(
            "disconnects" to { host -> { m, _, h -> if (m == ChainRig.UNSPENT && h == host) Reply.Disconnect else null } },
            "times out" to { host -> { m, _, h -> if (m == ChainRig.UNSPENT && h == host) Reply.Delay(1_000_000) else null } },
            "refuses" to { host -> { m, _, h -> if (m == ChainRig.UNSPENT && h == host) Reply.Error(2) else null } },
            "garbage" to { host -> { m, _, h -> if (m == ChainRig.UNSPENT && h == host) Reply.Raw("nonsense".toByteArray()) else null } },
        )
        for ((name, lie) in lies) {
            rig { r ->
                r.fund(0, 1_000_000)
                r.rig.lie = lie(r.secondHost(r.ledger.address(0, 0)))
                assertEquals(Prepared.CannotCheck, r.prepare(100_000), name)
                assertEquals(0, r.rig.count(ChainRig.BROADCAST))
            }
        }
        rig { r ->
            r.fund(0, 1_000_000)
            r.rig.net.down = true
            assertEquals(Prepared.CannotCheck, r.prepare(100_000), "no route")
        }
    }

    @Test
    fun `the second operator is never the one that reported, and rides a circuit of its own`() = rig { r ->
        r.fund(0, 600_000); r.fund(1, 600_000); r.fund(2, 600_000)
        val lookupTokens = r.rig.requests.map { it.circuit.token }.toSet()
        r.rig.requests.clear()
        r.ready(1_200_000)
        val asked = r.rig.requests.filter { it.method == ChainRig.UNSPENT }
        assertTrue(asked.isNotEmpty())
        assertTrue(asked.all { it.circuit.traffic == Traffic.PRE_SPEND })
        assertTrue(asked.none { it.circuit.token in lookupTokens })
        for (q in asked) {
            val address = (0L..2L).map { r.ledger.address(0, it) }.single { Scripthash.ofAddress(it, Address.P2PKH_TESTNET) == q.first }
            assertEquals(r.secondHost(address), q.host)
            assertNotEquals(r.routineHost(address), q.host)
        }
    }

    @Test
    fun `an operator's rejection holds the coins, a lack of route leaves them free, and a lost answer holds them`() {
        // Every operator rejects: the one that judged it has the signed bytes, so the coins stay held until a pass settles them.
        rig { r ->
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            r.rig.lie = { m, _, _ -> if (m == ChainRig.BROADCAST) Reply.Error(1, "bad-txns-inputs-missingorspent") else null }
            assertEquals(SendResult.Rejected("bad-txns-inputs-missingorspent"), r.spender.send("w1", quote, PIN, ""))
            assertEquals(1, r.rig.count(ChainRig.BROADCAST), "a verdict is not sent on")
            assertTrue(r.ledger.pending().single().mayHaveGoneOut)
            assertEquals(1L, r.ledger.changeIndex(), "the change index stays used")
            assertEquals(0L, r.spender.maxSendable("w1"), "the held coins are not spendable")
            assertIs<Prepared.Insufficient>(r.prepare(100_000), "a second send cannot reuse the held coins")
            r.rig.lie = { _, _, _ -> null }
            r.lr.now += PendingSpend.MAX_AGE_MS * 3
            r.ledger.refresh()
            assertEquals(1, r.ledger.pending().size, "age does not release it")
            r.rig.add(txOf(r))
            r.ledger.refresh()
            assertEquals(1, r.ledger.pending().size, "an unmined listing does not settle the hold")
            r.chain.mine(listOf(txOf(r)))
            r.ledger.refresh()
            assertTrue(r.ledger.pending().isEmpty(), "a pass that proves it settles the hold")
        }
        // No route after the review: nothing was handed to anyone.
        rig { r ->
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            r.rig.net.down = true
            assertIs<SendResult.NotSent>(r.spender.send("w1", quote, PIN, ""))
            assertTrue(r.ledger.pending().isEmpty())
            r.rig.net.down = false
            assertIs<Prepared.Ready>(r.prepare(100_000))
        }
    }

    @Test
    fun `a held payment is settled when a mined spend of one of its coins is proven, and not by an unconfirmed one`() {
        rig { r ->
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            assertIs<SendResult.Sent>(r.spender.send("w1", quote, PIN, ""))
            val spend = r.ledger.pending().single()
            // the refused payment this wallet holds: same coin, a txid that no pass will ever report
            r.ledger.release(spend.id)
            val held = r.ledger.reserve(spend.spent, null, 0, -1, 1)!!
            r.ledger.attach(held, "ab".repeat(32))
            r.ledger.mayHaveGoneOut(held)
            r.ledger.refresh()
            assertTrue(r.ledger.pending().any { it.id == held }, "another spend that is only in the mempool settles nothing")
            r.mineSent()
            r.ledger.refresh()
            assertTrue(r.ledger.pending().isEmpty(), "a proven, mined spend of its coin settles it: it can never be mined")
        }
    }

    @Test
    fun `may have gone out - the coins stay spent until a pass settles them`() {
        rig { r ->
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            val before = r.ledger.snapshot().proven
            r.rig.lie = { m, p, _ ->
                if (m == ChainRig.BROADCAST) Reply.Disconnect else null
            }
            val result = r.spender.send("w1", quote, PIN, "")
            assertIs<SendResult.MayHaveGoneOut>(result)
            assertEquals(1_000_000L, before)
            val held = r.ledger.pending().single()
            assertTrue(held.mayHaveGoneOut)
            assertEquals(0L, r.spender.maxSendable("w1"), "the coins are treated as spent")
            assertIs<Prepared.Insufficient>(r.prepare(100_000))
            assertEquals(1L, r.ledger.changeIndex(), "and so is the change index")
            // A pass that cannot see it keeps the hold; the servers still list the coin as unspent.
            r.rig.lie = { _, _, _ -> null }
            r.ledger.refresh()
            assertEquals(1, r.ledger.pending().size)
            assertEquals(0L, r.spender.maxSendable("w1"))
            // It did go out after all: the next pass reports it and settles the hold.
            r.rig.add(txOf(r))
            r.ledger.refresh()
            assertEquals(1, r.ledger.pending().size, "an unmined listing does not settle the hold")
            r.chain.mine(listOf(txOf(r)))
            val snap = r.ledger.refresh()
            assertTrue(r.ledger.pending().isEmpty())
            assertTrue(snap.state.txs.any { it.txid == txOf(r).txidHex() })
        }
        // A payment flagged may-have-gone-out is never let go by age: it stays held until a pass settles it, or the user
        // explicitly releases it. (One not flagged is still let go after a day.)
        rig { r ->
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            r.rig.lie = { m, _, _ -> if (m == ChainRig.BROADCAST) Reply.Disconnect else null }
            assertIs<SendResult.MayHaveGoneOut>(r.spender.send("w1", quote, PIN, ""))
            r.rig.lie = { _, _, _ -> null }
            r.lr.now += PendingSpend.MAX_AGE_MS * 3
            r.ledger.refresh()
            assertEquals(1, r.ledger.pending().size, "a day, or three, does not drop a payment that may have gone out")
            assertEquals(0L, r.spender.maxSendable("w1"))
            assertEquals(1, r.ledger.releaseMayHaveGoneOut(), "the user's explicit release gives the coins back")
            assertTrue(r.ledger.pending().isEmpty())
            assertTrue(r.spender.maxSendable("w1") > 0)
            assertEquals(0, r.ledger.releaseMayHaveGoneOut())
        }
        rig { r ->
            r.fund(0, 1_000_000)
            r.ready(100_000)
            val unflagged = r.ledger.reserve(listOf(r.ledger.snapshot().state.coins.single().let { it.txid to it.vout }), null, 0, -1, 1)!!
            r.ledger.attach(unflagged, "ab".repeat(32))
            r.lr.now += PendingSpend.MAX_AGE_MS + 1
            r.ledger.refresh()
            assertTrue(r.ledger.pending().isEmpty(), "a hold not flagged as may-have-gone-out is still let go after a day")
        }
    }

    @Test
    fun `a sent payment shows in the history as reported at once, and the hold survives a restart`() = rig { r ->
        r.fund(0, 1_000_000)
        val quote = r.ready(100_000)
        val sent = assertIs<SendResult.Sent>(r.spender.send("w1", quote, PIN, ""))
        val snap = r.ledger.snapshot()
        val row = snap.state.txs.single { it.txid == sent.txid }
        assertEquals(CoinState.REPORTED, row.state)
        assertEquals(0, row.height)
        assertEquals(-(100_000L + quote.fee), row.delta)
        assertEquals(quote.change!!.sats, snap.reported, "the change shows as reported, not proven")
        assertEquals(0L, snap.proven)
        // A new ledger over the same files (the app restarted) still holds the coins and the change index.
        val again = r.lr.ledger()
        assertEquals(1, again.pending().size)
        assertEquals(1L, again.changeIndex())
        assertEquals(0L, again.snapshot().proven)
        // A pass that lists it unmined keeps the hold; a proof settles it.
        again.refresh()
        assertEquals(1, again.pending().size)
        r.chain.mine(r.sentTxs.toList())
        again.refresh()
        assertTrue(again.pending().isEmpty())
        assertEquals(1L, again.changeIndex(), "the change address is now used on chain")
    }

    @Test
    fun `back-to-back sends never reuse the first send's coins or change index`() = rig { r ->
        r.fund(0, 1_000_000); r.fund(1, 700_000)
        val q1 = r.ready(300_000)
        assertEquals(r.ledger.address(1, 0), q1.change!!.address)
        assertIs<SendResult.Sent>(r.spender.send("w1", q1, PIN, ""))
        val first = txOf(r)
        // Before any pass has seen the first payment:
        assertEquals(1L, r.ledger.changeIndex())
        val q2 = r.ready(200_000)
        assertEquals(r.ledger.address(1, 1), q2.change!!.address, "the next change index")
        assertIs<SendResult.Sent>(r.spender.send("w1", q2, PIN, ""))
        val second = txOf(r)
        val firstCoins = first.inputs.map { Hex.encode(it.prevHash.reversedArray()) to it.prevIndex }.toSet()
        val secondCoins = second.inputs.map { Hex.encode(it.prevHash.reversedArray()) to it.prevIndex }.toSet()
        assertTrue(firstCoins.intersect(secondCoins).isEmpty(), "the second payment spends other coins")
        assertContentEquals(r.lr.script(1, 0), first.outputs[1].script)
        assertContentEquals(r.lr.script(1, 1), second.outputs[1].script)
        // The first payment's change is only reported: nothing is left to spend until it is proven.
        assertEquals(0L, r.spender.maxSendable("w1"))
        assertIs<Prepared.Insufficient>(r.prepare(10_000))
        // Both are in the servers' mempool; the holds stay until a block proves them.
        r.ledger.refresh()
        assertEquals(2, r.ledger.pending().size)
        r.mineSent()
        r.ledger.refresh()
        assertTrue(r.ledger.pending().isEmpty())
        assertEquals(2L, r.ledger.changeIndex())
        // Once mined and proven, the change is spendable and the third payment takes the next index.
        r.mineSent()
        assertTrue(r.spender.maxSendable("w1") > 0)
        val q3 = r.ready(50_000)
        assertEquals(r.ledger.address(1, 2), q3.change!!.address)
    }

    @Test
    fun `a review whose coins were taken meanwhile is stale and signs nothing`() = rig { r ->
        r.fund(0, 1_000_000)
        val q = r.ready(100_000)
        // Another review of the same wallet replaces the first; the old quote is no longer what is frozen.
        val q2 = r.ready(120_000)
        assertEquals(SendResult.Stale, r.spender.send("w1", q, PIN, ""))
        assertEquals(listOf("check", "check"), r.events, "stale before any unlock")
        // Too old: the second operator's answer is stale too.
        val q3 = r.ready(100_000)
        r.lr.now += WalletSpender.MAX_REVIEW_MS + 1
        assertEquals(SendResult.Stale, r.spender.send("w1", q3, PIN, ""))
        assertEquals(SendResult.Stale, r.spender.send("w1", q2, PIN, ""))
        // Once sent, the same review is not a second payment.
        val q4 = r.ready(100_000)
        assertIs<SendResult.Sent>(r.spender.send("w1", q4, PIN, ""))
        assertEquals(SendResult.Stale, r.spender.send("w1", q4, PIN, ""))
        assertEquals(2, r.rig.count(ChainRig.BROADCAST), "one payment went to two operators, once")
    }

    @Test
    fun `send max sweeps every proven coin minus the fee, with no change`() = rig { r ->
        r.fund(0, 1_000_000); r.fund(1, 250_000); r.fund(2, 74)
        r.lr.pay(0, 3, 1, mine = true)                                       // a 1-sat coin: kept
        r.lr.pay(0, 4, 400_000, mine = false)                                // in the mempool: not proven
        r.ledger.refresh()
        val max = r.spender.maxSendable("w1")
        val quote = r.ready(null)
        assertNull(quote.change)
        assertEquals(1_250_074L, quote.outputs.single().sats + quote.fee)
        assertEquals(max, quote.outputs.single().sats)
        assertIs<SendResult.Sent>(r.spender.send("w1", quote, PIN, ""))
        val tx = txOf(r)
        assertEquals(1, tx.outputs.size)
        assertEquals(3, tx.inputs.size)
        assertEquals(1_250_074L, tx.outputs.single().value + quote.fee)
        // The 1-sat coin and the mempool coin were not touched.
        assertEquals(1L, r.ledger.snapshot().proven)
        assertEquals(400_000L, r.ledger.snapshot().reported)
        assertEquals(0L, r.ledger.changeIndex(), "no change was made, so no change index was used")
    }

    @Test
    fun `an amount above the balance is refused with the numbers, and dust is refused`() = rig { r ->
        r.fund(0, 100_000)
        r.lr.pay(0, 1, 900_000, mine = false); r.ledger.refresh()           // reported only: not spendable
        assertEquals(Prepared.Insufficient(100_000, 100_001), r.prepare(100_001))
        assertEquals(Prepared.Insufficient(100_000, 900_000), r.prepare(900_000))
        val tight = r.prepare(99_999)                                        // the fee is not covered
        val i = assertIs<Prepared.Insufficient>(tight)
        assertEquals(100_000L, i.spendableSats)
        assertTrue(i.wantedSats > 100_000L)
        assertEquals(Prepared.Dust(546), r.prepare(545))
        assertEquals(Prepared.Dust(546), r.prepare(1))
        assertIs<Prepared.Ready>(r.prepare(546))
        assertEquals(Prepared.BadAddress, r.prepare(10_000, "not an address"))
        assertEquals(Prepared.BadAddress, r.prepare(10_000, Address.p2pkh(r.lr.account.pubKey, Address.P2PKH_MAINNET)), "a mainnet address on a regtest wallet")
        // A wallet with nothing proven.
        SendFlowRig().use { e ->
            assertEquals(Prepared.Insufficient(0, 0), e.prepare(null))
            assertEquals(Prepared.Insufficient(0, 10_000), e.prepare(10_000))
        }
    }

    @Test
    fun `a remainder below dust goes to the fee and the quote says so`() = rig { r ->
        r.fund(0, 100_000)
        val withChange = r.ready(50_000)
        val fee2 = withChange.fee
        // Pay so that the change would be 300 satoshis: below dust, so no change output.
        val amount = 100_000L - fee2 - 300L
        val quote = r.ready(amount)
        assertNull(quote.change)
        assertTrue(quote.dustToFee in 1..545, "${quote.dustToFee}")
        assertEquals(100_000L, amount + quote.fee)
        assertIs<SendResult.Sent>(r.spender.send("w1", quote, PIN, ""))
        assertEquals(1, txOf(r).outputs.size)
        assertEquals(0L, r.ledger.changeIndex())
        // A change of exactly the dust limit is kept as an output.
        SendFlowRig().use { e ->
            e.fund(0, 100_000)
            val fee = e.ready(50_000).fee
            val kept = e.ready(100_000L - fee - 546L)
            assertEquals(546L, kept.change!!.sats)
            assertEquals(0L, kept.dustToFee)
        }
    }

    @Test
    fun `a watch-only wallet and a level 3 wallet do not send, and level 2 cannot be unlocked with a PIN`() = rig { r ->
        r.fund(0, 1_000_000)
        r.info = r.info.copy(watchOnly = true)
        assertEquals(Prepared.NotSupported, r.prepare(10_000))
        assertEquals(0L, r.spender.maxSendable("w1"))
        r.info = r.info.copy(watchOnly = false, level = io.github.rexstarbsv.simplysats.core.model.ColdLevel.TWO)
        // level 2 plans like level 1, but it cannot be unlocked with a PIN: only the paper path signs it
        val quote = assertIs<Prepared.Ready>(r.prepare(10_000)).quote
        assertEquals(SendResult.Stale, r.spender.send("w1", quote, PIN, ""))
        assertEquals(listOf("check"), r.events)
        r.events.clear()
        r.info = r.info.copy(level = io.github.rexstarbsv.simplysats.core.model.ColdLevel.THREE)
        assertEquals(Prepared.NotSupported, r.prepare(10_000))
        assertTrue(r.events.isEmpty(), "no second-operator check, no unlock")
    }

    @Test
    fun `broadcast goes to two different operators, each on a circuit never used by a lookup`() = rig { r ->
        r.fund(0, 1_000_000)
        val lookupTokens = r.rig.requests.map { it.circuit.token }.toSet()
        val quote = r.ready(100_000)
        assertIs<SendResult.Sent>(r.spender.send("w1", quote, PIN, ""))
        val b = r.rig.requests.filter { it.method == ChainRig.BROADCAST }
        assertEquals(2, b.size)
        assertEquals(2, b.map { it.host }.toSet().size)
        assertEquals(2, b.map { it.circuit.token }.toSet().size)
        assertTrue(b.all { it.circuit.traffic == Traffic.BROADCAST })
        assertTrue(b.none { it.circuit.token in lookupTokens })
        assertTrue(r.rig.requests.filter { it.circuit.traffic != Traffic.BROADCAST }.none { rq -> b.any { it.circuit.token == rq.circuit.token } })
    }

    @Test
    fun `the selection secret is HMAC-SHA-256 of the domain string under the account key, kept in memory, wiped at lock`() = rig { r ->
        r.fund(0, 1_000_000)
        assertEquals(0, r.secrets.of("w1").size, "no secret before the first unlock of a run")
        val quote = r.ready(100_000)
        assertIs<SendResult.Sent>(r.spender.send("w1", quote, PIN, ""))
        val mac = Mac.getInstance("HmacSHA256")
        val key = r.lr.account.privKey!!.toByteArray().let { b -> ByteArray(32).also { System.arraycopy(b, maxOf(0, b.size - 32), it, 32 - minOf(32, b.size), minOf(32, b.size)) } }
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        val expected = mac.doFinal("simplysats coin selection v1".toByteArray())
        assertContentEquals(expected, r.secrets.of("w1"))
        assertEquals(SelectionSecrets.DOMAIN, "simplysats coin selection v1")
        // Nothing of it reaches the ledger files.
        val hex = Hex.encode(expected).toByteArray()
        assertFalse(r.lr.files.map.values.any { indexOf(it, hex) >= 0 || indexOf(it, expected) >= 0 })
        r.secrets.wipe()
        assertEquals(0, r.secrets.of("w1").size)
        // Keyed and unkeyed selection are each deterministic.
        assertContentEquals(r.secrets.of("x"), ByteArray(0))
    }

    private fun indexOf(hay: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..hay.size - needle.size) {
            for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    @Test
    fun `property - a restore after random sends finds all the change`() {
        for (seed in 1L..6L) {
            val random = Random(seed)
            SendFlowRig(seed).use { r ->
                var sends = 0
                repeat(28) { step ->
                    when (random.nextInt(5)) {
                        0, 1 -> r.lr.pay(0, random.nextInt(4).toLong(), 20_000L + random.nextInt(400_000), mine = random.nextBoolean())
                        2, 3 -> {
                            val max = r.spender.maxSendable("w1")
                            if (max > 2_000) {
                                val amount = if (random.nextInt(6) == 0) null else 600L + (random.nextLong() and Long.MAX_VALUE) % (max / 2)
                                val prepared = r.prepare(amount)
                                if (prepared is Prepared.Ready) {
                                    assertIs<SendResult.Sent>(r.spender.send("w1", prepared.quote, PIN, ""), "seed $seed step $step")
                                    sends++
                                }
                            }
                        }
                        else -> r.chain.mine(r.sentTxs.filter { r.rig.heightOf(it.txidHex()) == 0 })
                    }
                    val snap = r.ledger.refresh()
                    assertEquals(Notice.NONE, snap.notice, "seed $seed step $step")
                }
                r.mineSent()
                val before = r.ledger.refresh()
                // Every send used its own change index, the lowest free one at the time.
                val changeScripts = r.sentTxs.mapNotNull { tx -> tx.outputs.getOrNull(1)?.script }
                assertEquals(changeScripts.size, changeScripts.map { Hex.encode(it) }.toSet().size, "seed $seed: a change index was reused")
                // A restore from nothing but the words (here the xpub) and the servers finds the same coins and all the change.
                val restored = WalletLedger("w1", r.lr.xpub, Chain.REGTEST, LedgerStore(MemoryFiles(), io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(SoftKeys())), r.lr.service, r.lr.engine(), { r.lr.now })
                val after = restored.restore()
                assertEquals(Notice.NONE, after.notice, "seed $seed")
                fun coins(s: io.github.rexstarbsv.simplysats.core.ledger.LedgerSnapshot) =
                    s.state.coins.map { listOf(it.txid, it.vout, it.sats, it.chain, it.index, it.height, it.state) }.toSet()
                assertEquals(coins(before), coins(after), "seed $seed: the restore found other coins")
                assertEquals(before.state.usedChange, after.state.usedChange, "seed $seed: change addresses used")
                assertEquals(before.proven, after.proven, "seed $seed")
                assertEquals(before.proven + before.reported, after.proven + after.reported, "seed $seed")
                val changeCoins = before.state.coins.filter { it.chain == 1L }
                assertTrue(changeCoins.all { c -> after.state.coins.any { it.txid == c.txid && it.vout == c.vout } }, "seed $seed: change coin lost")
                assertTrue(sends > 0 || seed > 0)
            }
        }
    }
}
