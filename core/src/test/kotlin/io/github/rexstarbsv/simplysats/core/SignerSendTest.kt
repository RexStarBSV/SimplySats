// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.model.Quote
import io.github.rexstarbsv.simplysats.core.model.SkipReason
import io.github.rexstarbsv.simplysats.core.paymail.HostOutput
import io.github.rexstarbsv.simplysats.core.send.WalletSpender
import io.github.rexstarbsv.simplysats.core.signer.AnimatedQr
import io.github.rexstarbsv.simplysats.core.signer.Collected
import io.github.rexstarbsv.simplysats.core.signer.FrameCollector
import io.github.rexstarbsv.simplysats.core.signer.SignerEnrolment
import io.github.rexstarbsv.simplysats.core.signer.SignerProblem
import io.github.rexstarbsv.simplysats.core.signer.SignerWire
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A stand-in for the compatible offline signer: reads a request and signs it with the account it holds. [edit] and the overrides make it lie. */
internal class OfflineSigner(val account: Bip32) {
    @Suppress("UNCHECKED_CAST")
    fun respond(
        requestText: String,
        txOverride: Tx? = null,
        keyFor: (Long, Long) -> Bip32 = { chain, index -> Keygen.signingKey(account, chain, index) },
        signerPub: ByteArray = account.pubKey,
        edit: (MutableList<MutableMap<String, Any?>>) -> Unit = {},
    ): ByteArray {
        val r = JsonReader.parseObject(requestText)
        val tx = txOverride ?: txFromHex(r["tx"] as String)
        val sigs = (r["inputs"] as List<Map<String, Any?>>).map { input ->
            val d = input["derivation"] as List<Long>
            val index = (input["index"] as Long).toInt()
            val hash = Bip143.sighash(tx, index, input["value"] as Long, Hex.decode(input["script_code"] as String))
            val signing = keyFor(d[0], d[1])
            val honest = Keygen.signingKey(account, d[0], d[1])
            val m: MutableMap<String, Any?> = linkedMapOf("index" to index.toLong(), "signature" to Hex.encode(TxBuilder.signHash(hash, signing)), "pubkey" to Hex.encode(honest.pubKey))
            m
        }.toMutableList()
        edit(sigs)
        return SignerWire.canonical(
            mapOf("v" to 1L, "type" to "cold-signer-response", "profile_id" to r["profile_id"], "signer_pubkey" to Hex.encode(signerPub), "signatures" to sigs),
        ).toByteArray()
    }
}

/**
 * Sending from a level 3 wallet over the fakes: the request built from the frozen plan, every refusal of an
 * answer that does not match it, the size limit of a parent, the final check, the broadcast and PayMail through the shared path.
 */
class SignerSendTest {
    private val enrol = SignerEnrolment("02" + "11".repeat(32), "std-test", "03" + "22".repeat(32), "W", "Phone")

    private fun rig(block: (SendFlowRig, OfflineSigner) -> Unit) = SendFlowRig(signer = enrol).use { r -> block(r, OfflineSigner(r.lr.account)) }

    private fun frames(r: SendFlowRig, q: Quote) = r.spender.requestFrames(q)

    private fun requestOf(r: SendFlowRig, q: Quote): String {
        val c = FrameCollector()
        var out: ByteArray? = null
        for (f in frames(r, q)) (c.add(f) as? Collected.Complete)?.let { out = it.payload }
        return String(assertNotNull(out))
    }

    private fun txid(raw: ByteArray) = Tx.parseExact(raw).txidHex()

    @Suppress("UNCHECKED_CAST")
    @Test
    fun `the request lists every input, only the spent parents, claims the change, and the whole answer goes out`() = rig { r, signer ->
        val coin0 = r.fund(0, 1_000_000)
        r.fund(1, 500_000)
        r.fund(2, 300_000)
        val quote = r.ready(1_200_000)
        assertEquals(listOf("check"), r.events, "the second operator is asked before the request is offered")
        val text = requestOf(r, quote)
        val req = JsonReader.parseObject(text)
        assertEquals(text, SignerWire.canonical(req), "canonical: sorted keys, no spaces")
        assertEquals(setOf("v", "type", "profile_id", "instance", "device", "account_label", "account_ref", "tx", "inputs", "parents", "change_outputs"), req.keys)
        assertEquals(1L, req["v"])
        assertEquals(enrol.instance, req["instance"])
        assertEquals(Hex.encode(r.lr.account.pubKey), req["device"])
        val tx = txFromHex(req["tx"] as String)
        val inputs = req["inputs"] as List<Map<String, Any?>>
        assertEquals(tx.inputs.size, inputs.size, "every input is listed")
        assertTrue(tx.inputs.all { it.script.isEmpty() })
        val spentParents = tx.inputs.map { Hex.encode(it.prevHash.reversedArray()) }.toSet()
        assertEquals(spentParents, (req["parents"] as Map<String, String>).keys, "exactly the spent parents")
        for ((id, raw) in req["parents"] as Map<String, String>) assertEquals(id, txid(Hex.decode(raw)))
        assertTrue(coin0.txidHex() in spentParents)
        val change = req["change_outputs"] as List<Map<String, Any?>>
        assertEquals(1, change.size, "the change is always claimed")
        assertEquals(listOf(1L, 0L), change.single()["derivation"])
        assertContentEquals(tx.outputs[(change.single()["index"] as Long).toInt()].script, Hex.decode(change.single()["script_code"] as String))
        for (i in inputs) {
            val d = i["derivation"] as List<Long>
            assertContentEquals(r.lr.script(d[0], d[1]), Hex.decode(i["script_code"] as String))
        }

        // the answer comes back as animated frames, scanned in any order with repeats
        val answer = signer.respond(text)
        val collector = FrameCollector()
        val got = AnimatedQr.frames(answer, 200).let { it.reversed() + it.take(1) }.map { collector.add(it) }
        val bytes = (got.filterIsInstance<Collected.Complete>().single()).payload
        assertContentEquals(answer, bytes)
        val sent = assertIs<SendResult.Sent>(r.spender.acceptResponse("w1", quote, bytes))
        assertEquals(listOf("check", "broadcast"), r.events, "no unlock: the phone never holds a key")
        val signed = r.sentTxs.single()
        assertEquals(sent.txid, signed.txidHex())
        assertEquals(quote.outputs.map { it.sats } + quote.change!!.sats, signed.outputs.map { it.value })
        assertContentEquals(Address.scriptForP2pkhAddress(r.outside, Address.P2PKH_TESTNET), signed.outputs[0].script)
        assertContentEquals(r.lr.script(1, 0), signed.outputs[1].script)
        assertEquals(2, r.rig.count(ChainRig.BROADCAST))
        // a used review cannot be answered twice
        assertEquals(SendResult.Stale, r.spender.acceptResponse("w1", quote, bytes))
        // and the coins are held until a pass reports the payment
        assertIs<Prepared.Insufficient>(r.prepare(600_000))
    }

    private fun refused(r: SendFlowRig, q: Quote, answer: ByteArray, problem: SignerProblem) {
        val before = r.rig.count(ChainRig.BROADCAST)
        val got = assertIs<SendResult.BadAnswer>(r.spender.acceptResponse("w1", q, answer))
        assertEquals(problem, got.problem)
        assertEquals(before, r.rig.count(ChainRig.BROADCAST), "nothing is sent")
        assertTrue(r.sentTxs.isEmpty())
        assertTrue(r.ledger.pending().isEmpty(), "nothing is kept: the coins are not set aside")
        assertEquals(0L, r.ledger.changeIndex())
    }

    @Test
    fun `an answer that does not match the frozen review is refused, nothing is kept, and the right answer still works`() = rig { r, signer ->
        r.fund(0, 1_000_000)
        r.fund(1, 1_000_000)
        val quote = r.ready(1_500_000)
        val text = requestOf(r, quote)
        val other = Keygen.account("legal winner thank year wave sausage worth useful legal winner thank yellow")
        val tx = txFromHex(JsonReader.parseObject(text)["tx"] as String)

        // a signature for the wrong input: an index no input has, a repeated index, labels swapped, a signature put in another slot
        refused(r, quote, signer.respond(text) { it[1]["index"] = 7L }, SignerProblem.SIGNATURE_INPUT)
        refused(r, quote, signer.respond(text) { it[1]["index"] = 0L }, SignerProblem.SIGNATURE_INPUT)
        refused(r, quote, signer.respond(text) { it[0]["index"] = 1L; it[1]["index"] = 0L }, SignerProblem.SIGNATURE_KEY)
        refused(r, quote, signer.respond(text) { val s0 = it[0]["signature"]; it[0]["signature"] = it[1]["signature"]; it[1]["signature"] = s0 }, SignerProblem.SIGNATURE_INVALID)
        // from the wrong key: a signer of another seed, and keys of another seed under the right names
        refused(r, quote, signer.respond(text, signerPub = other.pubKey), SignerProblem.WRONG_SIGNER)
        refused(r, quote, signer.respond(text, keyFor = { c, i -> Keygen.signingKey(other, c, i) }), SignerProblem.SIGNATURE_INVALID)
        refused(r, quote, signer.respond(text) { for (s in it) s["pubkey"] = Hex.encode(other.pubKey) }, SignerProblem.SIGNATURE_KEY)
        // over a different transaction: the signer signs another amount, and another destination
        val lesser = Tx(tx.version, tx.inputs, listOf(Tx.Output(tx.outputs[0].value - 1, tx.outputs[0].script)) + tx.outputs.drop(1), tx.locktime)
        refused(r, quote, signer.respond(text, txOverride = lesser), SignerProblem.SIGNATURE_INVALID)
        val elsewhere = Tx(tx.version, tx.inputs, listOf(Tx.Output(tx.outputs[0].value, r.lr.script(0, 9))) + tx.outputs.drop(1), tx.locktime)
        refused(r, quote, signer.respond(text, txOverride = elsewhere), SignerProblem.SIGNATURE_INVALID)
        // missing an input, an extra signature, a repeated one
        refused(r, quote, signer.respond(text) { it.removeAt(1) }, SignerProblem.SIGNATURE_COUNT)
        refused(r, quote, signer.respond(text) { it.add(LinkedHashMap(it[0]).also { m -> m["index"] = 2L }) }, SignerProblem.SIGNATURE_COUNT)
        refused(r, quote, signer.respond(text) { it.add(LinkedHashMap(it[1])) }, SignerProblem.SIGNATURE_COUNT)
        // a wrong sighash byte, a high-S or damaged signature, another profile
        refused(r, quote, signer.respond(text) { it[0]["signature"] = (it[0]["signature"] as String).dropLast(2) + "01" }, SignerProblem.SIGNATURE_INVALID)
        refused(r, quote, signer.respond(text) { it[0]["signature"] = "00" + (it[0]["signature"] as String).drop(2) }, SignerProblem.SIGNATURE_INVALID)
        refused(r, quote, String(signer.respond(text)).replace("std-profile", "std-other").toByteArray(), SignerProblem.WRONG_PROFILE)
        refused(r, quote, String(signer.respond(text)).replace("\"v\":1", "\"v\":2").toByteArray(), SignerProblem.WRONG_VERSION)
        refused(r, quote, "[]".toByteArray(), SignerProblem.NOT_JSON)
        refused(r, quote, String(signer.respond(text)).replace("}", ",\"x\":1}").toByteArray(), SignerProblem.BAD_MEMBERS)

        // the review still stands: the honest answer to the same request goes out
        assertIs<SendResult.Sent>(r.spender.acceptResponse("w1", quote, signer.respond(text)))
        assertEquals(1, r.sentTxs.size)
    }

    @Test
    fun `an answer of another payment, an old review, another quote and the PIN path are all refused`() = rig { r, signer ->
        r.fund(0, 1_000_000)
        r.fund(1, 1_000_000)
        val q1 = r.ready(100_000)
        val t1 = requestOf(r, q1)
        val q2 = r.ready(200_000)
        val t2 = requestOf(r, q2)
        assertTrue(t1 != t2)
        // a valid answer to the first request does not fit the second review, whichever coins each chose
        val wrong = assertIs<SendResult.BadAnswer>(r.spender.acceptResponse("w1", q2, signer.respond(t1)))
        assertTrue(wrong.problem in setOf(SignerProblem.SIGNATURE_INVALID, SignerProblem.SIGNATURE_KEY, SignerProblem.SIGNATURE_COUNT))
        assertTrue(r.sentTxs.isEmpty() && r.ledger.pending().isEmpty())
        // a level 3 wallet cannot be sent with a PIN
        assertEquals(SendResult.Stale, r.spender.send("w1", q2, PIN, ""))
        // the first review was replaced by the second, so its answer is not accepted
        assertEquals(SendResult.Stale, r.spender.acceptResponse("w1", q1, signer.respond(t1)))
        val q3 = r.ready(200_000)
        val t3 = requestOf(r, q3)
        // too old
        r.lr.now += WalletSpender.SIGNER_MAX_REVIEW_MS + 1
        assertEquals(SendResult.Stale, r.spender.acceptResponse("w1", q3, signer.respond(t3)))
        assertTrue(r.spender.requestFrames(q3).isEmpty())
    }

    private fun heavy(r: SendFlowRig, tag: Int, index: Long, sats: Long, junk: Int): Tx {
        val outside = TxBuilder.p2pkhScript(Bip32.fromSeed(ByteArray(32) { 7 }).pubKey)
        val tx = payment(tag, listOf(r.lr.script(0, index) to sats) + List(junk) { outside to 1_000L })
        r.rig.add(tx)
        r.chain.mine(listOf(tx))
        r.ledger.refresh()
        return tx
    }

    @Test
    fun `a coin whose parent is over the size limit is refused for a signer spend, named, and the others are offered`() = rig { r, signer ->
        r.fund(0, 1_000_000)
        val big = heavy(r, 50_001, 1, 2_000_000, 130)
        assertTrue(big.serialize().size > WalletSpender.MAX_PARENT_BYTES)
        // the others cannot pay more than they hold, even though the big coin would
        assertIs<Prepared.Insufficient>(r.prepare(1_500_000))
        val quote = r.ready(100_000)
        val skipped = quote.skipped.single()
        assertEquals(SkipReason.PARENT_TOO_BIG, skipped.reason)
        assertEquals(big.txidHex(), skipped.txid)
        assertEquals(0, skipped.vout)
        assertEquals(2_000_000L, skipped.sats)
        assertEquals(big.serialize().size, skipped.parentBytes)
        assertEquals(1_000_000L - TxBuilder.feeFor(1, 1), r.spender.maxSendable("w1"), "only the others count")
        val req = JsonReader.parseObject(requestOf(r, quote))
        @Suppress("UNCHECKED_CAST")
        assertTrue(big.txidHex() !in (req["parents"] as Map<String, String>).keys)
        assertIs<SendResult.Sent>(r.spender.acceptResponse("w1", quote, signer.respond(requestOf(r, quote))))
        // what is left is only the coin that cannot be offered: said with the coin named
        assertEquals(big.txidHex(), assertIs<Prepared.SignerParents>(r.prepare(100_000)).skipped.single().txid)
    }

    @Test
    fun `a parent the phone does not hold is not offered either, and when nothing can be offered the coins are named`() = rig { r, _ ->
        val a = r.fund(0, 1_000_000)
        val b = r.fund(1, 500_000)
        r.parentOverride[a.txidHex()] = null
        val quote = r.ready(100_000)
        assertEquals(SkipReason.PARENT_NOT_HELD, quote.skipped.single().reason)
        assertEquals(a.txidHex(), quote.skipped.single().txid)
        r.parentOverride[b.txidHex()] = null
        val none = assertIs<Prepared.SignerParents>(r.prepare(100_000))
        assertEquals(setOf(a.txidHex(), b.txidHex()), none.skipped.map { it.txid }.toSet())
        assertTrue(none.skipped.all { it.reason == SkipReason.PARENT_NOT_HELD })
        // a parent that is not the transaction the coin came from is not held either
        r.parentOverride[a.txidHex()] = payment(70_000, listOf(r.lr.script(0, 5) to 5_000L)).serialize()
        r.parentOverride[b.txidHex()] = a.serialize()
        assertIs<Prepared.SignerParents>(r.prepare(100_000))
    }

    @Test
    fun `a request of more than 150 frames is refused whole, with nothing offered`() = rig { r, _ ->
        repeat(4) { heavy(r, 51_000 + it, it.toLong(), 100_000, 108) }
        val big = r.ledger.snapshot().state.coins.size
        assertEquals(4, big)
        val got = assertIs<Prepared.RequestTooBig>(r.prepare(350_000))
        assertTrue(got.frames > WalletSpender.MAX_REQUEST_FRAMES)
        assertEquals(150, got.limit)
        assertTrue(r.spender.requestFrames(Quote(emptyList(), 0, null)).isEmpty())
    }

    @Test
    fun `PayMail at level 3 goes through the shared path - host outputs in the review and the request, host handed it, then broadcast`() = rig { r, signer ->
        val host = FakeHost(r.events)
        r.payMail = host
        r.fund(0, 1_000_000)
        r.fund(1, 500_000)
        val s1 = TxBuilder.p2pkhScript(Bip32.fromSeed(ByteArray(32) { 9 }).pubKey)
        host.outputs = { sats -> listOf(HostOutput(s1, sats / 2), HostOutput(Hex.decode("6a0b68656c6c6f20776f726c64"), sats - sats / 2)) }
        val quote = assertIs<Prepared.Ready>(r.spender.preparePayMail("w1", "alice@host.example", 100_000, false)).quote
        assertEquals("alice@host.example", quote.payMail)
        assertTrue(quote.hasScriptOutputs)
        val text = requestOf(r, quote)
        val tx = txFromHex(JsonReader.parseObject(text)["tx"] as String)
        assertContentEquals(s1, tx.outputs[0].script)
        assertEquals(3, tx.outputs.size)
        assertIs<SendResult.Sent>(r.spender.acceptResponse("w1", quote, signer.respond(text)))
        assertEquals(listOf("offer", "check", "host", "broadcast"), r.events)
        assertEquals(r.sentTxs.single().toHex(), host.got.single().rawHex)
    }

    @Test
    fun `a wallet that only watches does not send, and a plain level 1 wallet gets no frames`() {
        SendFlowRig().use { r -> r.fund(0, 1_000_000); assertTrue(r.spender.requestFrames(r.ready(100_000)).isEmpty()) }
        SendFlowRig(signer = enrol).use { r ->
            r.fund(0, 1_000_000)
            r.info = r.info.copy(signer = false)
            assertEquals(Prepared.NotSupported, r.prepare(100_000))
        }
    }
}
