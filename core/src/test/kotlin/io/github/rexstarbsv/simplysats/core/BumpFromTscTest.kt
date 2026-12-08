// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

/**
 * Converting a coin's TSC proof to a BUMP (for a sent payment's BEEF). The correctness property: the
 * converted BUMP folds to the SAME merkle root as the TSC proof, so a receiver verifies the same
 * inclusion. Checked against [Tsc.root] directly, so it needs no external vector.
 */
class BumpFromTscTest {

    private fun h(seed: Int) = ByteArray(32) { (seed + it).toByte() }
    private fun displayOf(internal: ByteArray) = Hex.encode(internal.reversedArray())
    private fun proof(index: Long, nodes: List<ByteArray?>) =
        Tsc.Proof(index, nodes, "00".repeat(32), Tsc.TargetType.HASH)   // target is unused by root()

    @Test
    fun a_converted_bump_folds_to_the_same_root_as_the_proof() {
        val txid = displayOf(h(1))
        val p = proof(5, listOf(h(10), h(20), h(30)))   // index 0b101, three real siblings
        val expected = Tsc.root(txid, p)
        assertNotNull(expected, "precondition: the proof folds")
        val bump = Bump.fromTsc(txid, p, blockHeight = 700_000L)
        assertEquals(3, bump.treeHeight)
        assertEquals(700_000L, bump.blockHeight)
        assertContentEquals(expected, Bump.computeRoot(bump), "the BUMP must fold to the TSC root")
    }

    @Test
    fun a_duplicate_star_node_converts_and_folds_the_same() {
        val txid = displayOf(h(2))
        // index 0 is a left child at level 0, so a "*" duplicate sibling (null) is a valid path.
        val p = proof(0, listOf(null, h(40)))
        val expected = Tsc.root(txid, p)
        assertNotNull(expected)
        assertContentEquals(expected, Bump.computeRoot(Bump.fromTsc(txid, p, 1L)))
    }

    @Test
    fun an_empty_proof_is_rejected() {
        assertFailsWith<IllegalArgumentException> { Bump.fromTsc(displayOf(h(3)), proof(0, emptyList()), 1L) }
    }
}
