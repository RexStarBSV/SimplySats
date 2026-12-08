// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * TSC merkle proofs, against trees built the network's way: every leaf of trees of 1
 * to 9 transactions folds to the root, duplicated nodes above the leaves included (where a
 * parser that puts the txid there cannot fold); what cannot be a path is refused, a 64-byte
 * transaction posing as an inner node among them; and a proof counts only for the header it names.
 */
class TscTest {

    private fun leaves(n: Int) = (0 until n).map { sha256d(byteArrayOf(it.toByte(), 42)) }
    private fun display(internal: ByteArray) = Hex.encode(internal.reversedArray())

    @Test
    fun `every leaf of trees of 1 to 9 transactions folds to the root, duplicates at every level included`() {
        var duplicatesAboveLeaves = 0
        for (n in 1..9) {
            val levels = merkleLevels(leaves(n))
            val root = levels.last()[0]
            for (index in 0 until n) {
                val txid = display(levels[0][index])
                val nodes = tscNodes(levels, index)
                if (nodes.drop(1).contains("*")) duplicatesAboveLeaves++
                val proof = tscProof(tscJson(txid, index, nodes, "00".repeat(32)))
                assertContentEquals(root, Tsc.root(txid, proof), "n=$n index=$index")
            }
        }
        assertTrue(duplicatesAboveLeaves >= 4, "the trees exercise duplicates above the leaves ($duplicatesAboveLeaves)")
        // Five transactions: the last one's sibling is itself at the leaves AND one level up.
        val five = merkleLevels(leaves(5))
        assertEquals(listOf("*", "*"), tscNodes(five, 4).take(2))
        // The wrong reading, the txid in place of every "*", folds to something else.
        val txid = display(five[0][4])
        val asTxid = tscNodes(five, 4).map { if (it == "*") txid else it }
        assertFalse(Tsc.root(txid, tscProof(tscJson(txid, 4, asTxid, "00".repeat(32))))!!.contentEquals(five.last()[0]))
    }

    @Test
    fun `what cannot be a path is refused`() {
        val levels = merkleLevels(leaves(4))
        val txid = display(levels[0][1])                       // index 1: a right child at the leaves
        val good = tscNodes(levels, 1)
        assertNotNull(Tsc.root(txid, tscProof(tscJson(txid, 1, good, "00".repeat(32)))))
        // A duplicate on a right child: its sibling is always a node of its own.
        assertNull(Tsc.root(txid, tscProof(tscJson(txid, 1, listOf("*") + good.drop(1), "00".repeat(32)))))
        // An index past what the path reaches.
        assertNull(Tsc.root(txid, tscProof(tscJson(txid, 5, good, "00".repeat(32)))))
        // A sibling changed: it folds, to another root.
        val bent = listOf("11".repeat(32)) + good.drop(1)
        assertFalse(Tsc.root(txid, tscProof(tscJson(txid, 1, bent, "00".repeat(32))))!!.contentEquals(levels.last()[0]))
    }

    @Test
    fun `a 64-byte transaction cannot stand in for an inner node`() {
        // A valid 64-byte transaction: one input (a prevout, an empty script), one output (a 4-byte script).
        val t = ByteArrayOutputStream().apply {
            write(byteArrayOf(1, 0, 0, 0)); write(1); write(ByteArray(32) { 0x22 }); write(byteArrayOf(0, 0, 0, 0)); write(0)
            write(byteArrayOf(-1, -1, -1, -1)); write(1); write(byteArrayOf(0x10, 0x27, 0, 0, 0, 0, 0, 0)); write(4)
            write(byteArrayOf(0x51, 0x51, 0x51, 0x51)); write(byteArrayOf(0, 0, 0, 0))
        }.toByteArray()
        assertEquals(64, t.size)
        Tx.parseExact(t)
        // A block of two: a coinbase stand-in, and that transaction.
        val coinbase = sha256d(byteArrayOf(7))
        val leaf = sha256d(t)
        val header = BlockHeader(ByteArray(80).also { System.arraycopy(sha256d(coinbase + leaf), 0, it, 36, 32) })
        val real = display(leaf)
        assertTrue(Tsc.verify(real, tscProof(tscJson(real, 1, listOf(display(coinbase)), header.hashHex())), header))
        // Its second half as a "txid" one level further down, its first half the sibling: the same
        // root, and refused, since that level's two hashes read as a transaction.
        val fake = display(t.copyOfRange(32, 64))
        val forged = tscProof(tscJson(fake, 3, listOf(display(t.copyOfRange(0, 32)), display(coinbase)), header.hashHex()))
        assertNull(Tsc.root(fake, forged))
        assertFalse(Tsc.verify(fake, forged, header))
    }

    @Test
    fun `a 64-byte pair whose count is written long cannot stand in for an inner node either`() {
        // The input count as 0xfd 0x0001, three bytes where one would do: the strict reader refuses it,
        // and the guard must still treat the pair as a transaction (S52). Output script of 2 bytes, so
        // the whole is still 64.
        val t = ByteArrayOutputStream().apply {
            write(byteArrayOf(1, 0, 0, 0)); write(byteArrayOf(0xfd.toByte(), 1, 0)); write(ByteArray(32) { 0x22 })
            write(byteArrayOf(0, 0, 0, 0)); write(0); write(byteArrayOf(-1, -1, -1, -1)); write(1)
            write(byteArrayOf(0x10, 0x27, 0, 0, 0, 0, 0, 0)); write(2); write(byteArrayOf(0x51, 0x51)); write(byteArrayOf(0, 0, 0, 0))
        }.toByteArray()
        assertEquals(64, t.size)
        assertFailsWith<Tx.TxError> { Tx.parseExact(t) }
        assertTrue(Tx.readsAsWhole(t))
        val coinbase = sha256d(byteArrayOf(7))
        val header = BlockHeader(ByteArray(80).also { System.arraycopy(sha256d(coinbase + sha256d(t)), 0, it, 36, 32) })
        val fake = display(t.copyOfRange(32, 64))
        val forged = tscProof(tscJson(fake, 3, listOf(display(t.copyOfRange(0, 32)), display(coinbase)), header.hashHex()))
        assertNull(Tsc.root(fake, forged))
        assertFalse(Tsc.verify(fake, forged, header))
    }

    @Test
    fun `a count past the long range is never read as one`() {
        // 0xff and eight bytes with the top bit set: negative as a Long, refused in both readings.
        val t = byteArrayOf(1, 0, 0, 0, 0xff.toByte()) + ByteArray(7) { -1 } + byteArrayOf(-1) + ByteArray(51)
        assertFailsWith<Tx.TxError> { Tx.parseExact(t) }
        assertFalse(Tx.readsAsWhole(t))
    }

    @Test
    fun `a 64-byte transaction cannot stand in for an inner node a level up either`() {
        // A fake txid F, and a sibling S0 ground so that F's first fold N = sha256d(F || S0) can begin a
        // 64-byte transaction (its fifth byte, the input count, is 1). T = N || S1 is that transaction,
        // mined; a path F -> N -> sha256d(T) -> root would fold if only the leaves' level were checked.
        val f = sha256d(byteArrayOf(9, 9))
        var s0 = ByteArray(32)
        var n = ByteArray(32)
        for (i in 0 until 100_000) {
            s0 = sha256d(byteArrayOf(1) + ByteArray(4) { b -> (i ushr (8 * b)).toByte() })
            n = sha256d(f + s0)
            if (n[4] == 1.toByte()) break
        }
        assertEquals(1.toByte(), n[4], "no sibling found")
        // The rest of the transaction: prevout's tail, its index, an empty script, sequence, one output of
        // 10,000 sats to a 4-byte script, locktime.
        val s1 = ByteArrayOutputStream().apply {
            write(ByteArray(5) { 0x33 }); write(byteArrayOf(0, 0, 0, 0)); write(0); write(byteArrayOf(-1, -1, -1, -1))
            write(1); write(byteArrayOf(0x10, 0x27, 0, 0, 0, 0, 0, 0)); write(4); write(byteArrayOf(0x51, 0x51, 0x51, 0x51)); write(byteArrayOf(0, 0, 0, 0))
        }.toByteArray()
        val t = n + s1
        assertEquals(64, t.size)
        Tx.parseExact(t)
        val coinbase = sha256d(byteArrayOf(8))
        val leaf = sha256d(t)
        val header = BlockHeader(ByteArray(80).also { System.arraycopy(sha256d(coinbase + leaf), 0, it, 36, 32) })
        // F left at the leaves (sibling S0), N left a level up (sibling S1), sha256d(T) right of the coinbase.
        val fake = display(f)
        val forged = tscProof(tscJson(fake, 0b100, listOf(display(s0), display(s1), display(coinbase)), header.hashHex()))
        assertNull(Tsc.root(fake, forged))
        assertFalse(Tsc.verify(fake, forged, header))
    }

    @Test
    fun `a proof counts for the header it names, by hash, by header or by root`() {
        val levels = merkleLevels(leaves(3))
        val root = levels.last()[0]
        val header = BlockHeader(ByteArray(80).also { System.arraycopy(root, 0, it, 36, 32); it[0] = 1 })
        val other = BlockHeader(ByteArray(80).also { System.arraycopy(root, 0, it, 36, 32); it[0] = 2 })   // same root, another block
        val txid = display(levels[0][2])
        val nodes = tscNodes(levels, 2)
        for ((target, type) in listOf(header.hashHex() to null, header.hashHex() to "hash",
                                      Hex.encode(header.raw) to "header", display(root) to "merkleRoot")) {
            assertTrue(Tsc.verify(txid, tscProof(tscJson(txid, 2, nodes, target, type)), header), "$type")
        }
        assertFalse(Tsc.verify(txid, tscProof(tscJson(txid, 2, nodes, header.hashHex())), other))
        assertFalse(Tsc.verify(txid, tscProof(tscJson(txid, 2, nodes, other.hashHex())), header))
        val unrelated = BlockHeader(ByteArray(80) { 3 })
        assertFalse(Tsc.verify(txid, tscProof(tscJson(txid, 2, nodes, display(root), "merkleRoot")), unrelated))
    }
}
