// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.scale

import java.security.MessageDigest
import java.util.TreeSet

/**
 * A block's merkle tree of [leafCount] transactions of which only the [placed] ones are built. A node whose subtree holds
 * no placed leaf is a stand-in value from [prf] (a subtree nobody built); every other node is the real double SHA-256 of
 * its two children. A client that checks one path to the root cannot tell the two apart. It shares no code with the app's
 * Merkle or Tsc: the level sizes and the odd-level rule (a missing right sibling is the node itself) are written out here.
 */
class SparseMerkle(val leafCount: Long, placed: Map<Long, ByteArray>, private val prf: (level: Int, index: Long) -> ByteArray) {
    private val leaves = HashMap(placed)
    private val positions = TreeSet(placed.keys)
    private val memo = HashMap<Pair<Int, Long>, ByteArray>()
    private val sizes = ArrayList<Long>()

    init {
        require(leafCount >= 1) { "a block holds at least one transaction" }
        require(leaves.keys.all { it in 0 until leafCount }) { "a placed leaf is inside the block" }
        require(leaves.values.all { it.size == 32 }) { "a leaf is 32 bytes" }
        var n = leafCount
        sizes.add(n)
        while (n > 1) { n = (n + 1) / 2; sizes.add(n) }
    }

    /** The levels above the leaves: a path has this many siblings. */
    val depth: Int get() = sizes.size - 1

    fun root(): ByteArray = node(depth, 0)

    /** The siblings from the leaf at [pos] up, as the server sends them (internal byte order); a duplicate is the node itself. */
    fun branch(pos: Long): List<ByteArray> {
        require(pos in 0 until leafCount) { "a position inside the block" }
        return (0 until depth).map { level ->
            val index = pos shr level
            val sibling = index xor 1L
            node(level, if (sibling < sizes[level]) sibling else index)
        }
    }

    private fun node(level: Int, index: Long): ByteArray {
        memo[level to index]?.let { return it }
        val lo = index shl level
        val hi = ((index + 1) shl level) - 1
        val built = positions.ceiling(lo)?.let { it <= hi } ?: false
        val value = when {
            level == 0 -> leaves[index] ?: prf(0, index)
            !built -> prf(level, index)
            else -> {
                val left = node(level - 1, 2 * index)
                val right = if (2 * index + 1 < sizes[level - 1]) node(level - 1, 2 * index + 1) else left
                sha256d(left + right)
            }
        }
        memo[level to index] = value
        return value
    }

    companion object {
        fun sha256d(b: ByteArray): ByteArray {
            val md = MessageDigest.getInstance("SHA-256")
            return md.digest(md.digest(b))
        }

        /** Stand-in nodes: one real SHA-256 over the seed and the node's place. */
        fun prf(seed: Long, tag: Long): (Int, Long) -> ByteArray = { level, index ->
            MessageDigest.getInstance("SHA-256").digest("scale/$seed/$tag/$level/$index".toByteArray())
        }
    }
}
