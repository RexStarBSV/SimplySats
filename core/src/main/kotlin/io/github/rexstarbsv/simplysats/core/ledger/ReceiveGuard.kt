// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.ledger

import io.github.rexstarbsv.simplysats.core.Keygen

/** What the receive side of a wallet shows, worked out from the proven depth, what was seen paid, and where the user moved to. */
data class ReceiveView(
    /** The receive index on Home. Never above [provenUsed] + [ReceiveGuard.LIMIT]. */
    val index: Long,
    /** The highest receive index paid by a proven transaction, or -1. */
    val provenUsed: Long,
    /** Addresses given out and not yet paid by a proven transaction: provenUsed + 1 through [index]. */
    val outstanding: Int,
    /** At 15 or more outstanding and still room: "5 more before a restore could miss a payment." */
    val warn: Boolean,
    /** At 20 outstanding: "New address" stops and the outstanding addresses are listed. */
    val stopped: Boolean,
    /** The address shown (or the next one) was seen paid by a transaction not proven here yet. */
    val mayHaveBeenUsed: Boolean,
    /** Receive addresses claimed for a sweep batch whose payment has not gone out: the lowest is [index] while any is left. */
    val holes: Int = 0,
    /** Twenty or more unused addresses in a row lie before a used one: a restore from the words may miss what is paid after them. */
    val gapRisk: Boolean = false,
    /**
     * No address is shown: the only one the guard could give is a destination of a sweep still on its way (or one a restore would not
     * reach), so the screen says "waiting for the sweep to confirm" and New address and One payment refuse for that reason.
     */
    val waiting: Boolean = false,
    /** Reserved indices a sweep paid, is paying, or may have paid: never shown, never listed as outstanding, never offered to a batch. */
    val hidden: Set<Long> = emptySet(),
) {
    /** How many more addresses could be given out. */
    val remaining: Int get() = (ReceiveGuard.maxIndex(provenUsed) - index).toInt().coerceAtLeast(0)

    /** The indices to list when [stopped] (and for the Addresses screen): the outstanding ones, without any a sweep claimed. */
    val outstandingIndices: List<Long> get() = (provenUsed + 1..index).filter { it !in hidden }
}

/**
 * The gap guard. A restore from the words looks [LIMIT] addresses past the last used one, so an address more than
 * [LIMIT] past the last PROVEN use could be missed by it. Reported payments never move the proven depth: an
 * indexer can invent them for nothing. No override.
 */
object ReceiveGuard {
    /** The one gap constant of the wallet. */
    const val LIMIT = Keygen.GAP_LIMIT

    /** From this many addresses outstanding the screen warns. */
    const val WARN_AT = 15

    fun maxIndex(provenUsed: Long): Long = provenUsed + LIMIT

    /**
     * [provenUsed]: highest receive index paid by a proven transaction (-1 for none). [seen]: highest index seen
     * paid by any transaction fetched, mined or not (-1 for none). [cursor]: where the user last moved to.
     */
    fun view(
        provenUsed: Long, seen: Long, cursor: Long, holes: List<Long> = emptyList(), gapRisk: Boolean = false,
        hidden: Set<Long> = emptySet(), reserved: Set<Long> = emptySet(), reach: Long = -2L,
    ): ReceiveView {
        val proven = provenUsed.coerceAtLeast(-1L)
        val ceiling = maxIndex(proven)
        fun count(to: Long) = (proven + 1..to).count { it !in hidden }
        if (holes.isNotEmpty()) {
            // a reserved address nobody has paid yet is given out before any new one: it fills the gap the batch left, if a restore reaches it
            // while a restore could miss coins, the highest hole it reaches is shown: one payment there lets it read on up to LIMIT past that address
            val reachTop = if (gapRisk && reach >= -1L) reach + LIMIT else -1L
            val at = if (gapRisk && reachTop >= 0) holes.filter { it <= reachTop && it <= ceiling }.maxOrNull() ?: holes.first() else holes.first()
            if (holes.first() > ceiling) return ReceiveView(ceiling, proven, count(ceiling), warn = false, stopped = false, mayHaveBeenUsed = false, holes = holes.size,
                gapRisk = gapRisk, waiting = true, hidden = hidden)
            return ReceiveView(at, proven, count(at), warn = false, stopped = false, mayHaveBeenUsed = true, holes = holes.size, gapRisk = gapRisk, hidden = hidden)
        }
        val wanted = maxOf(cursor, seen + 1, proven + 1, 0L)
        val index = minOf(wanted, ceiling)
        val outstanding = count(index)
        if (index in hidden) {
            return ReceiveView(index, proven, outstanding, warn = false, stopped = false, mayHaveBeenUsed = false, gapRisk = gapRisk, waiting = true, hidden = hidden)
        }
        val stopped = index >= ceiling
        return ReceiveView(
            index = index,
            provenUsed = proven,
            outstanding = outstanding,
            warn = !stopped && outstanding >= WARN_AT,
            stopped = stopped,
            mayHaveBeenUsed = seen >= index || index in reserved,
            gapRisk = gapRisk,
            hidden = hidden,
        )
    }

    /** The cursor after "New address", or null when it is not allowed (the limit is reached, or a reserved address is still unpaid). */
    fun next(view: ReceiveView): Long? = if (!view.waiting && view.holes == 0 && view.index + 1 <= maxIndex(view.provenUsed)) view.index + 1 else null

    /**
     * The reserved receive indices nobody has paid yet (seen or proven), lowest first, without [claimed] ones: an address whose sweep
     * transaction went out (or may have, or is going) is not a hole, whatever the sources show yet.
     */
    fun holes(reserved: Set<Long>, used: Set<Long>, claimed: Set<Long> = emptySet()): List<Long> =
        reserved.filter { it !in used && it !in claimed }.sorted()

    /**
     * The reserved indices still worth keeping after a pass: every [claimed] one (its sweep may have gone out), and an unpaid one only
     * where it bridges a gap: some used index ([anyUsed], seen or proven) lies above it and the unused run around it, counting
     * [proven] use only below it, is [LIMIT] or longer. A reserved address that fills no gap is let go, so New address is never held up by it.
     */
    fun keepReserved(reserved: Set<Long>, claimed: Set<Long>, proven: Set<Long>, anyUsed: Set<Long>): Set<Long> = reserved.filter { h ->
        if (h in claimed) return@filter true
        if (h in proven) return@filter false
        val next = anyUsed.filter { it > h }.minOrNull() ?: return@filter false
        val prev = proven.filter { it < h }.maxOrNull() ?: -1L
        next - prev - 1 >= LIMIT
    }.toSet()

    /**
     * Whether a restore from the words would miss a payment: some index is used with [LIMIT] or more unused ones in a row before it.
     * [used] are the receive indices paid by a transaction, mined or not.
     */
    /** The highest used index a restore from the words reaches: following [used] up from nothing, each within [LIMIT] of the one before. -1 when none. */
    fun reachTop(used: Set<Long>): Long {
        var last = -1L
        for (u in used.sorted()) {
            if (u - last > LIMIT) break
            last = u
        }
        return last
    }

    fun gapRisk(used: Set<Long>): Boolean {
        var last = -1L
        for (u in used.sorted()) {
            if (u - last - 1 >= LIMIT) return true
            last = u
        }
        return false
    }

    /**
     * The one rule a Keep apart batch must meet to keep a restore from the words safe: walking [indices] upward, no index lies more
     * than [LIMIT] past the used one (or the one before it in the batch) below it. [used] are the indices already used (proven depth
     * included). Every index of the batch is a destination of one of its transactions, so a consecutive run of any length passes.
     */
    fun batchReachable(indices: List<Long>, used: Set<Long>): Boolean {
        if (indices.isEmpty() || indices != indices.sorted() || indices.toSet().size != indices.size) return false
        val inBatch = indices.toSet()
        val below = (used + inBatch).sorted()
        for (i in indices) {
            val prev = below.lastOrNull { it < i } ?: -1L
            if (i - prev > LIMIT) return false
        }
        return true
    }

    /**
     * The change index to use: the lowest one with no history, mined or not, but never past [knownChange] (the highest
     * change index a proven payment used, or -1) plus [LIMIT]: the last one a restore from the words reaches. Null when
     * every index up to there shows use, invented or the wallet's own unmined change: the spend is then not planned.
     */
    fun changeIndexFor(used: Set<Long>, knownChange: Long): Long? {
        val top = maxIndex(knownChange.coerceAtLeast(-1L))
        var i = 0L
        while (i <= top) {
            if (i !in used) return i
            i++
        }
        return null
    }

    /** The change index to use: the lowest one with no history, mined or not. Unbounded: for the address list only. */
    fun lowestUnusedChange(used: Set<Long>): Long {
        var i = 0L
        while (i in used) i++
        return i
    }
}
