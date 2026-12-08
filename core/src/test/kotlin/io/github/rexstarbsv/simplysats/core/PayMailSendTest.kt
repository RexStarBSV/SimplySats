// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.model.Quote
import io.github.rexstarbsv.simplysats.core.model.QuoteOutput
import io.github.rexstarbsv.simplysats.core.paymail.HostAnswer
import io.github.rexstarbsv.simplysats.core.paymail.HostOutput
import io.github.rexstarbsv.simplysats.core.paymail.HostUrl
import io.github.rexstarbsv.simplysats.core.ledger.PendingSpend
import io.github.rexstarbsv.simplysats.core.paymail.PayMailHost
import io.github.rexstarbsv.simplysats.core.paymail.PayMailName
import io.github.rexstarbsv.simplysats.core.paymail.PayMailOffer
import io.github.rexstarbsv.simplysats.core.paymail.PayMailProblem
import io.github.rexstarbsv.simplysats.core.paymail.PaymentBeef
import io.github.rexstarbsv.simplysats.core.send.SecondOperatorCheck
import io.github.rexstarbsv.simplysats.core.send.WalletSpender
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A PayMail host the spender asks, scripted by a test: what it offers, what it answers, and what it was handed. */
internal class FakeHost(private val events: MutableList<String>) : PayMailHost {
    class Got(val txid: String, val rawHex: String, val beefHex: String?)

    var outputs: (Long) -> List<HostOutput> = { emptyList() }
    var answer: () -> HostAnswer = { HostAnswer.Accepted() }
    var direct: Boolean? = null
    var basic = false
    var beefOnly = false
    var viaDns: String? = null

    /** What an accepting host's answer names: nothing, the transaction handed to it, or this other id. */
    var names: Names = Names.NOTHING
    var otherId = "ff".repeat(32)

    enum class Names { NOTHING, OURS, OTHER }
    val got = ArrayList<Got>()

    override fun offer(name: PayMailName, sats: Long, direct: Boolean): PayMailOffer {
        events += "offer"
        this.direct = direct
        return if (basic) PayMailOffer(name, sats, outputs(sats), "", null, null, "0123456789abcdef", direct, basic = true, viaDns = viaDns)
        else PayMailOffer(name, sats, outputs(sats), "ref1", if (beefOnly) null else HostUrl("host.example", "/tx"), HostUrl("host.example", "/beef"), "0123456789abcdef", direct, viaDns = viaDns)
    }

    override fun submit(offer: PayMailOffer, txid: String, rawHex: String, beefHex: String?): HostAnswer {
        events += "host"
        got += Got(txid, rawHex, beefHex)
        val a = answer()
        return if (a is HostAnswer.Accepted && a.txid == null) when (names) {
            Names.NOTHING -> a
            Names.OURS -> HostAnswer.Accepted(txid)
            Names.OTHER -> HostAnswer.Accepted(otherId)
        } else a
    }
}

/**
 * A PayMail payment from a level 1 wallet over the fakes: every host output is in the frozen review and
 * must be what is signed, the order (offer, second operator, unlock, sign, final check, host, broadcast), the BEEF built
 * from held proofs, and what each answer of the host does.
 */
class PayMailSendTest {
    private val handle = "alice@host.example"
    private val addr1 = Address.p2pkh(Bip32.fromSeed(ByteArray(32) { 9 }).pubKey, Address.P2PKH_TESTNET)
    private val addr2 = Address.p2pkh(Bip32.fromSeed(ByteArray(32) { 10 }).pubKey, Address.P2PKH_TESTNET)
    private val s1 = Address.scriptForP2pkhAddress(addr1, Address.P2PKH_TESTNET)!!
    private val s2 = Address.scriptForP2pkhAddress(addr2, Address.P2PKH_TESTNET)!!
    private val opReturn = Hex.decode("6a0b68656c6c6f20776f726c64")

    private fun rig(block: (SendFlowRig, FakeHost) -> Unit) = SendFlowRig().use { r ->
        val host = FakeHost(r.events)
        r.payMail = host
        r.fund(0, 1_000_000)
        r.fund(1, 500_000)
        block(r, host)
    }

    private fun split(vararg scripts: ByteArray): (Long) -> List<HostOutput> = { sats ->
        val each = sats / scripts.size
        scripts.mapIndexed { i, s -> HostOutput(s, if (i == scripts.size - 1) sats - each * (scripts.size - 1) else each) }
    }

    private fun ready(r: SendFlowRig, sats: Long = 100_000) =
        assertIs<Prepared.Ready>(r.spender.preparePayMail("w1", handle, sats, false)).quote

    @Test
    fun `every host output is in the review with its seal, and what is signed is exactly them in order, then the change`() = rig { r, host ->
        host.outputs = split(s1, s2)
        val quote = ready(r)
        assertEquals(handle, quote.payMail)
        assertEquals(listOf(addr1, addr2), quote.outputs.map { it.address })
        assertEquals(listOf(50_000L, 50_000L), quote.outputs.map { it.sats })
        assertEquals(listOf(r.seals.address(addr1), r.seals.address(addr2)), quote.outputs.map { it.seal })
        assertTrue(quote.outputs.all { it.isAddress })
        assertFalse(quote.hasScriptOutputs)
        val change = quote.change!!
        assertEquals(r.ledger.address(1, 0), change.address)
        assertEquals(listOf("offer", "check"), r.events, "the host is asked first, then a second operator checks the coins")

        val coinsBefore = r.ledger.snapshot().state.coins.associateBy { it.txid to it.vout }
        val sent = assertIs<SendResult.Sent>(r.spender.send("w1", quote, PIN, ""))
        assertTrue(sent.hostConfirmed && sent.judged)
        assertEquals(listOf("offer", "check", "unlock", "host", "broadcast"), r.events, "the host is handed it before the wallet's own broadcast")
        val tx = r.sentTxs.single()
        assertEquals(listOf(50_000L, 50_000L, change.sats), tx.outputs.map { it.value })
        assertContentEquals(s1, tx.outputs[0].script)
        assertContentEquals(s2, tx.outputs[1].script)
        assertContentEquals(r.lr.script(1, 0), tx.outputs[2].script)
        val spent = tx.inputs.map { coinsBefore.getValue(Hex.encode(it.prevHash.reversedArray()) to it.prevIndex.toInt()) }
        assertTrue(spent.all { it.state == io.github.rexstarbsv.simplysats.core.ledger.CoinState.PROVEN })
        assertEquals(quote.fee, spent.sumOf { it.sats } - tx.outputs.sumOf { it.value })
        // the wallet's own broadcast went to two operators, and the host got the same transaction
        assertEquals(2, r.rig.count(ChainRig.BROADCAST))
        val got = host.got.single()
        assertEquals(tx.txidHex(), got.txid)
        assertEquals(tx.toHex(), got.rawHex)
    }

    @Test
    fun `the BEEF is built from the proofs held for the coins, validates, and folds to the held headers`() = rig { r, host ->
        host.outputs = split(s1)
        val quote = ready(r, 100_000)
        assertIs<SendResult.Sent>(r.spender.send("w1", quote, PIN, ""))
        val tx = r.sentTxs.single()
        val beef = Hex.decode(assertNotNull(host.got.single().beefHex, "a BEEF was built"))
        val env = Beef.parse(beef)
        assertEquals(Beef.MAGIC_V1, env.version)
        val parents = tx.inputs.map { Hex.encode(it.prevHash.reversedArray()) }.distinct()
        assertEquals(parents.sorted(), env.txs.dropLast(1).map { it.txid })
        // the payment is the last entry, and carries no proof of its own
        assertEquals(tx.txidHex(), env.txs.last().txid)
        assertNull(env.txs.last().bumpIndex)
        assertContentEquals(tx.serialize(), env.txs.last().rawTx)
        // every ancestor is proven by a BUMP that folds to the header this wallet holds at that height
        for (p in env.txs.dropLast(1)) {
            val header = assertNotNull(r.chain.store.header(r.chain.placed.getValue(p.txid).height))
            assertTrue(Beef.verifyTxInclusion(env, p.txid, header), "the proof of ${p.txid.take(8)} folds to the held header")
            assertEquals(p.txid, txFromHex(Hex.encode(p.rawTx)).txidHex())
        }
        assertEquals(env.bumps.size, env.txs.dropLast(1).size)
        // the same bytes round-trip
        assertContentEquals(beef, Beef.build(env))
    }

    @Test
    fun `a BEEF is built only when every parent has a proof that folds to a header held, else the raw route is left to the client`() = rig { r, host ->
        host.outputs = split(s1)
        val fundTxids = r.ledger.snapshot().state.coins.map { it.txid }
        val tx = run {
            val quote = ready(r, 100_000)
            assertIs<SendResult.Sent>(r.spender.send("w1", quote, PIN, ""))
            r.sentTxs.single()
        }
        val parent = Hex.encode(tx.inputs.first().prevHash.reversedArray())
        val held = assertNotNull(r.ledger.heldProof(parent))
        val header = { h: Int -> r.chain.store.header(h) }
        val good = { id: String -> r.ledger.heldProof(id) }
        assertNotNull(PaymentBeef.build(tx, good, header))
        // an unproven coin: no proof is held for it
        assertNull(PaymentBeef.build(tx, { null }, header))
        assertNull(PaymentBeef.build(tx, { id -> if (id == parent) null else good(id) }, header))
        // a header that is not the one the proof folds to, or none held at that height
        val other = r.chain.store.header(held.height - 1)
        assertNull(PaymentBeef.build(tx, good) { other })
        assertNull(PaymentBeef.build(tx, good) { null })
        // a proof of another transaction
        val another = r.ledger.heldProof(fundTxids.first { it != parent })!!
        assertNull(PaymentBeef.build(tx, { WatchOnlyScan.HeldProof(held.tx, another.proof, held.height) }, header))
        // a transaction that is not the one the proof is for
        assertNull(PaymentBeef.build(tx, { WatchOnlyScan.HeldProof(another.tx, held.proof, held.height) }, header))
    }

    @Test
    fun `a wallet that holds no proofs yet sends the raw transaction only`() = rig { r, host ->
        host.outputs = split(s1)
        // the state is read from the file: coins proven, but no scan has run in this ledger, so no proof is held
        val fresh = r.lr.ledger()
        assertNull(fresh.heldProof(r.ledger.snapshot().state.coins.first().txid))
        val spender = WalletSpender({ r.info }, { fresh }, { r.lr.xpub }, r.accounts, { tx, coins -> r.broadcaster.send(tx, coins) },
            r.seals, Address.P2PKH_TESTNET, r.secrets, SecondOperatorCheck, { r.lr.now }, host)
        val quote = assertIs<Prepared.Ready>(spender.preparePayMail("w1", handle, 100_000, false)).quote
        val sent = assertIs<SendResult.Sent>(spender.send("w1", quote, PIN, ""))
        assertTrue(sent.hostConfirmed)
        assertNull(host.got.single().beefHex)
        assertEquals(r.rig.count(ChainRig.BROADCAST), 2)
    }

    @Test
    fun `a host that takes only a BEEF is told only when every parent can be proven, else the review says it is not told`() = rig { r, host ->
        host.outputs = split(s1)
        host.beefOnly = true
        assertFalse(ready(r).hostNotTold, "proofs are held")
        val fresh = r.lr.ledger()
        val spender = WalletSpender({ r.info }, { fresh }, { r.lr.xpub }, r.accounts, { tx, coins -> r.broadcaster.send(tx, coins) },
            r.seals, Address.P2PKH_TESTNET, r.secrets, SecondOperatorCheck, { r.lr.now }, host)
        val quote = assertIs<Prepared.Ready>(spender.preparePayMail("w1", handle, 100_000, false)).quote
        assertTrue(quote.hostNotTold, "no proof is held, so no BEEF can be built and the host would be handed nothing")
    }

    @Test
    fun `an output that is not an address is shown as such, with no seal, and still signed exactly`() = rig { r, host ->
        host.outputs = { sats -> listOf(HostOutput(opReturn, 20_000), HostOutput(s1, sats - 20_000)) }
        val quote = ready(r)
        assertTrue(quote.hasScriptOutputs)
        val script = quote.outputs[0]
        assertFalse(script.isAddress)
        assertEquals("", script.address)
        assertNull(script.seal)
        assertEquals(Hex.encode(opReturn), script.scriptHex)
        assertTrue(quote.outputs[1].isAddress)
        assertEquals(r.seals.address(addr1), quote.outputs[1].seal)
        assertIs<SendResult.Sent>(r.spender.send("w1", quote, PIN, ""))
        val tx = r.sentTxs.single()
        assertContentEquals(opReturn, tx.outputs[0].script)
        assertEquals(20_000L, tx.outputs[0].value)
        assertContentEquals(s1, tx.outputs[1].script)
    }

    @Test
    fun `the fee follows the real size of the host's outputs`() = rig { r, host ->
        host.outputs = { sats -> listOf(HostOutput(opReturn + ByteArray(300), 20_000), HostOutput(s1, sats - 20_000)) }
        val big = ready(r)
        host.outputs = split(s1, s2)
        val plain = ready(r)
        assertTrue(big.fee > plain.fee, "${big.fee} vs ${plain.fee}")
        host.outputs = { sats -> listOf(HostOutput(opReturn + ByteArray(300), 20_000), HostOutput(s1, sats - 20_000)) }
        val quote = ready(r)
        assertIs<SendResult.Sent>(r.spender.send("w1", quote, PIN, ""))
        val size = r.sentTxs.single().serialize().size
        val wanted = (size * TxBuilder.DEFAULT_FEE_PER_KB + 999) / 1000
        assertTrue(quote.fee in wanted..wanted + 80, "fee ${quote.fee} for a transaction of $size bytes")
    }

    @Test
    fun `an offer that breaks the rules is refused here too, whoever made it, and nothing is held`() = rig { r, host ->
        val lies = mapOf(
            PayMailProblem.WRONG_SUM to { sats: Long -> listOf(HostOutput(s1, sats + 1)) },
            PayMailProblem.DUST_OUTPUT to { sats: Long -> listOf(HostOutput(s1, 545), HostOutput(s2, sats - 545)) },
            PayMailProblem.TOO_MANY_OUTPUTS to { sats: Long -> (1..11).map { HostOutput(s1, sats / 11) } + HostOutput(s2, sats - sats / 11 * 11) },
            PayMailProblem.BAD_ANSWER to { _: Long -> emptyList() },
        )
        for ((problem, outputs) in lies) {
            host.outputs = outputs
            assertEquals(Prepared.PayMailRefused(problem), r.spender.preparePayMail("w1", handle, 100_000, false), problem.name)
            assertTrue(r.ledger.pending().isEmpty())
        }
        assertTrue("check" !in r.events, "no coin check, no unlock: nothing was offered for signing")
        assertEquals(0, r.sentTxs.size)
    }

    @Test
    fun `a payment the proven balance cannot make is not asked of the host, and a bad name is not either`() = rig { r, host ->
        host.outputs = split(s1)
        val spendable = r.spender.maxSendable("w1")
        assertIs<Prepared.Insufficient>(r.spender.preparePayMail("w1", handle, 2_000_000, false))
        assertIs<Prepared.Insufficient>(r.spender.preparePayMail("w1", handle, spendable + 1_000, false))
        assertEquals(Prepared.Dust(546), r.spender.preparePayMail("w1", handle, 545, false))
        assertEquals(Prepared.PayMailRefused(PayMailProblem.BAD_NAME), r.spender.preparePayMail("w1", "not a name", 10_000, false))
        assertEquals(Prepared.PayMailRefused(PayMailProblem.BAD_NAME), r.spender.preparePayMail("w1", "a@localhost", 10_000, false))
        assertTrue("offer" !in r.events, "the host was not asked: ${r.events}")
    }

    @Test
    fun `the held payment records where its change sits, after one host output or after two`() {
        for ((outs, vout) in listOf(listOf(s1) to 1, listOf(s1, s2) to 2)) rig { r, host ->
            host.outputs = split(*outs.toTypedArray())
            host.answer = { HostAnswer.Rejected("no") }
            assertIs<SendResult.HostRejected>(r.spender.send("w1", ready(r), PIN, ""))
            assertEquals(vout, r.ledger.pending().single().changeVout)
            val tx = Tx.parseExact(Hex.decode(host.got.single().rawHex))
            assertContentEquals(r.lr.script(1, 0), tx.outputs[vout].script)
        }
    }

    @Test
    fun `a host that refuses plainly stops the broadcast, but its coins stay held because it saw the signed bytes`() = rig { r, host ->
        host.outputs = split(s1)
        host.answer = { HostAnswer.Rejected("no such reference") }
        val before = r.spender.maxSendable("w1")
        val quote = ready(r)
        val result = assertIs<SendResult.HostRejected>(r.spender.send("w1", quote, PIN, ""))
        assertEquals("no such reference", result.reason)
        assertEquals(listOf("offer", "check", "unlock", "host"), r.events)
        assertEquals(0, r.rig.count(ChainRig.BROADCAST))
        assertTrue(r.sentTxs.isEmpty())
        assertTrue(r.ledger.pending().single().mayHaveGoneOut, "the coins stay held")
        assertEquals(1L, r.ledger.changeIndex())
        assertTrue(r.spender.maxSendable("w1") < before, "held coins are not spendable")
    }

    @Test
    fun `a second send right after a host rejection cannot reuse the held coins, and a pass that reports the payment settles them`() = rig { r, host ->
        host.outputs = split(s1)
        host.answer = { HostAnswer.Rejected("no such reference") }
        assertIs<SendResult.HostRejected>(r.spender.send("w1", ready(r, 1_200_000), PIN, ""))
        val signed = Tx.parseExact(Hex.decode(host.got.single().rawHex))
        assertEquals(2, r.ledger.pending().single().spent.size, "both funded coins are held")
        host.answer = { HostAnswer.Accepted() }
        assertIs<Prepared.Insufficient>(r.spender.preparePayMail("w1", handle, 1_000, false))
        assertEquals(1, host.got.size, "nothing more was handed to the host")
        r.lr.now += PendingSpend.MAX_AGE_MS * 3
        r.ledger.refresh()
        assertTrue(r.ledger.pending().single().mayHaveGoneOut, "age does not release it")
        r.rig.add(signed)
        r.ledger.refresh()
        assertTrue(r.ledger.pending().single().mayHaveGoneOut, "an unmined listing does not settle the hold")
        r.chain.mine(listOf(signed))
        r.ledger.refresh()
        assertTrue(r.ledger.pending().isEmpty(), "a pass that proves it settles the hold")
    }

    @Test
    fun `a host answer that is lost does not stop the wallet's own broadcast, and the payment says so`() {
        for ((label, lost) in listOf("the request reached it" to HostAnswer.Lost(true), "it was never reached" to HostAnswer.Lost(false))) {
            rig { r, host ->
                host.outputs = split(s1)
                host.answer = { lost }
                val sent = assertIs<SendResult.Sent>(r.spender.send("w1", ready(r), PIN, ""), label)
                assertFalse(sent.hostConfirmed, label)
                assertTrue(sent.judged, label)
                assertEquals(listOf("offer", "check", "unlock", "host", "broadcast"), r.events, label)
                assertEquals(2, r.rig.count(ChainRig.BROADCAST), label)
            }
        }
        // a host that throws is a lost answer, never a crash
        rig { r, host ->
            host.outputs = split(s1)
            host.answer = { throw java.io.IOException("boom") }
            assertFalse(assertIs<SendResult.Sent>(r.spender.send("w1", ready(r), PIN, "")).hostConfirmed)
        }
    }

    @Test
    fun `when the wallet cannot broadcast, a host that may hold the transaction makes it may-have-gone-out, and a host that never had it does not`() {
        val cases = listOf(
            Triple("accepted", HostAnswer.Accepted(), true),
            Triple("lost, reached", HostAnswer.Lost(true), true),
            Triple("lost, not reached", HostAnswer.Lost(false), false),
        )
        for ((label, answer, may) in cases) {
            rig { r, host ->
                host.outputs = split(s1)
                host.answer = { r.rig.net.down = true; answer }
                val quote = ready(r)
                val result = r.spender.send("w1", quote, PIN, "")
                if (may) {
                    assertIs<SendResult.MayHaveGoneOut>(result, label)
                    assertEquals(1, r.ledger.pending().size, "$label: the coins count as spent until a pass settles it")
                } else {
                    assertIs<SendResult.NotSent>(result, label)
                    assertTrue(r.ledger.pending().isEmpty(), label)
                }
            }
        }
    }

    @Test
    fun `a host that may hold the transaction and then a refusal by the wallet's own broadcast is may-have-gone-out, never freed`() {
        val cases = listOf(
            Triple("accepted", HostAnswer.Accepted(), true),
            Triple("lost, reached", HostAnswer.Lost(true), true),
            Triple("lost, not reached", HostAnswer.Lost(false), false),
        )
        for ((label, answer, may) in cases) {
            rig { r, host ->
                host.outputs = split(s1)
                host.answer = { answer }
                r.rig.lie = { m, _, _ -> if (m == ChainRig.BROADCAST) Reply.Error(1, "bad-txns-inputs-missingorspent") else null }
                val result = r.spender.send("w1", ready(r), PIN, "")
                if (may) {
                    assertIs<SendResult.MayHaveGoneOut>(result, label)
                    val held = r.ledger.pending().single()
                    assertTrue(held.mayHaveGoneOut, "$label: the coins stay held")
                } else {
                    assertIs<SendResult.Rejected>(result, label)
                    assertTrue(r.ledger.pending().single().mayHaveGoneOut, "$label: the refusing operator saw the bytes, so the coins stay held")
                }
            }
        }
    }

    @Test
    fun `the phone's own check of the signed bytes comes before the host sees anything`() = rig { r, host ->
        host.outputs = split(s1)
        val quote = ready(r)
        r.builder = { a, f ->
            val good = WalletSpender.signFrozen(a, f)
            val wrong = Bip32.fromSeed(ByteArray(32) { 6 })
            val unsigned = TxBuilder.buildUnsigned(f.coins.map { it.utxo }, good.signedTx.outputs.map { TxBuilder.Output(it.script, it.value) })
            val signed = TxBuilder.signP2pkh(unsigned, f.coins.map { it.utxo }, f.coins.map { wrong })
            SpendBuilder.Plan(signed, good.coins, good.feeSats, good.changeSats, good.inputCount)
        }
        assertEquals(SendResult.Refused, r.spender.send("w1", quote, PIN, ""))
        assertTrue("host" !in r.events && "broadcast" !in r.events, r.events.toString())
        assertTrue(host.got.isEmpty())
        assertTrue(r.ledger.pending().isEmpty())
    }

    @Test
    fun `a signed transaction that differs from the reviewed host outputs is refused before the host or the network see it`() {
        val tampers = mapOf<String, (SendFlowRig) -> (Bip32, io.github.rexstarbsv.simplysats.core.send.Frozen) -> SpendBuilder.Plan>(
            "an output left out" to { _ -> { a, f -> SpendBuilder.buildSignedFromPayments(a, f.coins, f.payments.take(1), f.changeIndex, dustThresholdSats = 545) } },
            "an output added" to { _ -> { a, f -> SpendBuilder.buildSignedFromPayments(a, f.coins, f.payments + TxBuilder.Output(s1, 1_000), f.changeIndex, dustThresholdSats = 545) } },
            "the outputs in another order" to { _ -> { a, f -> SpendBuilder.buildSignedFromPayments(a, f.coins, f.payments.reversed(), f.changeIndex, dustThresholdSats = 545) } },
            "a host output moved to another amount" to { _ -> { a, f ->
                SpendBuilder.buildSignedFromPayments(a, f.coins, listOf(f.payments[0].copy(valueSats = f.payments[0].valueSats + 1), f.payments[1].copy(valueSats = f.payments[1].valueSats - 1)), f.changeIndex, dustThresholdSats = 545)
            } },
            "a host output to another script" to { _ -> { a, f -> SpendBuilder.buildSignedFromPayments(a, f.coins, listOf(f.payments[0], f.payments[1].copy(scriptPubKey = opReturn)), f.changeIndex, dustThresholdSats = 545) } },
            "the change to another key" to { _ -> { a, f -> SpendBuilder.buildSignedFromPayments(a, f.coins, f.payments, f.changeIndex + 1, dustThresholdSats = 545) } },
        )
        for ((name, tamper) in tampers) {
            rig { r, host ->
                host.outputs = split(s1, s2)
                val quote = ready(r)
                r.builder = tamper(r)
                assertEquals(SendResult.Refused, r.spender.send("w1", quote, PIN, ""), name)
                assertTrue(host.got.isEmpty(), "$name: the host was not handed it")
                assertEquals(0, r.rig.count(ChainRig.BROADCAST), name)
                assertTrue(r.ledger.pending().isEmpty(), name)
            }
        }
    }

    @Test
    fun `a coin a second operator does not confirm stops a PayMail payment before signing, and the host is never handed anything`() {
        SendFlowRig().use { r ->
            val host = FakeHost(r.events)
            r.payMail = host
            host.outputs = split(s1)
            r.fund(0, 1_000_000)
            val second = r.secondHost(r.ledger.address(0, 0))
            r.rig.lie = { m, _, h -> if (m == ChainRig.UNSPENT && h == second) Reply.Result("[]") else null }
            assertEquals(Prepared.CoinSpent, r.spender.preparePayMail("w1", handle, 100_000, false))
            assertEquals(listOf("offer", "check"), r.events)
            // nothing is offered for signing
            val made = Quote(listOf(QuoteOutput(addr1, 100_000, r.seals.address(addr1))), 100, null, 0, handle)
            assertEquals(SendResult.Stale, r.spender.send("w1", made, PIN, ""))
            assertTrue("unlock" !in r.events && host.got.isEmpty() && r.sentTxs.isEmpty())
        }
    }

    @Test
    fun `direct is the caller's choice for the payment and nothing else decides it`() = rig { r, host ->
        host.outputs = split(s1)
        ready(r)
        assertEquals(false, host.direct)
        assertIs<Prepared.Ready>(r.spender.preparePayMail("w1", handle, 100_000, true))
        assertEquals(true, host.direct)
        assertIs<Prepared.Ready>(r.spender.preparePayMail("w1", handle, 100_000, false))
        assertEquals(false, host.direct)
    }
}
