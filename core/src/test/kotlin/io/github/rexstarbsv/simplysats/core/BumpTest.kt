// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * BRC-74 BUMP parsing + folding, pinned to REAL BUMPs (folded roots computed by an independent
 * implementation), including the block-170 Satoshi→Hal proof whose root ties to the header vector.
 * Also the orphan-leaf attack: membership must never be mistaken for genuine inclusion.
 */
class BumpTest {

    private val vectors: Map<String, Any?> = loadVectors()

    @Suppress("UNCHECKED_CAST")
    private fun proofs(): List<Map<String, Any?>> =
        (vectors["bump"] as Map<String, Any?>)["proofs"] as List<Map<String, Any?>>

    private fun proof(name: String) = proofs().first { (it["name"] as String).startsWith(name) }

    private fun block170Header(): BlockHeader {
        @Suppress("UNCHECKED_CAST")
        val hex = ((vectors["merkle"] as Map<String, Any?>)["block170"] as Map<String, Any?>)["header_hex"] as String
        return BlockHeader.fromHex(hex)
    }

    // ── real BUMPs fold to their canonical roots ─────────────────────────────────────────────────

    @Test
    fun every_real_bump_folds_to_its_canonical_root() {
        for (p in proofs()) {
            val bump = Bump.parse(Hex.decode(p["bump_hex"] as String))
            assertEquals((p["tree_height"] as Number).toInt(), bump.treeHeight)
            assertEquals((p["block_height"] as Number).toLong(), bump.blockHeight)
            assertEquals(p["root"], Bump.computeRoot(bump)?.reversedArray()?.let(Hex::encode), "root for ${p["name"]}")
        }
    }

    @Test
    fun the_deep_trees_parse_and_fold() {
        // tree heights 7 and 12 exercise real multi-level folding, not just the shallow block-170 case.
        for (name in listOf("4e0bc8e1", "dc3e3d87")) {
            val p = proof(name)
            val bump = Bump.parse(Hex.decode(p["bump_hex"] as String))
            assertTrue(bump.treeHeight >= 7)
            assertEquals(p["root"], Bump.computeRoot(bump)?.reversedArray()?.let(Hex::encode))
        }
    }

    // ── the block-170 proof ties to the header chain ─────────────────────────────────────────────

    @Test
    fun the_hal_bump_folds_to_the_block_170_header_and_proves_the_tx() {
        val bump = Bump.parse(Hex.decode(proof("f4184fc5")["bump_hex"] as String))
        val txid = (vectors["bump"] as Map<*, *>)["hal_txid"] as String
        assertTrue(Bump.foldsToHeader(bump, block170Header()))
        assertTrue(Bump.bindsToRoot(bump, txid))
        assertTrue(Bump.verifyInclusion(bump, txid, block170Header()))
    }

    // ── fail-closed ──────────────────────────────────────────────────────────────────────────────

    @Test
    fun a_tx_not_in_the_bump_is_not_proven() {
        val bump = Bump.parse(Hex.decode(proof("f4184fc5")["bump_hex"] as String))
        val notThere = "00".repeat(32)
        assertFalse(Bump.bindsToRoot(bump, notThere))
        assertFalse(Bump.verifyInclusion(bump, notThere, block170Header()))
    }

    @Test
    fun a_real_proof_does_not_verify_against_a_different_block() {
        @Suppress("UNCHECKED_CAST")
        val genesis = BlockHeader.fromHex(
            ((vectors["headers"] as Map<String, Any?>)["headers"] as List<Map<String, Any?>>)
                .first()["hex"] as String)
        val bump = Bump.parse(Hex.decode(proof("f4184fc5")["bump_hex"] as String))
        val txid = (vectors["bump"] as Map<*, *>)["hal_txid"] as String
        assertFalse(Bump.verifyInclusion(bump, txid, genesis))
    }

    @Test
    fun an_orphan_leaf_appended_to_a_real_bump_does_not_bind() {
        // The attack: take a genuine BUMP, append the victim txid as an extra level-0 node whose
        // sibling is absent. The victim is a level-0 leaf but it must not BIND — the fold
        // drops it, so perturbing it leaves the root unchanged.
        val real = Bump.parse(Hex.decode(proof("f4184fc5")["bump_hex"] as String))
        val victim = "11".repeat(32)
        val victimInternal = Hex.decode(victim).reversedArray()
        // a high offset with no sibling in the level → dropped by the fold
        val orphan = Bump.Node(offset = 999, flags = 0x02, hash = victimInternal)
        val tampered = real.copy(levels = listOf(real.levels[0] + orphan) + real.levels.drop(1))
        assertFalse(Bump.bindsToRoot(tampered, victim), "but it must NOT bind — it is an orphan")
        assertFalse(Bump.verifyInclusion(tampered, victim, block170Header()))
    }

    @Test
    fun a_truncated_bump_is_refused() {
        val full = Hex.decode(proof("f4184fc5")["bump_hex"] as String)
        var threw = false
        try { Bump.parse(full.copyOfRange(0, full.size - 5)) } catch (e: Exception) { threw = true }
        assertTrue(threw)
    }

    // ── BRC-74 strictness ────────────────────────────────────────────────────────────────────────

    @Test
    fun the_tree_height_is_one_byte_at_most_64() {
        val full = Hex.decode(proof("f4184fc5")["bump_hex"] as String)
        assertEquals(1, full[1].toInt())
        // `fd 01 00` is 1 as a varint, but the field is one byte, and 0xfd is no tree height.
        assertFailsWith<IllegalArgumentException> {
            Bump.parse(byteArrayOf(full[0], 0xfd.toByte(), 0x01, 0x00) + full.copyOfRange(2, full.size))
        }
        assertFailsWith<IllegalArgumentException> { Bump.parse(byteArrayOf(full[0], 65) + full.copyOfRange(2, full.size)) }
    }

    @Test
    fun a_path_whose_declared_levels_end_early_does_not_fold() {
        // The real 7-level proof with its top two levels' nodes taken away: the fold has a lone node
        // at level 5, and a 7-level tree's root is two levels further up.
        val real = Bump.parse(Hex.decode(proof("4e0bc8e1")["bump_hex"] as String))
        assertNull(Bump.computeRoot(real.copy(levels = real.levels.take(5) + listOf(emptyList(), emptyList()))))
        // A lone leaf in a one-level tree folds only at offset 0: a coinbase-only block, whose root is
        // that txid (the form common SDKs write). Anywhere else it has no sibling to fold with.
        val lone = real.levels[0][0].copy(offset = 0)
        assertContentEquals(lone.hash, Bump.computeRoot(Bump.Path(170, 1, listOf(listOf(lone)))))
        assertNull(Bump.computeRoot(Bump.Path(170, 1, listOf(listOf(lone.copy(offset = 1))))))
        assertNull(Bump.computeRoot(Bump.Path(170, 1, listOf(listOf(lone.copy(hash = null, flags = 0x01))))))
        // Levels that do not match the declared height do not fold.
        assertNull(Bump.computeRoot(real.copy(levels = real.levels.dropLast(1))))
    }

    @Test
    fun the_fold_must_end_at_the_roots_own_offset() {
        // Block 170's two leaves moved to offsets 2 and 3: they still pair, but end at offset 1 of a
        // one-level tree, which is not the root's place.
        val real = Bump.parse(Hex.decode(proof("f4184fc5")["bump_hex"] as String))
        val txid = (vectors["bump"] as Map<*, *>)["hal_txid"] as String
        val moved = real.copy(levels = listOf(real.levels[0].map { it.copy(offset = it.offset + 2) }))
        assertNull(Bump.computeRoot(moved))
        assertFalse(Bump.verifyInclusion(moved, txid, block170Header()))
    }

    @Test
    fun a_pair_that_reads_as_a_whole_transaction_does_not_fold() {
        // 64 bytes laid out as a transaction: version, 1 input (36-byte outpoint, a 4-byte script,
        // sequence), 1 output (value, empty script), lock time. As two 32-byte halves of a Merkle
        // pair they would let a fake leaf below them fold to a real root.
        val tx = Hex.decode("01000000" + "01" + "11".repeat(36) + "04" + "51515151" + "ffffffff" +
            "01" + "0000000000000000" + "00" + "00000000")
        assertEquals(64, tx.size)
        assertTrue(Tx.readsAsWhole(tx))
        val left = Bump.Node(0L, 0x02, tx.copyOfRange(0, 32))
        val right = Bump.Node(1L, 0x00, tx.copyOfRange(32, 64))
        assertNull(Bump.computeRoot(Bump.Path(1, 1, listOf(listOf(left, right)))))
    }

    // ── plumbing ─────────────────────────────────────────────────────────────────────────────────

    private fun loadVectors(): Map<String, Any?> {
        val text = this::class.java.getResourceAsStream("/vectors.json")!!
            .readBytes().toString(Charsets.UTF_8)
        @Suppress("UNCHECKED_CAST")
        return JsonReader.parseObject(text)
    }
}
