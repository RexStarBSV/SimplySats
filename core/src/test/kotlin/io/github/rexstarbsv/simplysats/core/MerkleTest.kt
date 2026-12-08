// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MerkleTest {

    private fun internal(display: String) = Hex.decode(display).reversedArray()
    private fun display(b: ByteArray) = Hex.encode(b.reversedArray())

    private val vectors: Map<String, Any?> = JsonReader.parseObject(
        this::class.java.getResourceAsStream("/vectors.json")!!.readBytes().toString(Charsets.UTF_8))

    @Suppress("UNCHECKED_CAST")
    private val merkle = vectors["merkle"] as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun obj(m: Map<String, Any?>, k: String) = m[k] as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun strs(m: Map<String, Any?>, k: String) = m[k] as List<String>

    @Test
    fun block_170_both_proofs_fold_to_its_root_and_so_does_the_whole_tree() {
        val b = obj(merkle, "block170")
        val root = b["merkleroot"] as String
        for (name in listOf("proof_hal", "proof_coinbase")) {
            val p = obj(b, name)
            val folded = Merkle.fold(internal(p["txid"] as String), (p["pos"] as Long), strs(p, "siblings").map(::internal))
            assertEquals(root, display(folded!!), name)
        }
        val leaves = listOf(internal(b["coinbase_txid"] as String), internal(b["hal_txid"] as String))
        assertEquals(root, display(Merkle.root(leaves)!!))
    }

    @Test
    fun the_synthetic_four_leaf_tree_folds_at_its_target() {
        val s = obj(merkle, "synthetic4")
        val leaves = strs(s, "leaves").map(::internal)
        assertEquals(s["root"], display(Merkle.root(leaves)!!))
        val idx = s["target_index"] as Long
        val folded = Merkle.fold(leaves[idx.toInt()], idx, strs(s, "siblings").map(::internal))
        assertEquals(s["root"], display(folded!!))
    }

    @Test
    fun an_odd_level_pairs_its_last_node_with_itself() {
        val a = Merkle.sha256d(byteArrayOf(1)); val b = Merkle.sha256d(byteArrayOf(2)); val c = Merkle.sha256d(byteArrayOf(3))
        val want = Merkle.sha256d(Merkle.sha256d(a + b) + Merkle.sha256d(c + c))
        assertContentEquals(want, Merkle.root(listOf(a, b, c)))
        // c at index 2: its first sibling is itself (a duplicate), the second is the left subtree.
        assertContentEquals(want, Merkle.fold(c, 2, listOf(null, Merkle.sha256d(a + b))))
        assertContentEquals(a, Merkle.root(listOf(a)))
        assertNull(Merkle.root(emptyList()))
    }

    @Test
    fun a_path_that_cannot_be_one_does_not_fold() {
        val a = Merkle.sha256d(byteArrayOf(1))
        assertNull(Merkle.fold(a, 1, listOf(null)), "a duplicate on a right child")
        assertNull(Merkle.fold(a, 2, listOf(a)), "an index past the path")
    }
}
