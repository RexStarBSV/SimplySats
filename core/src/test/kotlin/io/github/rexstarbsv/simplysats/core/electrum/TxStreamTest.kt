// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.LE
import io.github.rexstarbsv.simplysats.core.Merkle
import io.github.rexstarbsv.simplysats.core.SparseTx
import io.github.rexstarbsv.simplysats.core.Tx
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The streamed read of a transaction reply: the same transactions accepted as [Tx.parseExact], the same refused, and a summary of a long one. */
class TxStreamTest {
    private fun p2pkh(seed: Int) = ByteArray(25).also { it[0] = 0x76; it[1] = 0xa9.toByte(); it[2] = 20; for (k in 3 until 23) it[k] = (seed + k).toByte(); it[23] = 0x88.toByte(); it[24] = 0xac.toByte() }
    private val ours = p2pkh(100)

    private fun txid(raw: ByteArray) = Hex.encode(Merkle.sha256d(raw).reversedArray())
    private fun line(raw: ByteArray, id: Long = 1, order: Int = 0): ByteArray {
        val hex = Hex.encode(raw)
        return when (order) {
            0 -> """{"jsonrpc":"2.0","id":$id,"result":"$hex"}"""
            1 -> """{"jsonrpc": "2.0", "result": "$hex", "id": $id}"""
            else -> """{"result":"$hex","id":$id}"""
        }.toByteArray()
    }

    private fun trickle(b: ByteArray, step: Int = 1): InputStream = object : InputStream() {
        var i = 0
        override fun read(): Int = if (i < b.size) b[i++].toInt() and 0xff else -1
        override fun read(buf: ByteArray, off: Int, len: Int): Int {
            if (i >= b.size) return -1
            val k = minOf(step, len, b.size - i)
            System.arraycopy(b, i, buf, off, k); i += k
            return k
        }
    }

    private fun read(raw: ByteArray, interest: TxInterest = TxInterest(setOf(Hex.encode(ours)), emptySet()), hold: Int = 3_000_000, max: Int = 32_000_000,
                     reply: ByteArray = line(raw), id: Long = 1, step: Int = 7, expected: String = txid(raw)): Tx =
        TxStream(expected, id, interest, hold, max).read(trickle(reply, step))

    private fun sample(): Tx = Tx(1, listOf(Tx.Input(ByteArray(32) { 9 }, 3, byteArrayOf(0x51, 0x52), 0xfffffffeL), Tx.Input(ByteArray(32) { 8 }, 0, ByteArray(300), 5)),
        listOf(Tx.Output(1_000, p2pkh(1)), Tx.Output(2_000, ours), Tx.Output(0, ByteArray(70_000) { 0x6a }), Tx.Output(5_000, ours)), 77)

    @Test
    fun `a transaction within the hold limit comes back whole, byte for byte, in any chunking and any key order`() {
        val raw = sample().serialize()
        for (order in 0..2) for (step in listOf(1, 3, 64, 5_000)) {
            val tx = read(raw, reply = line(raw, order = order), step = step)
            assertTrue(tx.whole)
            assertTrue(raw.contentEquals(tx.serialize()), "order $order step $step")
        }
    }

    @Test
    fun `a long transaction comes back as a summary with the wanted outputs and inputs at their real positions`() {
        val raw = sample().serialize()
        val listed = Hex.encode(ByteArray(32) { 9 }.reversedArray())
        val tx = read(raw, interest = TxInterest(setOf(Hex.encode(ours)), setOf(listed)), hold = 1_000)
        assertTrue(tx is SparseTx)
        assertFalse(tx.whole)
        assertEquals(raw.size, tx.sizeBytes)
        assertEquals(txid(raw), tx.txidHex())
        assertEquals(4, tx.outputs.size)
        assertEquals(2, tx.inputs.size)
        assertEquals(listOf(2_000L, 5_000L), tx.outputs.withIndex().filter { Hex.encode(it.value.script) == Hex.encode(ours) }.map { it.value.value })
        assertEquals(listOf(1, 3), tx.outputs.indices.filter { Hex.encode(tx.outputs[it].script) == Hex.encode(ours) })
        assertEquals(Hex.encode(ByteArray(32) { 9 }), Hex.encode(tx.inputs[0].prevHash))
        assertEquals(3L, tx.inputs[0].prevIndex)
        assertFalse(Hex.encode(tx.inputs[1].prevHash) == Hex.encode(ByteArray(32) { 8 }), "an input nobody asked about is blank")
        assertTrue(tx.heldBytes < 2_000)
        assertFailsWith<IllegalStateException> { tx.serialize() }
        assertTrue(tx.covers(setOf(Hex.encode(ours)), setOf(listed)))
        assertFalse(tx.covers(setOf(Hex.encode(p2pkh(4))), setOf(listed)), "asked about another script: read again")
        assertFalse(tx.covers(setOf(Hex.encode(ours)), setOf(listed, "ab".repeat(32))), "another listed parent: read again")
    }

    @Test
    fun `a transaction that is not exactly one transaction is refused by the stream as it is by parseExact`() {
        val good = sample().serialize()
        val bads = mutableListOf<ByteArray>()
        bads += good + byteArrayOf(0)                                                            // bytes follow
        bads += good.copyOf(good.size - 1)                                                       // ends early
        bads += good.copyOf(40)
        bads += byteArrayOf(1, 0, 0, 0) + LE.varint(0) + byteArrayOf(1) + ByteArray(9) + ByteArray(4)   // no inputs
        val noOut = Tx(1, listOf(Tx.Input(ByteArray(32), 0, ByteArray(0), 0)), listOf(Tx.Output(1, ours)), 0).serialize()
        bads += noOut.copyOf(41 + 5 - 1).let { it }                                                 // cut inside the input
        // a count in a longer form than it needs
        bads += byteArrayOf(1, 0, 0, 0, 0xfd.toByte(), 1, 0) + ByteArray(32) + ByteArray(4) + byteArrayOf(0) + ByteArray(4) + byteArrayOf(1) + ByteArray(8) + byteArrayOf(0) + ByteArray(4)
        // a value over the supply, and outputs that add up to more than there is
        val over = Tx(1, listOf(Tx.Input(ByteArray(32), 0, ByteArray(0), 0)), listOf(Tx.Output(1, ours)), 0).serialize().copyOf()
        val valueAt = 4 + 1 + 32 + 4 + 1 + 4 + 1
        val tooMuch = over.copyOf().also { for (k in 0 until 8) it[valueAt + k] = 0x7f }
        bads += tooMuch
        for (b in bads) {
            val parse = runCatching { Tx.parseExact(b) }
            assertTrue(parse.isFailure, "parseExact accepted a bad transaction")
            assertFailsWith<ProtocolViolation> { read(b, hold = 10) }
            assertFailsWith<ProtocolViolation> { read(b) }
        }
    }

    @Test
    fun `a reply for another transaction, another id, an error or a non-string result is refused`() {
        val raw = sample().serialize()
        assertFailsWith<ProtocolViolation> { read(raw, expected = "00".repeat(32)) }
        assertFailsWith<ProtocolViolation> { read(raw, id = 2) }
        assertFailsWith<ServerRefused> { read(raw, reply = """{"jsonrpc":"2.0","id":1,"error":{"code":2,"message":"no such transaction"}}""".toByteArray()) }
        assertFailsWith<ProtocolViolation> { read(raw, reply = """{"jsonrpc":"2.0","id":1,"result":5}""".toByteArray()) }
        assertFailsWith<ProtocolViolation> { read(raw, reply = """{"jsonrpc":"2.0","id":1,"result":"zz"}""".toByteArray()) }
        assertFailsWith<ProtocolViolation> { read(raw, reply = """{"jsonrpc":"2.0","id":1,"result":"00"""".toByteArray() + byteArrayOf()) }
        assertFailsWith<ProtocolViolation> { read(raw, reply = """{"jsonrpc":"2.0","id":1,"result":"0"}""".toByteArray()) }
        assertFailsWith<ProtocolViolation> { read(raw, reply = String(line(raw)).dropLast(1).toByteArray()) }
    }

    @Test
    fun `a transaction over the limit is TxTooLarge before its end is read`() {
        val raw = sample().serialize()
        assertFailsWith<TxTooLarge> { read(raw, max = raw.size - 1) }
        assertTrue(read(raw, max = raw.size).whole)
    }

    @Test
    fun `a reply line past the cap given to the connection is TxTooLarge in the client`() {
        val raw = sample().serialize()
        val conn = object : ElectrumConnection {
            override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): ByteArray = throw AssertionError("streamed")
            override fun exchangeStream(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): InputStream = object : InputStream() {
                var n = 0
                override fun read(): Int = if (n++ < maxResponseBytes) 'a'.code else throw ReplyTooLarge()
            }
            override fun close() {}
        }
        val client = ElectrumClient(conn, ElectrumClient.Limits(maxStreamedTxBytes = 1_000))
        assertFailsWith<TxTooLarge> { client.transactionStreamed(txid(raw), TxInterest(emptySet(), emptySet())) }
    }

    @Test
    fun `the client reads a transaction through the stream and checks its id`() {
        val raw = sample().serialize()
        fun conn(reply: ByteArray) = object : ElectrumConnection {
            override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): ByteArray = reply
            override fun close() {}
        }
        val ok = ElectrumClient(conn(line(raw))).transactionStreamed(txid(raw), TxInterest(emptySet(), emptySet()))
        assertTrue(raw.contentEquals(ok.serialize()))
        assertFailsWith<ProtocolViolation> { ElectrumClient(conn(line(raw))).transactionStreamed("00".repeat(32), TxInterest(emptySet(), emptySet())) }
        val big = ElectrumClient(conn(line(raw)), ElectrumClient.Limits(maxTxBytes = 500)).transactionStreamed(txid(raw), TxInterest(setOf(Hex.encode(ours)), emptySet()))
        assertTrue(big is SparseTx && big.sizeBytes == raw.size)
    }

    @Test
    fun `a summary keeps the largest MAX_KEPT outputs and counts the dust it leaves out, and refuses a transaction with more matching inputs`() {
        fun many(n: Int) = Tx(1, listOf(Tx.Input(ByteArray(32) { 9 }, 3, byteArrayOf(0x51), 0xfffffffeL)),
            List(n) { Tx.Output(if (it == n - 1) 5_000L else 1L, ours) } + Tx.Output(0, ByteArray(500)), 0).serialize()
        val tx = read(many(MAX_KEPT + 500), hold = 1_000) as SparseTx
        assertEquals(MAX_KEPT, tx.outputs.count { it.script.isNotEmpty() })
        assertEquals(500, tx.droppedOutputs)
        assertEquals(500L, tx.droppedSats)
        assertTrue(tx.outputs.any { it.value == 5_000L }, "the large one is kept whatever its position")
        val parent = Hex.encode(ByteArray(32) { 9 }.reversedArray())
        val inputs = Tx(1, List(MAX_KEPT + 5) { Tx.Input(ByteArray(32) { 9 }, it.toLong(), byteArrayOf(0x51), 0xfffffffeL) }, listOf(Tx.Output(1, ours)), 0).serialize()
        val e = assertFailsWith<TxTooLarge> { read(inputs, interest = TxInterest(setOf(Hex.encode(ours)), setOf(parent)), hold = 1_000) }
        assertTrue(e.verified)
        assertFailsWith<ProtocolViolation> { read(inputs, interest = TxInterest(setOf(Hex.encode(ours)), setOf(parent)), hold = 1_000, expected = "00".repeat(32)) }
        assertTrue(read(inputs, interest = TxInterest(setOf(Hex.encode(ours)), setOf(parent)), hold = 10_000_000).whole)
    }

    @Test
    fun `a summary is read again only when a transaction listed since could be a parent of it`() {
        val raw = sample().serialize()
        val self = txid(raw)
        val listed = Hex.encode(ByteArray(32) { 9 }.reversedArray())
        val tx = read(raw, interest = TxInterest(setOf(Hex.encode(ours)), setOf(listed)), hold = 1_000) as SparseTx
        val owned = setOf(Hex.encode(ours))
        val older = "cd".repeat(32)
        val newer = "ef".repeat(32)
        val mempool = "12".repeat(32)
        val h = mapOf(self to 50, older to 40, newer to 60, mempool to 0, listed to 10)
        assertTrue(tx.covers(owned, setOf(listed, newer, mempool), h), "mined after it, or in the mempool: cannot be its parent")
        assertFalse(tx.covers(owned, setOf(listed, older), h), "mined before it: could be its parent")
        assertFalse(tx.covers(owned, setOf(listed, "34".repeat(32)), h), "height unknown: read again")
    }
}
