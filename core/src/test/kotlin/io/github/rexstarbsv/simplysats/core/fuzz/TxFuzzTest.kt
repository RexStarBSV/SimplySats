// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.fuzz

import io.github.rexstarbsv.simplysats.core.LE
import io.github.rexstarbsv.simplysats.core.Tx
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Target 4: Tx.parseExact on the raw transaction a server returns (and Tx.readsAsWhole, the merkle guard). */
class TxFuzzTest {
    private fun script(n: Int, seed: Int) = ByteArray(n) { (it * 31 + seed).toByte() }

    private fun tx(nIn: Int, nOut: Int, inScript: Int, outScript: Int, value: Long = 1000) = Tx(
        1,
        List(nIn) { Tx.Input(ByteArray(32) { b -> (b + it).toByte() }, it.toLong(), script(inScript, it), 0xffffffffL) },
        List(nOut) { Tx.Output(value + it, script(outScript, it + 7)) },
        0,
    )

    private val corpus: List<ByteArray> = listOf(
        tx(1, 1, 0, 0), tx(1, 1, 107, 25), tx(2, 2, 107, 25), tx(3, 5, 0, 1), tx(1, 1, 300, 300), tx(1, 253, 0, 0), tx(253, 1, 0, 0),
        tx(1, 1, 70_000, 1_000), tx(1, 2, 0, 4), tx(1, 1, 0, 4),
        Tx(0xffffffffL, listOf(Tx.Input(ByteArray(32), 0xffffffffL, byteArrayOf(0x03, 1, 2, 3), 0)), listOf(Tx.Output(Tx.MAX_SATS, byteArrayOf(0x6a))), 0xffffffffL),
    ).map { it.serialize() }

    @Test
    fun `mutated transactions are refused with a TxError, or read as exactly the bytes they came from`() {
        val s = FuzzKit.campaign("tx-parse-exact", corpus, maxLen = 200_000, maxAllocBytes = 64L shl 20) { input, stats ->
            val parsed = try { Tx.parseExact(input) } catch (e: Tx.TxError) {
                stats.refused++
                // the merkle guard reads more leniently, never less: what it refuses is refused here too
                return@campaign
            }
            stats.accepted++
            assertContentEquals(input, parsed.serialize(), "an accepted transaction does not re-serialise to its bytes")
            assertTrue(Tx.readsAsWhole(input), "parseExact accepts what the merkle guard does not read as a transaction")
            assertTrue(parsed.outputs.sumOf { it.value } <= Tx.MAX_SATS && parsed.inputs.isNotEmpty() && parsed.outputs.isNotEmpty())
        }
        assertTrue(s.accepted > 0 && s.refused > 0)
    }

    @Test
    fun `the lenient guard never throws and reads whatever the exact reader accepts`() {
        val r = Random(FuzzKit.seed)
        val extra = corpus.map { c -> Mutator(r).mutate(corpus, 10_000) + c.copyOf(r.nextInt(c.size)) }
        for (b in extra + corpus) {
            val exact = runCatching { Tx.parseExact(b) }.getOrNull()
            val lenient = Tx.readsAsWhole(b)
            if (exact != null) assertTrue(lenient)
        }
    }

    @Test
    fun `counts that overflow a product or name more than the bytes hold are refused without allocating them`() {
        val head = byteArrayOf(1, 0, 0, 0)
        val cases = listOf(
            head + LE.varint(0xffffffffL) + ByteArray(60),
            head + LE.varint(1L shl 32) + ByteArray(60),
            head + LE.varint(Long.MAX_VALUE) + ByteArray(60),
            head + byteArrayOf(0xff.toByte()) + ByteArray(8) { 0xff.toByte() } + ByteArray(60),
            head + byteArrayOf(1) + ByteArray(32) + ByteArray(4) + LE.varint(1L shl 32) + ByteArray(20),
            head + byteArrayOf(1) + ByteArray(32) + ByteArray(4) + LE.varint(0x7fffffffL) + ByteArray(20),
            head + byteArrayOf(1) + ByteArray(32) + ByteArray(4) + byteArrayOf(0, 0, 0, 0, 0) + byteArrayOf(1) + LE.i64(1) + LE.varint(1L shl 32) + ByteArray(8),
            head + byteArrayOf(0xfd.toByte(), 1, 0) + ByteArray(60),
            head + byteArrayOf(0xfd.toByte(), 0, 0) + ByteArray(60),
        )
        for (c in cases) {
            val alloc = FuzzKit.allocatedBy { assertFailsWith<Tx.TxError> { Tx.parseExact(c) } }
            assertTrue(alloc < 1L shl 20, "allocated $alloc")
        }
    }
}
