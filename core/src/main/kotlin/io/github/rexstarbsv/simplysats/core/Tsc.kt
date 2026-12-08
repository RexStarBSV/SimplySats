// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.security.MessageDigest

/**
 * A TSC merkle proof (BRC-10, the "Merkle Proof Standard"): the path from a leaf to a block's merkle root, as
 * [Proof]:
 *  - `target` is the block's hash unless the target type says `header` (the 80 bytes) or `merkleRoot`;
 *  - `nodes` are the siblings from the leaf up, in internal byte order;
 *    at level i the sibling is on the LEFT exactly when bit i of `index` is set;
 *  - a null node is a duplicated node: an odd level pairs its last entry with itself, so the sibling is the
 *    hash the fold has reached AT THAT LEVEL.
 * A proof that cannot be a path is refused by [root]: a duplicate on a right child (a right child's sibling is
 * always a node of its own), an index past what the path reaches, or a level whose two 64 bytes read
 * as a transaction. A 64-byte transaction and an inner node of the tree hash alike, so a mined
 * 64-byte transaction would otherwise let a path "prove" a txid that is half of it (the
 * CVE-2017-12842 class); an honest inner pair reads as a transaction
 * about once in 2^40. It counts only through [verify]: folded from OUR txid, to the merkle root of a
 * header the [HeaderStore] holds, and naming that header. The index serves the fold and nothing else.
 */
object Tsc {

    enum class TargetType { HASH, HEADER, MERKLE_ROOT }

    /** [index]: the position in the block, an unsigned 64-bit number held in a Long (bit 63 may be set; only shifts and masks read it).
     *  [nodes]: each sibling in INTERNAL byte order, or null for `"*"`. */
    class Proof(val index: Long, val nodes: List<ByteArray?>, val target: String, val targetType: TargetType)

    /** The most levels a block's tree can have (2^64 transactions). */
    const val MAX_LEVELS = 64

    /**
     * The merkle root (INTERNAL order) [proof] folds to from [txid] (display hex), or null when it
     * cannot be a path: a duplicate on a right child, or an index past the path's reach.
     */
    fun root(txid: String, proof: Proof): ByteArray? {
        if (proof.nodes.size > MAX_LEVELS) return null
        var hash = Hex.decode(txid).reversedArray()
        var index = proof.index
        for (node in proof.nodes) {
            val right = (index and 1L) == 1L                   // our node is the right child here
            val sibling = node ?: if (right) return null else hash
            val pair = if (right) sibling + hash else hash + sibling
            if (readsAsTransaction(pair)) return null
            hash = sha256d(pair)
            index = index ushr 1
        }
        return if (index == 0L) hash else null
    }

    /**
     * Whether [pair] would read as a whole transaction; one consensus could take must not be an inner
     * node. Lenient about a count written longer than it needs ([Tx.readsAsWhole]).
     */
    private fun readsAsTransaction(pair: ByteArray): Boolean = Tx.readsAsWhole(pair)

    /** True when [proof] puts [txid] in [header]: its fold is that header's merkle root, and its target names it.
     *  A txid alone: a caller holding the bytes refuses a 64-byte transaction ([Tx.MERKLE_AMBIGUOUS_SIZE]). */
    fun verify(txid: String, proof: Proof, header: BlockHeader): Boolean {
        val folded = root(txid, proof) ?: return false
        if (!folded.contentEquals(header.merkleRoot)) return false
        return when (proof.targetType) {
            TargetType.HASH -> proof.target == header.hashHex()
            TargetType.HEADER -> proof.target == Hex.encode(header.raw)
            TargetType.MERKLE_ROOT -> proof.target == Hex.encode(folded.reversedArray())
        }
    }

    private fun sha256d(b: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(md.digest(b))
    }
}
