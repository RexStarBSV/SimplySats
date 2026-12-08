// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The 64-byte leaf (the CVE-2017-12842 class). A header does not say how tall its block's tree is, so
 * 64 bytes that are two sibling nodes L ‖ R hash to their parent, a real inner node, and a path from
 * that node folds to the real root. A path alone is fooled by it; every place that anchors a
 * transaction's bytes must refuse a 64-byte transaction ([Tx.MERKLE_AMBIGUOUS_SIZE]), while a normal
 * transaction in the same tree still passes.
 */
class MerkleLeaf64Test {

    private fun display(internal: ByteArray) = Hex.encode(internal.reversedArray())
    private fun headerWithRoot(root: ByteArray) = BlockHeader(ByteArray(80).also { System.arraycopy(root, 0, it, 36, 32) })

    /** A one-level BUMP that treats [node] (at [offset]) as a leaf beside its real sibling [sibling]. */
    private fun shortPath(node: ByteArray, offset: Long, sibling: ByteArray) = Bump.Path(900_000L, 1,
        listOf(listOf(Bump.Node(offset, 0x02, node), Bump.Node(offset xor 1L, 0x00, sibling))))

    // A synthetic block of eight: a normal transaction first, then seven made-up txids.
    private val normal = payment(1, listOf(byteArrayOf(0x51) to 5_000L))
    private val levels = merkleLevels(listOf(sha256d(normal.serialize())) +
        (1 until 8).map { sha256d(byteArrayOf(it.toByte(), 64)) })
    private val root = levels.last()[0]
    private val header = headerWithRoot(root)

    @Test
    fun `two real inner nodes as a 64-byte transaction fold to the root, and are refused`() {
        // T = two sibling inner nodes at level 1; its "txid" is their parent at level 2.
        val t = levels[1][2] + levels[1][3]
        assertEquals(64, t.size)
        val txid = display(sha256d(t))
        assertEquals(display(levels[2][1]), txid)
        val bump = shortPath(levels[2][1], 1L, levels[2][0])
        // The path alone is fooled: it folds to the block's real root and "proves" the txid.
        assertContentEquals(root, Bump.computeRoot(bump))
        assertTrue(Bump.verifyInclusion(bump, txid, header))
        // Anchoring the bytes refuses it.
        val env = Beef.Envelope(Beef.MAGIC_V1, listOf(bump), listOf(Beef.Entry(t, txid, 0)))
        assertFalse(Beef.verifyTxInclusion(env, txid, header))
    }

    @Test
    fun `a normal transaction in the same tree still verifies`() {
        val txid = normal.txidHex()
        val proof = tscProof(tscJson(txid, 0, tscNodes(levels, 0), header.hashHex()))
        assertTrue(Tsc.verify(txid, proof, header))
        val bump = Bump.fromTsc(txid, proof, 900_000L)
        assertEquals(3, bump.treeHeight)
        val env = Beef.Envelope(Beef.MAGIC_V1, listOf(bump), listOf(Beef.Entry(normal.serialize(), txid, 0)))
        assertTrue(Beef.verifyTxInclusion(env, txid, header))
    }
}
