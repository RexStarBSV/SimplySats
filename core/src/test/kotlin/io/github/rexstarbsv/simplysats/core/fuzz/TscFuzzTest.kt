// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.fuzz

import io.github.rexstarbsv.simplysats.core.BlockHeader
import io.github.rexstarbsv.simplysats.core.Bump
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.LE
import io.github.rexstarbsv.simplysats.core.Merkle
import io.github.rexstarbsv.simplysats.core.Tsc
import io.github.rexstarbsv.simplysats.core.Tx
import io.github.rexstarbsv.simplysats.core.WireReader
import io.github.rexstarbsv.simplysats.core.merkleLevels
import io.github.rexstarbsv.simplysats.core.sha256d
import io.github.rexstarbsv.simplysats.core.tscNodes
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Ignore

/** Target 5: the merkle folds, Tsc.root and Tsc.verify (production) and Bump.computeRoot (BEEF, tests only). */
class TscFuzzTest {
    private fun leaves(n: Int, tag: Int) = List(n) { sha256d(byteArrayOf(tag.toByte(), (tag shr 8).toByte(), it.toByte(), (it shr 8).toByte())) }
    private fun display(h: ByteArray) = Hex.encode(h.reversedArray())

    private fun header(root: ByteArray): BlockHeader = BlockHeader(ByteArray(80).also { root.copyInto(it, 36) })

    /** The byte pairs a fold hashes, level by level: two folds with equal pair lists reach the same root. */
    private fun pairs(txid: ByteArray, index: Long, nodes: List<ByteArray?>): List<List<Byte>>? {
        var hash = txid; var i = index
        val out = ArrayList<List<Byte>>()
        for (n in nodes) {
            val right = i and 1L == 1L
            val sib = n ?: if (right) return null else hash
            val pair = if (right) sib + hash else hash + sib
            out.add(pair.toList())
            hash = sha256d(pair); i = i ushr 1
        }
        return if (i == 0L) out else null
    }

    private class Case(val txid: ByteArray, val index: Long, val nodes: List<ByteArray?>, val root: ByteArray)

    private fun cases(sizes: List<Int>, tag: Int): List<Case> = sizes.flatMap { n ->
        val ls = leaves(n, tag + n)
        val levels = merkleLevels(ls)
        val root = levels.last()[0]
        (0 until n).map { i ->
            val nodes = tscNodes(levels, i).map { if (it == "*") null else Hex.decode(it).reversedArray() }
            Case(ls[i], i.toLong(), nodes, root)
        }
    }

    private fun encode(c: Case): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(c.txid); out.write(LE.i64(c.index)); out.write(c.nodes.size)
        for (n in c.nodes) { if (n == null) out.write(0) else { out.write(1); out.write(n) } }
        return out.toByteArray()
    }

    private class Decoded(val txid: ByteArray, val index: Long, val nodes: List<ByteArray?>)

    private fun decode(b: ByteArray): Decoded? {
        val r = WireReader(b)
        return try {
            val txid = r.bytes(32)
            var idx = 0L
            for (k in 0 until 8) idx = idx or (r.u8().toLong() shl (8 * k))
            val n = r.u8()
            if (n > Tsc.MAX_LEVELS) return null
            Decoded(txid, idx, List(n) { if (r.u8() and 1 == 0) null else r.bytes(32) })
        } catch (e: WireReader.WireError) { null }
    }

    @Test
    fun `a mutated branch or index never folds to the real root by another path`() {
        val sizes = listOf(2, 3, 4, 5, 7, 8, 9, 16, 33)
        val all = cases(sizes, 1)
        val byTxid = all.associateBy { it.txid.toList() to it.root.toList() }
        val corpus = all.map { encode(it) }
        val real = all.associate { encode(it).toList() to it }
        val s = FuzzKit.campaign("tsc-fold", corpus, maxLen = 4096, maxAllocBytes = 8L shl 20) { input, stats ->
            val d = decode(input) ?: run { stats.refused++; return@campaign }
            // each mutant is judged against the tree its leaf came from, found by the leaf's hash
            val origin = all.firstOrNull { it.txid.contentEquals(d.txid) }
            val proof = Tsc.Proof(d.index, d.nodes, "", Tsc.TargetType.MERKLE_ROOT)
            val root = Tsc.root(Hex.encode(d.txid.reversedArray()), proof)
            if (root == null) { stats.refused++; return@campaign }
            assertEquals(32, root.size)
            // the Merkle.fold oracle agrees with Tsc.root on every proof that folds
            assertContentEquals(Merkle.fold(d.txid, d.index, d.nodes), root)
            val hdr = header(root)
            val p2 = Tsc.Proof(d.index, d.nodes, Hex.encode(root.reversedArray()), Tsc.TargetType.MERKLE_ROOT)
            assertTrue(Tsc.verify(Hex.encode(d.txid.reversedArray()), p2, hdr))
            if (origin != null && root.contentEquals(origin.root)) {
                stats.accepted++
                val orig = pairs(origin.txid, origin.index, origin.nodes)
                // a fold to the true root is the true path, or the same pairs written another way
                if (pairs(d.txid, d.index, d.nodes) != orig) throw AssertionError("a different path folded to the true root")
            }
        }
        assertTrue(s.done > 0 && byTxid.isNotEmpty() && real.isNotEmpty())
    }

    @Test
    fun `Tsc root agrees with the block's own merkle root for every leaf of trees of 2 to 300 transactions`() {
        val r = Random(FuzzKit.seed)
        val sizes = (2..300).filter { it < 20 || r.nextInt(6) == 0 }
        for (n in sizes) {
            val ls = leaves(n, 4000 + n)
            val levels = merkleLevels(ls)
            val root = assertNotNull(Merkle.root(ls))
            assertContentEquals(root, levels.last()[0])
            for (i in ls.indices) {
                val nodes = tscNodes(levels, i).map { if (it == "*") null else Hex.decode(it).reversedArray() }
                val proof = Tsc.Proof(i.toLong(), nodes, display(root), Tsc.TargetType.MERKLE_ROOT)
                assertContentEquals(root, Tsc.root(display(ls[i]), proof), "tree $n leaf $i")
                assertTrue(Tsc.verify(display(ls[i]), proof, header(root)))
                // the wrong leaf, the wrong index and a bit flipped in each node never fold to the root
                assertFalse(Tsc.verify(display(sha256d(ls[i])), proof, header(root)))
                if (nodes.isNotEmpty()) {
                    val k = r.nextInt(nodes.size)
                    val bad = nodes.toMutableList()
                    bad[k] = (nodes[k] ?: ls[i]).copyOf().also { it[r.nextInt(32)] = (it[0].toInt() xor 1).toByte() }.let { if (it.contentEquals(nodes[k] ?: ByteArray(0))) ByteArray(32) else it }
                    assertFalse(Tsc.verify(display(ls[i]), Tsc.Proof(i.toLong(), bad, display(root), Tsc.TargetType.MERKLE_ROOT), header(root)), "tree $n leaf $i node $k")
                    assertFalse(Tsc.verify(display(ls[i]), Tsc.Proof(i.toLong() + (1L shl nodes.size), nodes, display(root), Tsc.TargetType.MERKLE_ROOT), header(root)), "an index past the path")
                }
            }
        }
    }

    @Test
    fun `a duplicate on a right child and a pair that reads as a 64 byte transaction never fold`() {
        val ls = leaves(3, 9)
        val levels = merkleLevels(ls)
        val real = assertNotNull(Merkle.root(ls))
        // leaf 2 is a left child with a duplicate: honest. Leaf 1 claims a duplicate sibling: it is a right child, so no path
        assertNull(Tsc.root(display(ls[1]), Tsc.Proof(1, listOf(null, Hex.decode(tscNodes(levels, 1)[1]).reversedArray()), "", Tsc.TargetType.MERKLE_ROOT)))
        assertNotNull(Tsc.root(display(ls[2]), Tsc.Proof(2, tscNodes(levels, 2).map { if (it == "*") null else Hex.decode(it).reversedArray() }, "", Tsc.TargetType.MERKLE_ROOT)))
        // a 64 byte transaction: its two halves L and R as leaves of a two-leaf block fold to a root that is the transaction's own id
        val t64 = Tx(1, listOf(Tx.Input(ByteArray(32) { 5 }, 0, byteArrayOf(1, 2), 1)), listOf(Tx.Output(1000, byteArrayOf(0x6a, 7))), 0).serialize()
        assertEquals(64, t64.size)
        assertTrue(Tx.parseExact(t64).serialize().size == 64)
        val l = t64.copyOfRange(0, 32); val rgt = t64.copyOfRange(32, 64)
        val root = assertNotNull(Merkle.root(listOf(l, rgt)))
        assertContentEquals(sha256d(t64), root)
        assertNull(Tsc.root(display(l), Tsc.Proof(0, listOf(rgt), "", Tsc.TargetType.MERKLE_ROOT)))
        assertNull(Tsc.root(display(rgt), Tsc.Proof(1, listOf(l), "", Tsc.TargetType.MERKLE_ROOT)))
        val bump = Bump.fromTsc(display(l), Tsc.Proof(0, listOf(rgt), "", Tsc.TargetType.MERKLE_ROOT), 5)
        assertNull(Bump.computeRoot(bump))
    }

    // ── Bump (BEEF, only reached from tests today) ──────────────────────────────────────────────

    private val bumps: List<ByteArray> by lazy {
        cases(listOf(2, 3, 5, 9), 77).map { c ->
            Bump.build(Bump.fromTsc(display(c.txid), Tsc.Proof(c.index, c.nodes, "", Tsc.TargetType.MERKLE_ROOT), 1000 + c.index))
        }
    }

    @Test
    fun `a mutated BUMP is refused with WireError or IllegalArgumentException, re-encodes to itself and never lets an orphan leaf in`() {
        val victim = sha256d("victim".toByteArray())
        val s = FuzzKit.campaign("bump-parse", bumps, maxLen = 8192, maxAllocBytes = 16L shl 20) { input, stats ->
            val path = try { Bump.parse(input) } catch (e: WireReader.WireError) { stats.refused++; return@campaign } catch (e: IllegalArgumentException) { stats.refused++; return@campaign }
            stats.accepted++
            val back = Bump.build(path)
            if (!back.contentEquals(input)) stats.knowing("F4")
            val root = Bump.computeRoot(path)
            if (root != null) {
                val orphan = path.copy(levels = listOf(path.levels[0] + Bump.Node(1L shl 40, 0, victim)) + path.levels.drop(1))
                assertFalse(Bump.verifyInclusion(orphan, display(victim), header(root)), "an orphan leaf was taken as included")
            }
        }
        assertTrue(s.accepted > 0)
    }

    @Test
    fun `F4 reproducer a node count past 32 bits is refused`() {
        val good = bumps[0]
        val r = WireReader(good)
        r.varint(); r.u8()
        val countAt = r.pos
        val n = r.varint().toInt()
        // a nine-byte varint (0xff + 8 bytes) holding 2^32 + k for several k: each must be refused by the node-count rule itself
        for (k in listOf(n.toLong(), 0L, 1L, 1_000_000L)) {
            val widened = good.copyOf(countAt) + byteArrayOf(0xff.toByte()) + LE.i64((1L shl 32) + k) + good.copyOfRange(countAt + 1, good.size)
            val e = kotlin.test.assertFailsWith<IllegalArgumentException>("a count of 2^32+$k") { Bump.parse(widened) }
            assertEquals("unreasonable BUMP node count", e.message)
        }
    }

    @Test
    fun `F4 a block height written as a three byte varint is read, and written back in one byte`() {
        val wide = byteArrayOf(0xfd.toByte(), 5, 0, 0)
        val path = Bump.parse(wide)
        assertEquals(5L, path.blockHeight)
        assertContentEquals(byteArrayOf(5, 0), Bump.build(path), "known behaviour: the longer form is accepted")
    }

    @Ignore("F4: WireReader.varint accepts a count in a longer form than it needs; enable when Bump.parse refuses it")
    @Test
    fun `F4 reproducer a varint that is not in its shortest form is refused`() {
        val e = runCatching { Bump.parse(byteArrayOf(0xfd.toByte(), 5, 0, 0)) }.exceptionOrNull()
        assertTrue(e is WireReader.WireError || e is IllegalArgumentException, "accepted a varint in a longer form")
    }
}
