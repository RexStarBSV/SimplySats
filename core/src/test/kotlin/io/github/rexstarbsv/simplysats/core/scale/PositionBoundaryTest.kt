// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.scale

import io.github.rexstarbsv.simplysats.core.Bump
import io.github.rexstarbsv.simplysats.core.Chain
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Merkle
import io.github.rexstarbsv.simplysats.core.Tsc
import java.util.SplittableRandom
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The position of a transaction in its block is an unsigned 64-bit number (TSC index; BRC-74 offsets are varints up to 2^64-1)
 * and a tree has at most 64 levels. A path is built with random siblings at each depth, its root is the real fold, and the
 * app's Tsc and Bump verify it at 2^31-1, 2^31, 2^32, 2^63-1 and 2^64-1 (bit 63 set, held in a Long).
 */
class PositionBoundaryTest {
    private val rng = SplittableRandom(61L)
    private fun hash() = ByteArray(32).also { b -> for (i in b.indices) b[i] = rng.nextInt().toByte() }

    private class Case(val txid: String, val leaf: ByteArray, val siblings: List<ByteArray>, val root: ByteArray, val pos: Long)

    private fun case(pos: Long, depth: Int): Case {
        val leaf = hash()
        val siblings = List(depth) { hash() }
        val root = Merkle.fold(leaf, pos, siblings)!!
        return Case(Hex.encode(leaf.reversedArray()), leaf, siblings, root, pos)
    }

    private fun header(root: ByteArray) = Chain.REGTEST.startStore().let { st ->
        val h = VirtualChain.mine(st.tip, root, st.tip.time + 600)
        st.offer(1, listOf(h), h.time + 60); h
    }

    private val positions = listOf(Int.MAX_VALUE.toLong() to 32, (1L shl 31) to 32, (1L shl 32) to 33, Long.MAX_VALUE to 63, -1L to 64)

    @Test
    fun `Tsc verifies at 2^31-1, 2^31, 2^32, 2^63-1 and 2^64-1`() {
        for ((pos, depth) in positions) {
            val c = case(pos, depth)
            val h = header(c.root)
            val proof = Tsc.Proof(pos, c.siblings, h.hashHex(), Tsc.TargetType.HASH)
            assertTrue(Tsc.verify(c.txid, proof, h), "position $pos")
            // the wrong position never folds to the same root
            assertFalse(Tsc.verify(c.txid, Tsc.Proof(pos xor 1L, c.siblings, h.hashHex(), Tsc.TargetType.HASH), h), "flipped $pos")
        }
    }

    @Test
    fun `a position past the path's reach, and 65 levels, are refused`() {
        val c = case(Int.MAX_VALUE.toLong(), 32)
        assertNull(Tsc.root(c.txid, Tsc.Proof(1L shl 32, c.siblings, "", Tsc.TargetType.MERKLE_ROOT)))
        assertNull(Tsc.root(c.txid, Tsc.Proof(-1L, c.siblings, "", Tsc.TargetType.MERKLE_ROOT)))
        assertNull(Tsc.root(c.txid, Tsc.Proof(0L, List(65) { hash() }, "", Tsc.TargetType.MERKLE_ROOT)))
    }

    @Test
    fun `BUMP built from the TSC proof round trips through the wire and folds, at every boundary`() {
        for ((pos, depth) in positions) {
            val c = case(pos, depth)
            val h = header(c.root)
            val path = Bump.fromTsc(c.txid, Tsc.Proof(pos, c.siblings, "", Tsc.TargetType.MERKLE_ROOT), 1)
            val wire = Bump.build(path)
            val back = Bump.parse(wire)
            assertEquals(depth, back.treeHeight)
            assertContentEquals(c.root, Bump.computeRoot(back), "position $pos")
            assertTrue(Bump.verifyInclusion(back, c.txid, h), "position $pos")
            assertContentEquals(wire, Bump.build(back))
        }
    }

    @Test
    fun `BUMP refuses a node count over 2^32 and a tree height of 65`() {
        // height 1, tree height 1, node count 2^32 + 5 (a count that wrapped to 5 would pass the limit)
        val wire = byteArrayOf(1, 1, 0xff.toByte(), 5, 0, 0, 0, 1, 0, 0, 0)
        assertFailsWith<IllegalArgumentException> { Bump.parse(wire) }
        assertFailsWith<IllegalArgumentException> { Bump.parse(byteArrayOf(1, 65)) }
        val c = case(3L, 4)
        assertNotNull(Bump.fromTsc(c.txid, Tsc.Proof(3L, c.siblings, "", Tsc.TargetType.MERKLE_ROOT), 1))
        assertFailsWith<IllegalArgumentException> { Bump.fromTsc(c.txid, Tsc.Proof(3L, List(65) { hash() }, "", Tsc.TargetType.MERKLE_ROOT), 1) }
    }
}
