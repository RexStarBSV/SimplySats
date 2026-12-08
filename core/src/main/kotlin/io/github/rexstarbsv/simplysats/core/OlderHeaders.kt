// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.io.IOException

/**
 * Headers below a store's checkpoint pack, for proofs that name older blocks (a coin mined before the
 * pack is otherwise unprovable here). [ladder] is the hash of
 * every [STEP]th header from the genesis block up to the pack, shipped with the app ([Chain.ladder]).
 * The headers between two rungs are one segment, fetched from the header source when a proof needs
 * one of them: rebuilt on the rung below (the segment's first header names it as its parent), and
 * taken only if its last header hashes to the rung above, or, for the top segment, to the parent the
 * pack's first header names. Anchored at both ends by hashes the app ships, a segment is as trusted
 * as the ladder and the pack; each header's proof-of-work is checked too. A whole aligned segment is
 * asked for, as PROOF_HEADERS traffic (over Tor, or in the clear only behind the opt-in): which
 * segments are asked for hints at which thousand-block ranges hold the wallet's older coins. At most
 * [maxSegments] are held, the least recently used let go first (each is about 116 KB). Not for
 * several threads at once. With a [Disk] a segment taken is kept, and put back (checked against the ladder again) at
 * the next start, so each range is asked for once and not at every start.
 */
class OlderHeaders(private val ladder: List<ByteArray>, private val store: HeaderStore,
                   private val maxSegments: Int = MAX_SEGMENTS, private val disk: Disk? = null) {

    /**
     * Where fetched segments are kept between starts. What [load] gives is checked against the ladder again before it is
     * used, so a damaged or swapped file is only a segment fetched again.
     */
    interface Disk {
        fun load(start: Int): ByteArray?
        fun save(start: Int, bytes: ByteArray)
    }

    /** Segments the disk had nothing usable for, so a header below the pack does not read the disk again each time. */
    private val noneOnDisk = HashSet<Int>()

    /** A run of fetched headers from [start], for the app to keep and give back to [restore]. */
    class Segment(val start: Int, val headers: List<BlockHeader>)

    /** By start height, the least recently used first. */
    private val segments = object : LinkedHashMap<Int, Segment>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Segment>?): Boolean = size > maxSegments
    }

    init {
        require(maxSegments >= 1) { "at least one segment held" }
        require(ladder.isNotEmpty() && ladder.all { it.size == 32 }) { "a ladder of 32-byte hashes" }
        require((ladder.size - 1).toLong() * STEP < store.baseHeight) { "the ladder reaches into the pack" }
        require((store.baseHeight - 1) / STEP == ladder.size - 1) { "the ladder ends in the segment just below the pack" }
    }

    /** The header at [height] if it is held here or in the store. */
    fun header(height: Int): BlockHeader? = store.header(height) ?: held(height)

    /** The start of the segment that holds [height], or null for a height no segment reaches. */
    fun segmentOf(height: Int): Int? = if (height <= 0 || height >= store.baseHeight) null else span(height).first

    /**
     * The header at [height], fetching its segment from [source] first if it is not held; null for a
     * height no segment reaches (the genesis block, which no spendable coin is in, or one at or above
     * the store's base, which only the store answers). Throws an IOException if the source's segment
     * is not the one the ladder anchors.
     */
    fun fetch(height: Int, source: HeaderFeed, fallbacks: List<HeaderFeed> = emptyList()): BlockHeader? {
        if (height >= store.baseHeight) return store.header(height)
        if (height <= 0) return null
        held(height)?.let { return it }
        val (start, end) = span(height)
        // Each source is untrusted: a segment is kept only if the ladder anchors both its ends ([take]); one that
        // fails or does not leaves the next to try, and the first failure is what is thrown if none serves.
        var firstError: IOException? = null
        for (feed in listOf(source) + fallbacks) {
            try {
                val got = feed.batchOn(start, ladder[(start - 1) / STEP], end - start + 1, EgressPolicy.TrafficKind.PROOF_HEADERS)
                val segment = take(start, got)
                segments[start] = segment
                noneOnDisk.remove(start)
                save(segment)
                return held(height)
            } catch (e: IOException) {
                if (firstError == null) firstError = e
            }
        }
        throw firstError!!
    }

    /** Every segment held, oldest first: copies, for the app to keep. */
    fun saved(): List<Segment> = segments.values.sortedBy { it.start }.map { Segment(it.start, copy(it.headers)) }

    /**
     * Put back segments [saved] gave out (copied in); one that the ladder does not anchor is left out.
     * Returns how many distinct segments were put back.
     */
    fun restore(saved: List<Segment>): Int {
        val back = HashSet<Int>()
        for (s in saved) {
            if (s.start <= 0 || s.start >= store.baseHeight || (s.start - 1) % STEP != 0) continue
            try {
                segments[s.start] = take(s.start, s.headers)
                back.add(s.start)
            } catch (e: IOException) {
                // damaged or not this chain's: fetched again when needed
            }
        }
        return back.count { it in segments }
    }

    private fun copy(headers: List<BlockHeader>): List<BlockHeader> = headers.map { BlockHeader(it.raw.copyOf()) }

    private fun held(height: Int): BlockHeader? {
        if (height <= 0 || height >= store.baseHeight) return null
        val start = span(height).first
        return (segments[start] ?: fromDisk(start))?.headers?.getOrNull(height - start)
    }

    private fun fromDisk(start: Int): Segment? {
        val d = disk ?: return null
        if (start in noneOnDisk) return null
        val bytes = try { d.load(start) } catch (e: IOException) { null }
        val segment = bytes?.takeIf { it.isNotEmpty() && it.size % 80 == 0 }?.let {
            try { take(start, (0 until it.size / 80).map { i -> BlockHeader(it.copyOfRange(80 * i, 80 * i + 80)) }) } catch (e: IOException) { null }
        }
        if (segment == null) { noneOnDisk.add(start); return null }
        segments[start] = segment
        return segment
    }

    private fun save(segment: Segment) {
        val d = disk ?: return
        try {
            d.save(segment.start, BlockHeader.joined(segment.headers))
        } catch (e: IOException) {
            // not kept: asked for again at the next start
        }
    }

    /** The segment holding [height]: from just above a rung to the next rung, or to the pack. */
    private fun span(height: Int): Pair<Int, Int> {
        val start = (height - 1) / STEP * STEP + 1
        return start to minOf(start + STEP - 1, store.baseHeight - 1)
    }

    /** [headers] as the segment from [start], if both its ends are the ones the app ships. */
    private fun take(start: Int, headers: List<BlockHeader>): Segment {
        val end = span(start).second
        if (headers.size != end - start + 1) throw HeaderSource.HeaderSourceError("the header source sent part of a segment")
        var parent = ladder[(start - 1) / STEP]
        for (h in headers) {
            if (!h.prevHash.contentEquals(parent)) throw HeaderSource.HeaderSourceError("a segment does not link from the ladder's hash")
            if (!h.meetsProofOfWork()) throw HeaderSource.HeaderSourceError("a segment's header does not meet its proof-of-work")
            parent = h.hash()
        }
        val top = if (end % STEP == 0) ladder[end / STEP] else store.header(store.baseHeight)!!.prevHash
        if (!parent.contentEquals(top)) throw HeaderSource.HeaderSourceError("a segment does not end at the ladder's hash")
        return Segment(start, copy(headers))
    }

    companion object {
        /** The ladder's rungs are every 1,000th header. */
        const val STEP = 1000

        /** The most segments held at once: about 3.7 MB. */
        const val MAX_SEGMENTS = 32
    }
}
