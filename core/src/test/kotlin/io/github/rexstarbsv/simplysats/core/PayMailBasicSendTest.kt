// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.paymail.HostOutput
import io.github.rexstarbsv.simplysats.core.paymail.PayMailProblem
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A payment to a PayMail host that offers only the basic destination, through the real spender: the review is the
 * ordinary one plus the "host not told" mark, the tick is required, what is signed is what was reviewed, and the host is
 * never handed the transaction.
 */
class PayMailBasicSendTest {
    private val handle = "alice@basic.example"
    private val addr = Address.p2pkh(Bip32.fromSeed(ByteArray(32) { 9 }).pubKey, Address.P2PKH_TESTNET)
    private val script = Address.scriptForP2pkhAddress(addr, Address.P2PKH_TESTNET)!!

    private fun rig(block: (SendFlowRig, FakeHost) -> Unit) = SendFlowRig().use { r ->
        val host = FakeHost(r.events)
        host.basic = true
        host.outputs = { sats -> listOf(HostOutput(script, sats)) }
        r.payMail = host
        r.fund(0, 1_000_000)
        r.fund(1, 500_000)
        block(r, host)
    }

    private fun ready(r: SendFlowRig, sats: Long = 100_000) = assertIs<Prepared.Ready>(r.spender.preparePayMail("w1", handle, sats, false)).quote

    @Test
    fun `the review shows the address with its seal and is marked as a payment the host is not told of`() = rig { r, _ ->
        val quote = ready(r)
        assertTrue(quote.hostNotTold)
        assertFalse(quote.hostNotToldTicked)
        assertEquals(handle, quote.payMail)
        val out = quote.outputs.single()
        assertEquals(addr, out.address)
        assertEquals(r.seals.address(addr), out.seal)
        assertEquals(100_000L, out.sats)
        assertFalse(quote.hasScriptOutputs)
    }

    @Test
    fun `a payment to a host that is told of it carries no such mark`() = SendFlowRig().use { r ->
        val host = FakeHost(r.events)
        host.outputs = { sats -> listOf(HostOutput(script, sats)) }
        r.payMail = host
        r.fund(0, 1_000_000)
        assertFalse(assertIs<Prepared.Ready>(r.spender.preparePayMail("w1", handle, 100_000, false)).quote.hostNotTold)
    }

    @Test
    fun `nothing is signed until the tick is given, and the tick is for that review alone`() = rig { r, _ ->
        val quote = ready(r)
        assertEquals(SendResult.HostNotToldNotTicked, r.spender.send("w1", quote, PIN, ""))
        assertTrue(r.sentTxs.isEmpty())
        assertFalse("unlock" in r.events, r.events.toString())
        assertEquals(SendResult.HostNotToldNotTicked, r.spender.send("w1", quote.copy(oneSourceTicked = true), PIN, ""))
        assertIs<SendResult.Sent>(r.spender.send("w1", quote.copy(hostNotToldTicked = true), PIN, ""))
        // a new review is a new plan: the old tick does not carry over
        r.fund(2, 800_000)
        val next = ready(r)
        assertFalse(next.hostNotToldTicked)
        assertEquals(SendResult.HostNotToldNotTicked, r.spender.send("w1", next, PIN, ""))
    }

    @Test
    fun `what is broadcast is exactly what was reviewed, and the host is never handed the transaction`() = rig { r, host ->
        val quote = ready(r)
        val sent = assertIs<SendResult.Sent>(r.spender.send("w1", quote.copy(hostNotToldTicked = true), PIN, ""))
        assertTrue(sent.hostConfirmed, "there is no host answer to wait for, so no host-unconfirmed notice")
        assertTrue(host.got.isEmpty())
        assertFalse("host" in r.events, r.events.toString())
        assertEquals(listOf("offer", "check", "unlock", "broadcast"), r.events)
        val tx = r.sentTxs.single()
        assertEquals(listOf(100_000L, quote.change!!.sats), tx.outputs.map { it.value })
        assertContentEquals(script, tx.outputs[0].script)
        assertContentEquals(r.lr.script(1, 0), tx.outputs[1].script)
        assertEquals(2, r.rig.count(ChainRig.BROADCAST), "the wallet's own broadcast goes to two operators")
        assertEquals(sent.txid, tx.txidHex())
    }

    @Test
    fun `an offer that is not one plain address output is refused by the spender whoever made it`() {
        val opReturn = Hex.decode("6a0b68656c6c6f20776f726c64")
        val cases = listOf<(Long) -> List<HostOutput>>(
            { sats -> listOf(HostOutput(opReturn, sats)) },
            { sats -> listOf(HostOutput(script, sats / 2), HostOutput(script, sats - sats / 2)) },
            { sats -> listOf(HostOutput(script, sats + 1)) },
        )
        for (outputs in cases) rig { r, host ->
            host.outputs = outputs
            val p = r.spender.preparePayMail("w1", handle, 100_000, false)
            assertIs<Prepared.PayMailRefused>(p)
            assertTrue(p.problem == PayMailProblem.NOT_PLAIN_ADDRESS || p.problem == PayMailProblem.WRONG_SUM, p.problem.toString())
            assertTrue(r.sentTxs.isEmpty())
        }
    }
}
