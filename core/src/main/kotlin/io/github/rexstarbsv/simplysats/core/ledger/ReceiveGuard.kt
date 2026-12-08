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
) {
    /** How many more addresses could be given out. */
    val remaining: Int get() = ReceiveGuard.LIMIT - outstanding

    /** The indices to list when [stopped] (and for the Addresses screen): the outstanding ones. */
    val outstandingIndices: LongRange get() = provenUsed + 1..index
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
    fun view(provenUsed: Long, seen: Long, cursor: Long): ReceiveView {
        val proven = provenUsed.coerceAtLeast(-1L)
        val ceiling = maxIndex(proven)
        val wanted = maxOf(cursor, seen + 1, proven + 1, 0L)
        val index = minOf(wanted, ceiling)
        val outstanding = (index - proven).toInt()
        val stopped = index >= ceiling
        return ReceiveView(
            index = index,
            provenUsed = proven,
            outstanding = outstanding,
            warn = !stopped && outstanding >= WARN_AT,
            stopped = stopped,
            mayHaveBeenUsed = seen >= index,
        )
    }

    /** The cursor after "New address", or null when it is not allowed (the limit is reached). */
    fun next(view: ReceiveView): Long? = if (view.index + 1 <= maxIndex(view.provenUsed)) view.index + 1 else null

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
