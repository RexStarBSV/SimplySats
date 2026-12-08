// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.io.IOException

/**
 * What [WatchOnlyScan] asks of a source of address history: the history of an address, a transaction by its
 * txid, and the merkle proof of a transaction. A source is untrusted: a transaction counts only if its bytes
 * hash to the txid asked for, and a proof counts only once [Tsc.verify] folds it to a header the store holds. A
 * failure is an [IOException] ([AddressSourceError], or the transport's), never an empty answer.
 * [bytesRead] counts every reply's bytes, so a scan can hold a pass to one budget.
 */
interface AddressSource {
    /** Milliseconds this pass has spent reading transactions too long to hold: a scan leaves them out of its own deadline. */
    val longReadMillis: Long get() = 0L

    /** The bytes of every reply read so far. */
    val bytesRead: Long

    /**
     * Every transaction in [address]'s history with the height the source gives it (0 for the mempool). Where the
     * operators asked gave one transaction different heights, it is listed once for each distinct height.
     */
    fun history(address: String): List<Entry>

    /**
     * One round: the history of each address, or null for one that could not be read this pass. A source that
     * spreads its questions over operators answers the whole round together. Throws [Transport.EgressBlocked]
     * when the policy allows no route.
     */
    fun histories(addresses: List<String>): Map<String, List<Entry>?> = addresses.associateWith { a ->
        try {
            history(a)
        } catch (e: Transport.EgressBlocked) {
            throw e
        } catch (e: IOException) {
            null
        }
    }

    /** The transaction [txid] names, read whole ([Tx.parseExact]) and only if its bytes hash to [txid]. */
    fun rawTx(txid: String): Tx

    /**
     * Asks for [txids] ahead of [rawTx], grouped the way the source asked about their addresses, until [maxBytes] of
     * replies are read or [stop] says so. What it could not get is left to [rawTx].
     */
    fun prefetch(txids: List<String>, maxBytes: Long, stop: () -> Boolean) {}

    /** The source's merkle proof for [txid], or null when it has none (it may not have it yet). */
    fun proof(txid: String): Tsc.Proof?

    /** The source's proof for [txid] in the block at [height], one of the heights its history was given at. */
    fun proof(txid: String, height: Int): Tsc.Proof? = proof(txid)

    /**
     * A header feed that asks the source that served [txid]'s proof, on that proof's own circuit, for older headers: that source
     * already knows the height, so it learns nothing new. Null when this source has no such route.
     */
    fun headerFeed(txid: String): HeaderFeed? = null

    /**
     * How [address] was read when its history lists more than a reply holds, or null when its history was read whole (or not read).
     * For such an address [histories] gives the lines of the coins that were read, and nothing in it is a statement about spends.
     */
    fun busy(address: String): Busy? = null

    /**
     * Reads these addresses by their unspent lists from now on, though their histories fit: the pass lists more transactions than it
     * will read, and these are the long ones. [histories] then answers for them in the busy form.
     */
    fun readUnspentOnly(addresses: List<String>) {}

    /** What was read of an address whose history is too long to read. */
    sealed interface Busy {
        /**
         * What its operator lists as unspent was read instead of the history: only these outputs (`txid:vout`) can be coins there, on
         * that operator's word. [unread] smaller ones ([unreadSats] in all) were listed and left unread.
         */
        class Unspent(val outpoints: Set<String>, val unread: Int = 0, val unreadSats: Long = 0) : Busy

        /** Neither the history nor the unspent list could be read. */
        class SetAside(val reason: WatchOnlyScan.SetAsideReason) : Busy
    }

    /** The last proof given for [txid] did not fold to our header: the source that sent it is marked and the next [proof] asks another. */
    fun rejectProof(txid: String) {}

    /** A scan's pass begins and ends here; a source keeps its connections and caches only between the two. */
    fun beginPass() {}

    fun endPass() {}

    /**
     * The transaction is longer than this wallet reads, so what it pays and spends is not known. Read at most once, and never asked
     * of a second operator: the txid fixes its length. The scan sets it aside with a reason; nothing in it is counted.
     */
    class TooLarge(
        /** The operators that sent more than the limit for it, when that is why (none when its own bytes showed it was too much to keep). */
        val saidBy: Set<String> = emptySet(),
    ) : IOException("the transaction is longer than this wallet reads")

    /** The transaction was not read this pass: the share of the pass kept for transactions too long to hold is spent. Asked again next pass. */
    class NotReadThisPass : IOException("the transaction was left for a later pass")

    /**
     * What a transaction too long to hold is read for: the output scripts of the account (hex) and the txids listed in the pass. Told
     * before [prefetch] and [rawTx]; a source that holds every transaction whole ignores it.
     */
    fun interest(ownedScripts: Set<String>, listed: Set<String>, heights: Map<String, Int> = emptyMap()) {}

    /** [status] is the source's HTTP status when the failure was its answer, else null. */
    class AddressSourceError(message: String, val status: Int? = null) : IOException(message)

    /** One transaction in an address's history; [height] 0 while it is in the mempool. */
    data class Entry(val txid: String, val height: Int) {
        override fun toString(): String = "Entry(height=$height)"      // never the txid: it can reach a log
    }
}
