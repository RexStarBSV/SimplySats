// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.scale

import io.github.rexstarbsv.simplysats.core.BlockHeader
import io.github.rexstarbsv.simplysats.core.Checkpoints
import java.io.ByteArrayOutputStream
import java.util.SplittableRandom
import kotlin.math.ln

/**
 * A seeded regtest chain on the regtest genesis: every header mined for real (about two nonce tries at bits 207fffff),
 * every merkle root the real fold of a [SparseMerkle]. A block's size follows the sustained rate: its interval is drawn
 * Exp([MEAN_INTERVAL] s) and it holds [TX_PER_SECOND] times that many transactions, so the long-block tail appears by itself.
 */
class VirtualChain(val seed: Long) {
    val genesis: BlockHeader = BlockHeader.fromHex(Checkpoints.REGTEST_GENESIS)
    private val rng = SplittableRandom(seed)
    val headers = ArrayList<BlockHeader>().apply { add(genesis) }
    private val trees = HashMap<Int, SparseMerkle>()
    private val counts = HashMap<Int, Long>()

    val tipHeight: Int get() = headers.size - 1

    /** One interval in seconds, Exp(600). */
    fun draw(): Double = -MEAN_INTERVAL * ln(1.0 - rng.nextDouble())

    /** Mines the next block on [tree] (its root), [intervalSeconds] after the last. */
    fun append(tree: SparseMerkle, intervalSeconds: Long = 600): BlockHeader {
        val height = headers.size
        val h = mine(headers.last(), tree.root(), headers.last().time + maxOf(1L, intervalSeconds))
        headers.add(h)
        trees[height] = tree
        counts[height] = tree.leafCount
        return h
    }

    /** A block of [leafCount] transactions with nothing placed: only its header and its size are kept. */
    fun appendEmpty(leafCount: Long, intervalSeconds: Long): BlockHeader {
        val height = headers.size
        val tree = SparseMerkle(leafCount, emptyMap(), SparseMerkle.prf(seed, height.toLong()))
        val h = mine(headers.last(), tree.root(), headers.last().time + maxOf(1L, intervalSeconds))
        headers.add(h)
        counts[height] = leafCount
        return h
    }

    /** [blocks] blocks, each sized by the model; only headers are kept. */
    fun years(blocks: Int): VirtualChain {
        repeat(blocks) {
            val interval = draw()
            appendEmpty(maxOf(1L, (TX_PER_SECOND * interval).toLong()), interval.toLong())
        }
        return this
    }

    fun tree(height: Int): SparseMerkle? = trees[height]
    fun txCount(height: Int): Long? = counts[height]
    fun header(height: Int): BlockHeader = headers[height]

    companion object {
        const val MEAN_INTERVAL = 600.0
        const val TX_PER_SECOND = 1_000_000.0
        const val BLOCKS_A_YEAR = 52_560

        fun mine(prev: BlockHeader, merkleRoot: ByteArray, time: Long): BlockHeader {
            var nonce = 0L
            while (true) {
                val raw = ByteArrayOutputStream().apply {
                    le(0x20000000); write(prev.hash()); write(merkleRoot); le(time); le(0x207fffffL); le(nonce)
                }.toByteArray()
                val h = BlockHeader(raw)
                if (h.meetsProofOfWork()) return h
                nonce++
            }
        }

        private fun ByteArrayOutputStream.le(v: Long) { for (i in 0 until 4) write(((v ushr (8 * i)) and 0xff).toInt()) }
    }
}
