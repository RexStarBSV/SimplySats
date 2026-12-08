// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.bridge.BridgeBroadcast
import io.github.rexstarbsv.simplysats.core.bridge.BroadcastExtra
import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.model.Quote
import io.github.rexstarbsv.simplysats.core.paymail.HostAnswer
import io.github.rexstarbsv.simplysats.core.paymail.HostOutput
import io.github.rexstarbsv.simplysats.core.send.WalletSpender
import io.github.rexstarbsv.simplysats.core.signer.Collected
import io.github.rexstarbsv.simplysats.core.signer.FrameCollector
import io.github.rexstarbsv.simplysats.core.signer.SignerEnrolment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Level 3 on the one shared spending path (level 3 together with the spending fixes, the network modes and the
 * network extras): the same out path as levels 1 and 2 (host, wallet broadcast, relay bridge, every may-have-gone-out
 * rule), the in-flight marking, the stale second-operator re-ask and the flagged pending spend.
 */
class SignerMergeTest {
    private val enrol = SignerEnrolment("02" + "11".repeat(32), "std-test", "03" + "22".repeat(32), "W", "Phone")

    private fun rig(block: (SendFlowRig, OfflineSigner) -> Unit) = SendFlowRig(signer = enrol).use { r -> block(r, OfflineSigner(r.lr.account)) }

    private fun answerFor(r: SendFlowRig, q: Quote, signer: OfflineSigner): ByteArray {
        val c = FrameCollector()
        var out: ByteArray? = null
        for (f in r.spender.requestFrames(q)) (c.add(f) as? Collected.Complete)?.let { out = it.payload }
        return signer.respond(String(assertNotNull(out)))
    }

    private val s1 = TxBuilder.p2pkhScript(Bip32.fromSeed(ByteArray(32) { 9 }).pubKey)

    private fun hostRig(r: SendFlowRig): Pair<FakeHost, Quote> {
        val host = FakeHost(r.events)
        r.payMail = host
        r.fund(0, 1_000_000)
        host.outputs = { sats -> listOf(HostOutput(s1, sats)) }
        val q = assertIs<Prepared.Ready>(r.spender.preparePayMail("w1", "alice@host.example", 100_000, false)).quote
        return host to q
    }

    // ---- one out path ----------------------------------------------------------------------------------------------

    @Test
    fun `a level 3 send with a host and a relay bridge leaves through the shared path - check, host, the wallet's broadcast, the bridge`() = rig { r, signer ->
        val (host, quote) = hostRig(r)
        val asked = ArrayList<String>()
        r.broadcaster.extra = BroadcastExtra { raw, id -> r.events += "bridge"; asked += id; BridgeBroadcast.Accepted(3) }
        val sent = assertIs<SendResult.Sent>(r.spender.acceptResponse("w1", quote, answerFor(r, quote, signer)))
        assertEquals(BridgeBroadcast.Accepted(3), sent.bridge, "the done screen's bridge line is the same at level 3")
        assertTrue(sent.hostConfirmed)
        assertEquals(listOf("offer", "check", "host", "broadcast"), r.events.filter { it != "bridge" }, "no unlock, host before the wallet's broadcast")
        assertEquals(listOf(sent.txid), asked, "the bridge was handed the same transaction")
        assertEquals(r.sentTxs.single().toHex(), host.got.single().rawHex)
        assertEquals(2, r.rig.count(ChainRig.BROADCAST), "both operators were still sent it")
    }

    @Test
    fun `at level 3 a host that named our txid with operators that only knew it is Sent, and one that named another id is held`() {
        for ((names, sent) in listOf(FakeHost.Names.OURS to true, FakeHost.Names.OTHER to false)) {
            rig { r, signer ->
                val (host, quote) = hostRig(r)
                host.names = names
                r.rig.lie = { m, _, _ -> if (m == ChainRig.BROADCAST) Reply.Error(1, "txn-already-known") else null }
                val result = r.spender.acceptResponse("w1", quote, answerFor(r, quote, signer))
                if (sent) assertIs<SendResult.Sent>(result) else assertIs<SendResult.MayHaveGoneOut>(result)
                assertEquals(!sent, r.ledger.pending().single().mayHaveGoneOut)
            }
        }
    }

    @Test
    fun `at level 3 a host that took it and then a refusal by the wallet's own broadcast is may-have-gone-out, the coins stay held, never aged out`() = rig { r, signer ->
        val (_, quote) = hostRig(r)
        r.rig.lie = { m, _, _ -> if (m == ChainRig.BROADCAST) Reply.Error(1, "bad-txns-inputs-missingorspent") else null }
        assertIs<SendResult.MayHaveGoneOut>(r.spender.acceptResponse("w1", quote, answerFor(r, quote, signer)))
        assertTrue(r.ledger.pending().single().mayHaveGoneOut)
        // the one-day rule never drops a flagged spend
        r.lr.now += 3 * 24 * 3_600_000L
        r.ledger.refresh()
        assertTrue(r.ledger.pending().single().mayHaveGoneOut, "still held until a pass sees it or the user releases it")
    }

    @Test
    fun `at level 3 a refusal with no host is Rejected and holds the coins, and a bridge that took it after the operators refused is may-have-gone-out`() {
        rig { r, signer ->
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            r.rig.lie = { m, _, _ -> if (m == ChainRig.BROADCAST) Reply.Error(1, "bad-txns-inputs-missingorspent") else null }
            assertIs<SendResult.Rejected>(r.spender.acceptResponse("w1", quote, answerFor(r, quote, signer)))
            assertTrue(r.ledger.pending().single().mayHaveGoneOut)
        }
        rig { r, signer ->
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            r.rig.lie = { m, _, _ -> if (m == ChainRig.BROADCAST) Reply.Error(1, "bad-txns-inputs-missingorspent") else null }
            r.broadcaster.extra = BroadcastExtra { _, _ -> BridgeBroadcast.Accepted(1) }
            assertIs<SendResult.MayHaveGoneOut>(r.spender.acceptResponse("w1", quote, answerFor(r, quote, signer)))
            assertTrue(r.ledger.pending().single().mayHaveGoneOut)
        }
    }

    @Test
    fun `a host that refuses a level 3 payment stops it all, as at levels 1 and 2`() = rig { r, signer ->
        val (host, quote) = hostRig(r)
        host.answer = { HostAnswer.Rejected("no") }
        assertIs<SendResult.HostRejected>(r.spender.acceptResponse("w1", quote, answerFor(r, quote, signer)))
        assertEquals(0, r.rig.count(ChainRig.BROADCAST))
        assertTrue(r.ledger.pending().single().mayHaveGoneOut, "the host saw the bytes: the coins stay held")
    }

    // ---- in flight, the stale re-ask --------------------------------------------------------------------------------

    @Test
    fun `a discard while a level 3 answer is being checked and sent is ignored, and the payment goes out held`() = rig { r, signer ->
        r.fund(0, 1_000_000)
        val quote = r.ready(100_000)
        val answer = answerFor(r, quote, signer)
        r.broadcaster.extra = BroadcastExtra { _, _ -> r.spender.discard("w1"); null }
        assertIs<SendResult.Sent>(r.spender.acceptResponse("w1", quote, answer))
        assertEquals(1, r.ledger.pending().size, "the reservation was not released under the broadcast")
    }

    @Test
    fun `a discard during the second-operator re-ask of a level 3 answer is ignored too`() = rig { r, signer ->
        r.fund(0, 1_000_000)
        val quote = r.ready(100_000)
        val answer = answerFor(r, quote, signer)
        r.lr.now += WalletSpender.MAX_REVIEW_MS + 1
        r.onCheck = { r.onCheck = {}; r.spender.discard("w1") }
        assertIs<SendResult.Sent>(r.spender.acceptResponse("w1", quote, answer))
        assertEquals(listOf("check", "check", "broadcast"), r.events)
        assertEquals(1, r.ledger.pending().size)
    }

    @Test
    fun `a level 3 review whose second-operator answer is over 5 minutes old is checked again before anything is set aside or sent`() = rig { r, signer ->
        r.fund(0, 1_000_000)
        val quote = r.ready(100_000)
        val answer = answerFor(r, quote, signer)
        r.lr.now += WalletSpender.MAX_REVIEW_MS + 1
        assertIs<SendResult.Sent>(r.spender.acceptResponse("w1", quote, answer))
        assertEquals(listOf("check", "check", "broadcast"), r.events, "asked again first")
    }

    @Test
    fun `a fresh level 3 review is not asked again`() = rig { r, signer ->
        r.fund(0, 1_000_000)
        val quote = r.ready(100_000)
        val answer = answerFor(r, quote, signer)
        r.lr.now += WalletSpender.MAX_REVIEW_MS - 1
        assertIs<SendResult.Sent>(r.spender.acceptResponse("w1", quote, answer))
        assertEquals(listOf("check", "broadcast"), r.events)
    }

    @Test
    fun `an old level 3 review that the second operator now says is spent is refused, nothing is sent, and the review is gone`() = rig { r, signer ->
        r.fund(0, 1_000_000)
        val quote = r.ready(100_000)
        val answer = answerFor(r, quote, signer)
        val second = r.secondHost(r.ledger.address(0, 0))
        r.lr.now += WalletSpender.MAX_REVIEW_MS + 1
        r.rig.lie = { m, _, h -> if (m == ChainRig.UNSPENT && h == second) Reply.Result("[]") else null }
        assertEquals(SendResult.Refused, r.spender.acceptResponse("w1", quote, answer))
        assertTrue(r.sentTxs.isEmpty())
        assertTrue(r.ledger.pending().isEmpty())
        assertEquals(SendResult.Stale, r.spender.acceptResponse("w1", quote, answer), "a new review is needed")
    }

    @Test
    fun `an old level 3 review that cannot be checked is not sent, and the same answer may be tried again`() = rig { r, signer ->
        r.fund(0, 1_000_000)
        val quote = r.ready(100_000)
        val answer = answerFor(r, quote, signer)
        r.lr.now += WalletSpender.MAX_REVIEW_MS + 1
        r.rig.lie = { m, _, _ -> if (m == ChainRig.UNSPENT) Reply.Error(1, "busy") else null }
        assertIs<SendResult.NotSent>(r.spender.acceptResponse("w1", quote, answer))
        assertTrue(r.sentTxs.isEmpty())
        assertTrue(r.ledger.pending().isEmpty())
        r.rig.lie = { _, _, _ -> null }
        assertIs<SendResult.Sent>(r.spender.acceptResponse("w1", quote, answer))
    }

    // ---- the minimum of sources, at level 3 ---------------------------------------------------------------------------

    @Test
    fun `at minimum 1 with no second source a level 3 spend needs the per-spend tick, and goes out with it`() =
        SendFlowRig(operators = 1, minSources = { 1 }, signer = enrol).use { r ->
            val signer = OfflineSigner(r.lr.account)
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            assertTrue(quote.oneSourceOnly)
            val answer = answerFor(r, quote, signer)
            assertEquals(SendResult.OneSourceNotTicked, r.spender.acceptResponse("w1", quote, answer))
            assertTrue(r.sentTxs.isEmpty())
            assertEquals(0, r.rig.count(ChainRig.BROADCAST))
            assertTrue(r.ledger.pending().isEmpty(), "nothing was set aside")
            val sent = assertIs<SendResult.Sent>(r.spender.acceptResponse("w1", quote.copy(oneSourceTicked = true), answer))
            assertEquals(1, r.rig.count(ChainRig.BROADCAST))
            assertNotNull(sent.txid)
            Unit
        }

    @Test
    fun `a level 3 re-ask that finds no second source at minimum 1 needs the tick, and at 2 it is refused as before`() {
        for (min in listOf(1, 2)) {
            SendFlowRig(operators = 2, minSources = { min }, signer = enrol).use { r ->
                val signer = OfflineSigner(r.lr.account)
                r.fund(0, 1_000_000)
                val quote = r.ready(100_000)
                assertTrue(!quote.oneSourceOnly, "a second source answered at the review")
                val answer = answerFor(r, quote, signer)
                val second = r.secondHost(r.ledger.address(0, 0))
                r.lr.now += WalletSpender.MAX_REVIEW_MS + 1
                r.rig.lie = { m, _, h -> if (m == ChainRig.UNSPENT && h == second) Reply.Disconnect else null }
                if (min == 2) {
                    assertIs<SendResult.NotSent>(r.spender.acceptResponse("w1", quote, answer))
                    assertTrue(r.sentTxs.isEmpty())
                } else {
                    // at 1 the next ranked source is asked first; none is left, so only the tick lets it go
                    assertIs<SendResult.NotSent>(r.spender.acceptResponse("w1", quote, answer))
                    assertTrue(r.sentTxs.isEmpty())
                    assertIs<SendResult.Sent>(r.spender.acceptResponse("w1", quote.copy(oneSourceTicked = true), answer))
                }
            }
        }
    }
}
