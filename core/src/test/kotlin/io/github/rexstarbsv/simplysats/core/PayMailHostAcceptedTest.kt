// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.paymail.HostOutput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A P2P PayMail host that took the payment and named the transaction's id, with every operator answering "already known" or
 * accepting, is Sent (the host put it on the network first). Any other combination keeps the held outcome.
 */
class PayMailHostAcceptedTest {
    private val addr = Address.p2pkh(Bip32.fromSeed(ByteArray(32) { 9 }).pubKey, Address.P2PKH_TESTNET)
    private val script = Address.scriptForP2pkhAddress(addr, Address.P2PKH_TESTNET)!!
    private val known = Reply.Error(1, "txn-already-known")

    private enum class Ops { ALL_KNOWN, ALL_ACCEPTED, ONE_KNOWN_ONE_ERROR, ONE_KNOWN_ONE_REJECTED, ALL_ERROR, NONE_ANSWER }

    private fun operators(ops: Ops, r: SendFlowRig) {
        val first = r.rig.operators[0].endpoints[0].host
        when (ops) {
            Ops.ALL_ACCEPTED -> {}
            Ops.ALL_KNOWN -> r.rig.lie = { m, _, _ -> if (m == ChainRig.BROADCAST) known else null }
            Ops.ONE_KNOWN_ONE_ERROR -> r.rig.lie = { m, _, h -> if (m == ChainRig.BROADCAST) (if (h == first) known else Reply.Error(99, "busy")) else null }
            Ops.ONE_KNOWN_ONE_REJECTED -> r.rig.lie = { m, _, h -> if (m == ChainRig.BROADCAST) (if (h == first) known else Reply.Error(1, "bad-txns-nonfinal")) else null }
            Ops.ALL_ERROR -> r.rig.lie = { m, _, _ -> if (m == ChainRig.BROADCAST) Reply.Error(99, "busy") else null }
            Ops.NONE_ANSWER -> r.rig.net.down = true
        }
    }

    private fun rig(block: (SendFlowRig, FakeHost) -> Unit) = SendFlowRig(operators = 2).use { r ->
        val host = FakeHost(r.events)
        r.payMail = host
        r.fund(0, 1_000_000)
        host.outputs = { sats -> listOf(HostOutput(script, sats)) }
        block(r, host)
    }

    private fun send(r: SendFlowRig, host: FakeHost, names: FakeHost.Names, ops: Ops): SendResult {
        host.names = names
        val quote = assertIs<Prepared.Ready>(r.spender.preparePayMail("w1", "alice@host.example", 100_000, false)).quote
        operators(ops, r)
        return r.spender.send("w1", quote, PIN, "")
    }

    @Test
    fun `host accepted and named our txid, every operator already knew it is Sent, not flagged, coins reserved as an unmined payment`() = rig { r, host ->
        val sent = assertIs<SendResult.Sent>(send(r, host, FakeHost.Names.OURS, Ops.ALL_KNOWN))
        assertTrue(sent.hostConfirmed)
        assertFalse(sent.judged, "no node judged it here: the host did")
        assertEquals(r.sentTxs.single().txidHex(), sent.txid)
        val held = r.ledger.pending().single()
        assertFalse(held.mayHaveGoneOut)
        assertEquals(1, r.ledger.pending().size)
        // the coins stay reserved until a pass proves it, then it settles
        assertTrue(r.prepare(1_000_000) !is Prepared.Ready)
        r.rig.lie = { _, _, _ -> null }
        val tx = r.sentTxs.single()
        r.rig.add(tx)
        r.chain.mine(listOf(tx))
        r.ledger.refresh()
        assertTrue(r.ledger.pending().isEmpty(), "a pass that proves it settles the reservation")
    }

    @Test
    fun `the four combinations of txid match and operator answers`() {
        val table = listOf(
            // names, operators, expected Sent
            Triple(FakeHost.Names.OURS, Ops.ALL_KNOWN, true),
            Triple(FakeHost.Names.OURS, Ops.ALL_ACCEPTED, true),
            Triple(FakeHost.Names.OTHER, Ops.ALL_ACCEPTED, true),
            Triple(FakeHost.Names.NOTHING, Ops.ALL_ACCEPTED, true),
            Triple(FakeHost.Names.OTHER, Ops.ALL_KNOWN, false),
            Triple(FakeHost.Names.NOTHING, Ops.ALL_KNOWN, false),
            Triple(FakeHost.Names.OURS, Ops.ONE_KNOWN_ONE_ERROR, false),
            Triple(FakeHost.Names.OURS, Ops.ONE_KNOWN_ONE_REJECTED, false),
        )
        for ((names, ops, sent) in table) {
            rig { r, host ->
                val result = send(r, host, names, ops)
                if (sent) assertIs<SendResult.Sent>(result, "$names $ops") else assertIs<SendResult.MayHaveGoneOut>(result, "$names $ops")
                assertEquals(!sent, r.ledger.pending().single().mayHaveGoneOut, "$names $ops")
            }
        }
    }

    @Test
    fun `no operator answer or only errors keep today's outcome whatever the host named`() {
        for (ops in listOf(Ops.ALL_ERROR, Ops.NONE_ANSWER)) {
            rig { r, host ->
                val result = send(r, host, FakeHost.Names.OURS, ops)
                assertTrue(result is SendResult.MayHaveGoneOut, "$ops: $result")
                assertTrue(r.ledger.pending().single().mayHaveGoneOut, "$ops")
            }
        }
    }

    @Test
    fun `a txid mismatch is never Sent when the operators only knew it, whatever else holds`() {
        for (ops in listOf(Ops.ALL_KNOWN, Ops.ONE_KNOWN_ONE_ERROR, Ops.ALL_ERROR, Ops.NONE_ANSWER)) {
            rig { r, host ->
                host.otherId = "00".repeat(32)
                val result = send(r, host, FakeHost.Names.OTHER, ops)
                assertFalse(result is SendResult.Sent, "$ops: $result")
                assertTrue(r.ledger.pending().single().mayHaveGoneOut, "$ops")
            }
        }
    }

    @Test
    fun `without a host acceptance, operators that only knew it keep the coins held, and so does the basic destination`() {
        SendFlowRig(operators = 2).use { r ->
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            r.rig.lie = { m, _, _ -> if (m == ChainRig.BROADCAST) known else null }
            assertIs<SendResult.MayHaveGoneOut>(r.spender.send("w1", quote, PIN, ""))
            assertTrue(r.ledger.pending().single().mayHaveGoneOut)
        }
        rig { r, host ->
            host.basic = true
            host.names = FakeHost.Names.OURS
            val quote = assertIs<Prepared.Ready>(r.spender.preparePayMail("w1", "alice@host.example", 100_000, false)).quote
            operators(Ops.ALL_KNOWN, r)
            assertIs<SendResult.MayHaveGoneOut>(r.spender.send("w1", quote.copy(hostNotToldTicked = true), PIN, ""))
            assertTrue(host.got.isEmpty(), "a basic host is never handed the payment")
            assertTrue(r.ledger.pending().single().mayHaveGoneOut)
        }
    }
}
