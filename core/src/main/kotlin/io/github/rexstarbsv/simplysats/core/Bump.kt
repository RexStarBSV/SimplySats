// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.security.MessageDigest

/**
 * BRC-74 BUMP (BSV Unified Merkle Path), the standard binary merkle proof carried inside BEEF and
 * served by ARC. Parses the path and folds it to a merkle root.
 *
 * Wire (all varints little-endian): block height, tree height (level count), then per level a node
 * count and per node an offset, a flags byte (0x01 = DUPLICATE working hash, no hash follows; 0x02 =
 * client txid), and 32 hash bytes UNLESS duplicate. Node hashes are stored INTERNAL (little-endian);
 * [computeRoot] returns internal order (a header's bytes 36..68).
 *
 * INCLUSION is not membership. A BUMP that folds to a real root can have a victim txid appended as an
 * orphan level-0 node whose sibling is absent, the fold silently drops it, so a bare leaf match passes for a
 * tx not in the block. [bindsToRoot] defeats that by perturbing the leaf and refolding: if the root
 * doesn't change, the leaf never participated. [verifyInclusion] = binds-to-root AND root == a header
 * the [HeaderStore] accepted.
 */
object Bump {

    data class Node(val offset: Long, val flags: Int, val hash: ByteArray?)
    data class Path(val blockHeight: Long, val treeHeight: Int, val levels: List<List<Node>>)

    // ── parse ────────────────────────────────────────────────────────────────────────────────────

    fun parse(bytes: ByteArray): Path = parse(WireReader(bytes))

    /** Parse a BUMP from a shared reader (advancing it), used when walking a BEEF envelope. */
    fun parse(r: WireReader): Path {
        val blockHeight = r.varint()
        // BRC-74: the tree height is ONE byte (not a varint, which would let `fd 05 00` pass as 5), at most 64.
        val treeHeight = r.u8()
        require(treeHeight in 0..64) { "unreasonable BUMP tree height $treeHeight" }
        val levels = ArrayList<List<Node>>(treeHeight)
        repeat(treeHeight) {
            val count = r.varint()
            require(count in 0..1_000_000L) { "unreasonable BUMP node count" }
            val n = count.toInt()
            val nodes = ArrayList<Node>(n)
            repeat(n) {
                val offset = r.varint()
                val flags = r.u8()
                val hash = if (flags and 0x01 != 0) null else r.bytes(32)
                nodes.add(Node(offset, flags, hash))
            }
            levels.add(nodes)
        }
        return Path(blockHeight, treeHeight, levels)
    }

    // ── build (the inverse of parse) ───────────────────────────────────────────────────────────────

    /** Serialize a BUMP back to its BRC-74 wire form, the exact inverse of [parse]. */
    fun build(path: Path): ByteArray {
        require(path.levels.size == path.treeHeight) { "BUMP levels must match treeHeight" }
        require(path.treeHeight in 0..64) { "a BUMP tree height is one byte, at most 64" }
        val out = java.io.ByteArrayOutputStream()
        out.write(LE.varint(path.blockHeight))
        out.write(path.treeHeight)
        for (level in path.levels) {
            out.write(LE.varint(level.size.toLong()))
            for (node in level) {
                out.write(LE.varint(node.offset))
                out.write(node.flags and 0xff)
                if (node.flags and 0x01 == 0) {
                    val h = node.hash ?: error("a non-duplicate BUMP node must carry a hash")
                    require(h.size == 32) { "a BUMP hash must be 32 bytes" }
                    out.write(h)
                }
            }
        }
        return out.toByteArray()
    }

    /**
     * Convert a TSC merkle proof for [txidDisplay] at [blockHeight] into an equivalent BUMP, the proof
     * form a BEEF carries. The result folds to the SAME merkle root as [Tsc.root], so a receiver checks
     * the same inclusion. Level 0 declares the subject's own leaf plus its sibling; each higher level
     * declares the one sibling the fold needs. A null TSC node (a "*" duplicate) becomes a duplicate
     * BUMP node. Requires a real path (at least one sibling); a single-tx block is not supported.
     */
    fun fromTsc(txidDisplay: String, proof: Tsc.Proof, blockHeight: Long): Path {
        require(proof.nodes.isNotEmpty()) { "a BUMP needs at least one proof node" }
        require(proof.nodes.size <= 64) { "a BUMP tree is at most 64 levels" }
        val index = proof.index
        val txidInternal = Hex.decode(txidDisplay).reversedArray()
        val levels = ArrayList<List<Node>>(proof.nodes.size)
        proof.nodes.forEachIndexed { i, node ->
            val siblingOffset = (index ushr i) xor 1L
            val sibling = if (node == null) Node(siblingOffset, 0x01, null)   // "*" duplicate: sibling is self
            else Node(siblingOffset, 0x00, node)
            // Level 0 also declares the subject tx's own leaf (flag 0x02 = client txid).
            levels.add(if (i == 0) listOf(Node(index, 0x02, txidInternal), sibling) else listOf(sibling))
        }
        return Path(blockHeight, proof.nodes.size, levels)
    }

    // ── fold ─────────────────────────────────────────────────────────────────────────────────────

    /**
     * The folded merkle root in INTERNAL (little-endian) order, or null if the BUMP does not fold.
     * BRC-74 strictly: exactly [Path.treeHeight] levels are folded, the txids at level 0, and the fold
     * must end at offset 0, the root's own place. A path whose declared nodes end before the top does
     * not fold (it used to stop at the first lone node and call that the root, so the tree height it
     * declared was never held to).
     */
    fun computeRoot(bump: Path): ByteArray? {
        if (bump.treeHeight !in 1..64 || bump.levels.size != bump.treeHeight) return null
        // A block holding only its coinbase: its Merkle root IS that txid. Common SDKs write it
        // as tree height 1 with one hash-carrying leaf at offset 0 and no sibling, so take exactly that
        // form. Safe: in a bigger block only the 64 bytes of the root's two children hash to the root,
        // and callers that anchor bytes refuse a 64-byte transaction first.
        if (bump.treeHeight == 1) {
            val only = bump.levels[0].singleOrNull()
            if (only != null && only.offset == 0L && only.hash != null) return only.hash
        }
        var working = HashMap<Long, ByteArray>()
        for (level in bump.levels) {
            // Carry declared hashes, but never over one we computed ourselves (our fold is authoritative).
            for (node in level) if (node.hash != null) working.putIfAbsent(node.offset, node.hash)
            // A DUPLICATE node repeats its sibling's working hash.
            for (node in level) if (node.hash == null && node.flags and 0x01 != 0) {
                working[node.offset xor 1L]?.let { working[node.offset] = it }
            }
            val next = HashMap<Long, ByteArray>()
            for ((offset, h) in working) {
                val sib = working[offset xor 1L] ?: continue
                val pair = if ((offset and 1L) == 0L) h + sib else sib + h
                // A pair that reads as a whole transaction could be a 64-byte transaction posing as an
                // inner node, so a fake leaf below it folds to the real root (CVE-2017-12842 class).
                if (Tx.readsAsWhole(pair)) return null
                next[offset ushr 1] = sha256d(pair)
            }
            working = next
        }
        return if (working.size == 1) working[0L] else null
    }

    // ── inclusion ────────────────────────────────────────────────────────────────────────────────

    /** True iff the BUMP folds to [header]'s merkle root (that SOME tx is in that block). */
    fun foldsToHeader(bump: Path, header: BlockHeader): Boolean =
        computeRoot(bump)?.contentEquals(header.merkleRoot) ?: false

    /**
     * True iff [displayTxid] is a level-0 leaf that ACTUALLY folds into the root, perturb the leaf and
     * refold; if the root is unchanged the leaf never participated (an orphan), so it is not in the tree.
     */
    fun bindsToRoot(bump: Path, displayTxid: String): Boolean {
        if (bump.levels.isEmpty()) return false
        val want = internal(displayTxid) ?: return false
        val idxs = bump.levels[0].indices.filter {
            bump.levels[0][it].hash?.contentEquals(want) == true
        }
        if (idxs.isEmpty()) return false
        val root1 = computeRoot(bump) ?: return false
        val perturbed = bump.levels[0].mapIndexed { i, node ->
            if (i in idxs && node.hash != null) {
                node.copy(hash = node.hash.copyOf().also { it[0] = (it[0].toInt() xor 0xFF).toByte() })
            } else {
                node
            }
        }
        val root2 = computeRoot(bump.copy(levels = listOf(perturbed) + bump.levels.drop(1)))
            ?: return false
        return !root2.contentEquals(root1)
    }

    /**
     * The full SPV inclusion check: [displayTxid] genuinely folds into a root that equals [header]'s
     * merkle root. Pass a header the [HeaderStore] has accepted; a true result means "this tx is in
     * that PoW-backed block," learned locally, never asking anyone. It sees a txid only: a caller that
     * anchors a transaction's BYTES refuses a 64-byte one first ([Tx.MERKLE_AMBIGUOUS_SIZE], the
     * 64-byte leaf), since its txid may be an inner node this path folds up from.
     */
    fun verifyInclusion(bump: Path, displayTxid: String, header: BlockHeader): Boolean =
        bindsToRoot(bump, displayTxid) && foldsToHeader(bump, header)

    // ── helpers ──────────────────────────────────────────────────────────────────────────────────

    private fun internal(displayTxid: String): ByteArray? =
        try { Hex.decode(displayTxid).reversedArray() } catch (e: Exception) { null }

    private fun sha256d(b: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(md.digest(b))
    }
}
