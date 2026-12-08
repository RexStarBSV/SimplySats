// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import java.io.InputStream
import java.net.SocketTimeoutException
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * A streamed reply that trickles, stalls or is called off ends at a bound, a long one as [LongReadCut] (the source tries another
 * operator) or [BigBudgetSpent] (left for a later pass), never as a fixed wait of minutes.
 */
class LongReadTest {
    private val head = """{"jsonrpc":"2.0","id":2,"result":"""".toByteArray()
    private var now = 0L

    /** The hex of a transaction that is valid as far as it goes: one input whose script is declared 2^31 bytes long, which the reader skips, whatever follows. */
    private val prefix = ("01000000" + "01" + "00".repeat(32) + "00000000" + "fe" + "ffffff7f").map { it.code }
    private fun hexAt(i: Int): Int = if (i < prefix.size) prefix[i] else 'a'.code

    /** [script] gives for each byte index the clock step before it and the byte (null: the stream fails there). */
    private fun engine(config: EngineConfig, script: (Int) -> Pair<Long, Int?>): Pair<LookupEngine, Operator> {
        val op = Operator("op0", listOf(Endpoint("op0.invalid", 50002)))
        val transport = object : ElectrumTransport {
            override fun open(endpoint: Endpoint, circuit: Circuit) = object : ElectrumConnection {
                override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): ByteArray =
                    """{"jsonrpc":"2.0","id":1,"result":["x","1.4"]}""".toByteArray()
                override fun exchangeStream(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): InputStream = object : InputStream() {
                    var n = 0
                    override fun read(): Int {
                        if (n < head.size) return head[n++].toInt()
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
        val e = LookupEngine(transport, Spreader(listOf(op), ByteArray(32) { 3 }, SpreadConfig(), Random(1)), config, { now }, { now += it }, Random(2))
        return e to op
    }

    private fun cfg(big: Long = 1_000, deadline: Long = 600_000, longMs: Long = 3_600_000, perRead: Long = 1_800_000) = EngineConfig(jitterMinMs = 0, jitterMaxMs = 0,
        rateMaxRequests = 1_000_000, bigReplyBytes = big, passDeadlineMs = deadline, maxLongReadMsPerPass = longMs, maxLongReadMsPerRead = perRead)

    private val interest = TxInterest(emptySet(), emptySet())
    private fun read(e: LookupEngine, op: Operator) {
        val pass = e.newPass()
        try { pass.withClient(op, e.freshCircuit(Traffic.LOOKUP)) { it.transactionStreamed("ab".repeat(32), interest) } } finally { pass.close() }
    }

    @Test
    fun `a trickle of one byte a second is ended after the grace, not after minutes`() {
        val (e, op) = engine(cfg(big = 10_000_000)) { i -> 1_000L to hexAt(i) }
        // a rate cut is a cut, short or long: the next operator is asked
        assertFailsWith<LongReadCut> { read(e, op) }
        assertTrue(now in 30_000..34_000, "waited ${now} ms")
    }

    @Test
    fun `a long trickle is a cut read, tried on another operator, after the grace`() {
        // 2,000 bytes at once, then one a second: 8 KB a second of decoded bytes is asked once the 30 s grace is over
        val (e, op) = engine(cfg(big = 1_000)) { i -> (if (i < 2_000) 0L else 1_000L) to hexAt(i) }
        val x = assertFailsWith<LongReadCut> { read(e, op) }
        assertTrue(x.received > 2_000, "${x.received}")
        assertTrue(now in 30_000..34_000, "waited $now ms")
    }

    @Test
    fun `a stall in the middle of a long read is a cut read, in the middle of a short one a plain failure`() {
        val (e, op) = engine(cfg(big = 1_000)) { i -> 0L to (if (i < 5_000) hexAt(i) else null) }
        assertTrue(assertFailsWith<LongReadCut> { read(e, op) }.received in 5_000..5_100)
        val (e2, op2) = engine(cfg(big = 1_000)) { i -> 0L to (if (i < 100) hexAt(i) else null) }
        val x = assertFailsWith<java.io.IOException> { read(e2, op2) }
        assertTrue(x !is LongReadCut)
    }

    @Test
    fun `an idle spell followed by a burst is not cut`() {
        // 15 s with nothing, then 200,000 bytes in one go: the rate over the grace is kept
        val (e, op) = engine(cfg(big = 1_000)) { i -> (if (i == 0) 15_000L else 0L) to (if (i < 200_000) hexAt(i) else null) }
        val x = assertFailsWith<java.io.IOException> { read(e, op) }
        assertTrue(x.message != "too slow" && now == 15_000L, "not ended for being slow: $x at $now")
    }

    @Test
    fun `a read that is called off is left for a later pass, and the pass deadline does not end a long read`() {
        val (e2, op2) = engine(cfg(big = 1_000)) { i -> 0L to hexAt(i) }
        var calls = 0
        e2.cancelCheck = { ++calls > 3_000 }
        assertFailsWith<BigBudgetSpent> { read(e2, op2) }
    }

    @Test
    fun `a fast endless stream hits the cap of one long read and is a cut read, so the next operator is asked`() {
        // about 40 bytes a millisecond: well over the floor, so only the time cap ends it
        val (e, op) = engine(cfg(big = 1_000, perRead = 5_000)) { i -> (if (i % 40 == 0) 1L else 0L) to hexAt(i) }
        val x = assertFailsWith<LongReadCut> { read(e, op) }
        assertTrue(x.received > 100_000, "${x.received}")
    }

    @Test
    fun `a pass spends only so long on long reads in all, and that is left for a later pass`() {
        val (e, op) = engine(cfg(big = 1_000, longMs = 3_000)) { i -> (if (i % 40 == 0) 1L else 0L) to hexAt(i) }
        assertFailsWith<BigBudgetSpent> { read(e, op) }
    }

    @Test
    fun `a honest 1 MB transaction at 15 KB a second of transaction is not cut`() {
        // 30 KB/s on the wire: over the 8 KB/s of decoded bytes the floor asks, under the 50 KB/s of hex it used to ask
        val tx = io.github.rexstarbsv.simplysats.core.Tx(1, listOf(io.github.rexstarbsv.simplysats.core.Tx.Input(ByteArray(32) { 1 }, 0, byteArrayOf(0x51), 0xffffffffL)),
            listOf(io.github.rexstarbsv.simplysats.core.Tx.Output(0, ByteArray(1_000_000))), 0).serialize()
        val hex = io.github.rexstarbsv.simplysats.core.Hex.encode(tx)
        val body = hex.toByteArray()
        val (e, op) = engine(cfg(big = 10_000_000)) { i -> (if (i % 30 == 0) 1L else 0L) to (if (i < body.size) body[i].toInt() else if (i == body.size) '"'.code else if (i == body.size + 1) '}'.code else -1) }
        val got = read2(e, op, io.github.rexstarbsv.simplysats.core.Hex.encode(io.github.rexstarbsv.simplysats.core.Merkle.sha256d(tx).reversedArray()))
        assertTrue(got)
    }

    private fun read2(e: LookupEngine, op: Operator, txid: String): Boolean {
        val pass = e.newPass()
        try { pass.withClient(op, e.freshCircuit(Traffic.LOOKUP)) { it.transactionStreamed(txid, interest) } } finally { pass.close() }
        return true
    }
}
