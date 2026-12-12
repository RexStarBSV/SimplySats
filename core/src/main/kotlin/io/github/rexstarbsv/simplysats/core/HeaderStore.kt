// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.math.BigInteger

/**
 * The wallet's header chain with absolute heights, as the sync layer keeps it: it starts
 * from a checkpoint pack the app ships ([trusted]: headers ending at the checkpoint, oldest first),
 * grows forward from what a header source offers, and moves to a competing branch only when that
 * branch carries MORE work than the one held. A merkle proof names a block height; [header] answers
 * with the header this store accepted there, or nothing.
 *
 * Trust: every header meets its own proof-of-work and links to the
 * one before; the chain held is the one with the most work above the checkpoint; nothing at or below
 * the checkpoint can ever change. [bitsRule], when given, also checks each new header's difficulty
 * against the rule that sets it ([Difficulty]), so a source cannot feed a chain of its own at an
 * easier difficulty. The pack's own headers are the history that rule reads; their bits are not
 * re-derived (they ship with the app, as the checkpoint does).
 *
 * Each new header's time obeys the network's median rule: later than the median of the eleven headers
 * before it, which together with the difficulty rule stops a source dating a chain of its own to ease the
 * work. The old "no more than two hours past this device's clock" REFUSAL is gone: a header dated past the
 * clock is TAKEN, not refused (the chain is the trusted clock, not the phone), and [offer] only flags it
 * ([Outcome.aheadOfClock]) so the caller can tell the user their clock looks behind. The residual is that a
 * sole source can now offer future-dated headers, but it still cannot win: selection is most-cumulative-work
 * above the immutable checkpoint and every header's proof-of-work is verified, so timestamp games cannot
 * manufacture a heavier chain for less hashing. One source's real risk is unchanged: headers it made at the
 * network's real difficulty, which cost what real blocks cost.
 *
 * Every read and write holds one lock: a sync from one wallet or a sweep can run while another pass reads.
 */
class HeaderStore(
    val baseHeight: Int,
    trusted: List<BlockHeader>,
    private val bitsRule: BitsRule? = null,
) {

    /** What a difficulty rule may read of the chain below the header it checks. */
    interface ChainView {
        fun header(height: Int): BlockHeader?

        /** Cumulative work from the store's base through [height], or null when not held. */
        fun workThrough(height: Int): BigInteger?
    }

    /** Checks a header's `bits` against the chain below it. */
    fun interface BitsRule {
        /** Null when [header] at [height] has the bits the rule gives; else why not. */
        fun check(height: Int, header: BlockHeader, chain: ChainView): String?
    }

    class HeaderStoreError(message: String) : Exception(message)

    /**
     * What an offer did. [LIGHTER]: the branch holds up as far as it goes but carries no more work
     * than the chain held, so it was not taken; more of it might (the sync then offers it longer).
     */
    enum class Change { EXTENDED, REORGANIZED, NOTHING_NEW, LIGHTER }

    /**
     * What an offer did: [change]; the lowest height that changed, or for [Change.LIGHTER] the height
     * the branch departs from the chain held, or the tip for nothing new.
     */
    data class Outcome(val change: Change, val fromHeight: Int, val tipHeight: Int, val aheadOfClock: Boolean = false)

    private val headers = ArrayList<BlockHeader>()          // index i is height baseHeight + i
    private val cumulative = ArrayList<BigInteger>()        // work from the base through i

    /** The last height of the shipped pack: nothing at or below it can change. */
    val checkpointHeight: Int

    init {
        if (trusted.isEmpty()) throw HeaderStoreError("a checkpoint pack holds at least one header")
        if (baseHeight < 0) throw HeaderStoreError("not a height")
        var total = BigInteger.ZERO
        for ((i, h) in trusted.withIndex()) {
            if (!h.meetsProofOfWork()) throw HeaderStoreError("checkpoint header ${baseHeight + i} does not meet its proof-of-work")
            if (i > 0 && !h.prevHash.contentEquals(trusted[i - 1].hash())) {
                throw HeaderStoreError("checkpoint header ${baseHeight + i} does not link to the one before it")
            }
            total += h.work()
            headers.add(h)
            cumulative.add(total)
        }
        checkpointHeight = baseHeight + trusted.size - 1
    }

    @get:Synchronized val tipHeight: Int get() = baseHeight + headers.size - 1
    @get:Synchronized val tip: BlockHeader get() = headers.last()
    @get:Synchronized val work: BigInteger get() = cumulative.last()

    @Synchronized
    fun header(height: Int): BlockHeader? = if (height < baseHeight) null else headers.getOrNull(height - baseHeight)

    /** Work from the base through [height] (what a difficulty rule's window reads). */
    @Synchronized
    fun workThrough(height: Int): BigInteger? = if (height < baseHeight) null else cumulative.getOrNull(height - baseHeight)

    /** Every header from [from] to the tip, oldest first (what the app persists). */
    @Synchronized
    fun headersFrom(from: Int): List<BlockHeader> =
        headers.subList((from - baseHeight).coerceIn(0, headers.size), headers.size).toList()

    /**
     * Offer [branch], whose first header is at [startHeight]: it must link to the header held at
     * `startHeight - 1`. Headers this store already holds are skipped; past them, the rest is a
     * branch, verified header by header, and taken only if it ends with more work than the chain held
     * (which a plain extension of the tip always does). Throws [HeaderStoreError], changing nothing,
     * if the branch does not connect or any header fails a work bound (proof-of-work, the median-time
     * rule, or the difficulty rule). A header dated more than [MAX_FUTURE_SECONDS] past [nowSeconds]
     * (this device's clock) is NOT refused: the chain is the trusted clock, so the branch is still taken
     * and [Outcome.aheadOfClock] is set, for the caller to tell the user the phone's clock looks behind.
     */
    @Synchronized
    fun offer(startHeight: Int, branch: List<BlockHeader>, nowSeconds: Long = System.currentTimeMillis() / 1000): Outcome {
        if (branch.isEmpty()) return Outcome(Change.NOTHING_NEW, tipHeight, tipHeight)
        if (startHeight <= checkpointHeight) throw HeaderStoreError("nothing at or below the checkpoint can change")
        if (startHeight > tipHeight + 1) throw HeaderStoreError("the headers start above the tip; ask from ${tipHeight + 1}")
        val parent = header(startHeight - 1)!!
        if (!branch[0].prevHash.contentEquals(parent.hash())) throw HeaderStoreError("the headers do not connect to the chain held")

        // Skip what is already held, so an overlapping answer is not a fork.
        var skip = 0
        while (skip < branch.size) {
            val held = header(startHeight + skip) ?: break
            if (!held.raw.contentEquals(branch[skip].raw)) break
            skip++
        }
        if (skip == branch.size) return Outcome(Change.NOTHING_NEW, tipHeight, tipHeight)
        val forkHeight = startHeight + skip                    // the first height that would change
        val fresh = branch.subList(skip, branch.size)

        // Verify the new part against what it would sit on: linkage, PoW, time, and the bits rule.
        val newWork = ArrayList<BigInteger>(fresh.size)
        var aheadOfClock = false
        var running = cumulative[forkHeight - 1 - baseHeight]
        val view = object : ChainView {
            override fun header(height: Int): BlockHeader? =
                if (height < forkHeight) this@HeaderStore.header(height) else newWork.getOrNull(height - forkHeight)?.let { fresh[height - forkHeight] }

            override fun workThrough(height: Int): BigInteger? =
                if (height < forkHeight) this@HeaderStore.workThrough(height) else newWork.getOrNull(height - forkHeight)
        }
        for ((i, h) in fresh.withIndex()) {
            val height = forkHeight + i
            val prev = view.header(height - 1)!!
            if (!h.prevHash.contentEquals(prev.hash())) throw HeaderStoreError("header $height does not link to the one before it")
            if (!h.meetsProofOfWork()) throw HeaderStoreError("header $height does not meet its proof-of-work")
            if (h.time > nowSeconds + MAX_FUTURE_SECONDS) aheadOfClock = true    // flag, do not refuse: the device clock is a hint, not a gate
            medianTimePast(height, view)?.let { median ->
                if (h.time <= median) throw HeaderStoreError("header $height is dated no later than the median of the eleven before it")
            }
            bitsRule?.check(height, h, view)?.let { throw HeaderStoreError("header $height: $it") }
            running += h.work()
            newWork.add(running)
        }

        val extending = forkHeight == tipHeight + 1
        if (!extending && running <= work) {
            // A branch with no more work than the chain held is not taken (the first seen stays); a discarded
            // branch tells us nothing about our clock, so it never flags aheadOfClock.
            return Outcome(Change.LIGHTER, forkHeight, tipHeight)
        }
        val keep = forkHeight - baseHeight
        while (headers.size > keep) { headers.removeAt(headers.size - 1); cumulative.removeAt(cumulative.size - 1) }
        headers.addAll(fresh)
        cumulative.addAll(newWork)
        return Outcome(if (extending) Change.EXTENDED else Change.REORGANIZED, forkHeight, tipHeight, aheadOfClock)
    }

    /**
     * The median time of the [MEDIAN_SPAN] headers before [height], or null when this store cannot
     * know it: it holds fewer, and does not start at the genesis block (where fewer is the rule).
     */
    private fun medianTimePast(height: Int, view: ChainView): Long? {
        val from = height - MEDIAN_SPAN
        if (from < baseHeight && baseHeight != 0) return null
        val times = (maxOf(from, 0) until height).map { view.header(it)!!.time }.sorted()
        return times[times.size / 2]
    }

    /**
     * Put back the headers above the checkpoint that this store accepted before (the app's saved
     * file, oldest first, from `checkpointHeight + 1`), into a store that holds only its pack. Each
     * must link and meet its proof-of-work; the difficulty and time rules checked them when they were
     * accepted and are not run again, so a phone does not redo them at every start. They stay above the
     * checkpoint, so a branch with more work can still replace them. A file damaged part way is put
     * back up to the first header that fails; sync fetches the rest again. Returns how many were put
     * back.
     */
    @Synchronized
    fun restore(saved: List<BlockHeader>): Int {
        if (tipHeight != checkpointHeight) throw HeaderStoreError("restore into a store that holds only its checkpoint pack")
        val rule = bitsRule
        var running = work
        for (h in saved) {
            val height = tipHeight + 1
            if (!h.prevHash.contentEquals(tip.hash()) || !h.meetsProofOfWork()) break
            // Re-apply the median-time AND difficulty rules on reload too. The
            // headers file is NOT sealed, so a tampered file must not advance the tip with headers that
            // ease the DAA -- neither with cheap bits nor by gaming the timestamps the difficulty window
            // reads (linkage + PoW alone bound neither). The checkpoint pack ships the full rule window
            // below it (the mainnet pack is 148 headers, so the first restored header is pinned to real
            // work -- DO NOT trim a pack below its rule window) and we add oldest-first, so the rules have
            // a complete view at every restored height; a header that fails stops the restore and sync
            // re-fetches the rest, exactly like a linkage/PoW break. The view matches offer()'s (null at
            // and above the candidate's height). The two-hour-FUTURE rule stays off: it needs "now", is a
            // liveness not a work bound, and a legit saved header only moves further into the past.
            // Testnet (bitsRule == null) keeps the median-time check and has no DAA.
            val view = object : ChainView {
                override fun header(ht: Int): BlockHeader? = if (ht >= height) null else this@HeaderStore.header(ht)
                override fun workThrough(ht: Int): BigInteger? = if (ht >= height) null else this@HeaderStore.workThrough(ht)
            }
            val median = medianTimePast(height, view)
            if (median != null && h.time <= median) break
            if (rule != null && rule.check(height, h, view) != null) break
            running += h.work()
            headers.add(h)
            cumulative.add(running)
        }
        return tipHeight - checkpointHeight
    }

    companion object {
        /** How many headers before a new one its time is measured against. */
        const val MEDIAN_SPAN = 11

        /** How far past this device's clock a header may be dated before [Outcome.aheadOfClock] is set (the network's own two-hour rule, used here to flag a wrong phone clock, not to refuse the header). */
        const val MAX_FUTURE_SECONDS = 2 * 60 * 60L
    }

    /** True when [bump] proves [displayTxid] is in the block this store holds at the proof's height. A
     *  txid alone: a caller holding the bytes refuses a 64-byte transaction ([Tx.MERKLE_AMBIGUOUS_SIZE]). */
    @Synchronized
    fun proves(bump: Bump.Path, displayTxid: String): Boolean {
        val height = bump.blockHeight
        if (height > Int.MAX_VALUE) return false
        val held = header(height.toInt()) ?: return false
        return Bump.verifyInclusion(bump, displayTxid, held)
    }
}
