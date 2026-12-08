// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import java.io.InputStream
import java.net.SocketTimeoutException
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The 90 s no-reply rule and the long-read rules together: bytes arriving above the floor are a reply, a read with none is not. */
class LongReadStallTest {
    private val head = """{"jsonrpc":"2.0","id":2,"result":"""".toByteArray()
    private var now = 0L
    private val prefix = ("01000000" + "01" + "00".repeat(32) + "00000000" + "fe" + "ffffff7f").map { it.code }
    private fun hexAt(i: Int): Int = if (i < prefix.size) prefix[i] else 'a'.code

    private fun engine(sendHead: Boolean = true, script: (Int) -> Pair<Long, Int?>): Pair<LookupEngine, Operator> {
        val op = Operator("op0", listOf(Endpoint("op0.invalid", 50002)))
        val transport = object : ElectrumTransport {
            override fun open(endpoint: Endpoint, circuit: Circuit) = object : ElectrumConnection {
                override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): ByteArray =
                    """{"jsonrpc":"2.0","id":1,"result":["x","1.4"]}""".toByteArray()
                override fun exchangeStream(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): InputStream = object : InputStream() {
                    var n = 0
                    override fun read(): Int {
                        if (n < head.size) { if (sendHead) return head[n++].toInt(); now += 40_000; throw SocketTimeoutException("no byte") }
                        val (step, b) = script(n++ - head.size)
                        now += step
                        return b ?: throw SocketTimeoutException("no byte for the idle time")
                    }
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (len == 0) return 0
                        val c = read()
                        if (c < 0) return -1
                        b[off] = c.toByte()
                        return 1
                    }
                }
                override fun close() {}
            }
        }
        val cfg = EngineConfig(jitterMinMs = 0, jitterMaxMs = 0, rateMaxRequests = 1_000_000, bigReplyBytes = 1_000, passDeadlineMs = 600_000)
        return LookupEngine(transport, Spreader(listOf(op), ByteArray(32) { 3 }, SpreadConfig(), Random(1)), cfg, { now }, { now += it }, Random(2)) to op
    }

    private val interest = TxInterest(emptySet(), emptySet())

    @Test
    fun `a long read that keeps above the floor for over 90 s is a reply, not a stall`() {
        // 20,000 hex characters a second is 10 KB a second of transaction, over the 8 KB floor; the stream breaks after 100 s
        val (e, op) = engine { i -> (if (i % 20_000 == 0) 1_000L else 0L) to (if (i < 2_000_000) hexAt(i) else null) }
        val pass = e.newPass()
        try {
            assertFailsWith<LongReadCut> { pass.withClient(op, e.freshCircuit(Traffic.LOOKUP)) { it.transactionStreamed("ab".repeat(32), interest) } }
            assertTrue(now >= 90_000, "the read ran $now ms")
            assertFalse(pass.stalled, "bytes that kept coming are a reply")
        } finally { pass.close() }
    }

    @Test
    fun `a read that sends nothing for 90 s stalls the pass`() {
        val (e, op) = engine { _ -> 95_000L to null }
        val pass = e.newPass()
        try {
            assertFailsWith<java.io.IOException> { pass.withClient(op, e.freshCircuit(Traffic.LOOKUP)) { it.transactionStreamed("ab".repeat(32), interest) } }
            assertTrue(pass.stalled, "no byte for 95 s is no answer")
        } finally { pass.close() }
    }

    @Test
    fun `a trickle under the floor is cut and its time counts as no answer`() {
        val (e, op) = engine { i -> 1_000L to hexAt(i) }
        val pass = e.newPass()
        try {
            assertFailsWith<LongReadCut> { pass.withClient(op, e.freshCircuit(Traffic.LOOKUP)) { it.transactionStreamed("ab".repeat(32), interest) } }
            assertFalse(pass.stalled, "one cut trickle is under the bound")
        } finally { pass.close() }
    }

    @Test
    fun `repeated trickles under the floor are cut each time and never stall the pass`() {
        val (e, op) = engine { i -> 1_000L to hexAt(i) }
        val pass = e.newPass()
        try {
            repeat(5) { assertFailsWith<LongReadCut> { pass.withClient(op, e.freshCircuit(Traffic.LOOKUP)) { it.transactionStreamed("ab".repeat(32), interest) } } }
            assertFalse(pass.stalled, "a slow transaction is its own problem: bytes kept coming")
        } finally { pass.close() }
    }

    @Test
    fun `an operator that answers the version line and then sends nothing reaches a stall`() {
        val (e, op) = engine(sendHead = false) { _ -> 40_000L to null }
        val pass = e.newPass()
        try {
            var tries = 0
            while (!pass.stalled && tries < 6) {
                assertFailsWith<java.io.IOException> { pass.withClient(op, e.freshCircuit(Traffic.LOOKUP)) { it.transactionStreamed("ab".repeat(32), interest) } }
                tries++
            }
            assertTrue(pass.stalled, "$tries silent reads")
            assertTrue(tries in 3..4, "$tries")
        } finally { pass.close() }
    }
}
