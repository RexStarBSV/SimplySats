// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.security.MessageDigest

/**
 * Bitcoin's merkle tree, from first principles. A node is the double SHA-256 of its two children joined (left
 * then right); a level with an odd count pairs its last node with itself. Hashes are in internal byte order.
 */
object Merkle {
    fun sha256d(data: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(md.digest(data))
    }

    /**
     * The root reached from [leaf] at position [index] in its level, climbing [siblings] from the bottom. At each
     * level the leaf side is the right child when the low bit of the index is set. A null sibling is a duplicate:
     * the node pairs with itself, which only a left child can do. Returns null for a path that cannot be one
     * (a duplicate on a right child, or an index that reaches past the path).
     */
    fun fold(leaf: ByteArray, index: Long, siblings: List<ByteArray?>): ByteArray? {
        require(leaf.size == 32) { "a hash is 32 bytes" }
        var node = leaf
        var i = index
        for (s in siblings) {
            require(s == null || s.size == 32) { "a hash is 32 bytes" }
            val right = i and 1L == 1L
            val other = s ?: if (right) return null else node
            node = sha256d(if (right) other + node else node + other)
            i = i ushr 1
        }
        return if (i == 0L) node else null
    }

    /** The root of a block's transactions given their txids in block order; null for no transactions. */
    fun root(leaves: List<ByteArray>): ByteArray? {
        if (leaves.isEmpty()) return null
        var level = leaves
        while (level.size > 1) {
            level = (level.indices step 2).map { i ->
                val left = level[i]
                val right = if (i + 1 < level.size) level[i + 1] else left
                sha256d(left + right)
            }
        }
        return level[0]
    }
}
