// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

/**
 * Raw 80-byte block headers as a source hands them over (an ElectrumX server's hex, or a node's
 * binary), rebuilt into [BlockHeader]s and linked: the first must be built on the parent asked about
 * (else [HeaderSource.ParentMismatch], the source's chain differs there), each later one on the one
 * before. Proof-of-work and difficulty are the [HeaderStore]'s to judge, as for every source.
 */
internal object RawHeaders {
    fun link(raw: ByteArray, start: Int, parentHash: ByteArray, limit: Int): List<BlockHeader> {
        if (raw.size % 80 != 0) throw HeaderSource.HeaderSourceError("the header source's headers are not whole 80-byte headers")
        val n = raw.size / 80
        if (n > limit) throw HeaderSource.HeaderSourceError("the header source sent more headers than were asked for")
        val out = ArrayList<BlockHeader>(n)
        var prev = parentHash
        for (i in 0 until n) {
            val h = BlockHeader(raw.copyOfRange(i * 80, i * 80 + 80))
            if (!h.prevHash.contentEquals(prev)) {
                if (i == 0) throw HeaderSource.ParentMismatch("the header source's header $start is built on another block than the one held at ${start - 1}")
                throw HeaderSource.HeaderSourceError("header ${start + i} is not built on the one before it")
            }
            out.add(h)
            prev = h.hash()
        }
        return out
    }
}
