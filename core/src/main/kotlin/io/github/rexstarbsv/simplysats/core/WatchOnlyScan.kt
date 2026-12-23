// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.io.IOException
import java.security.SecureRandom

/**
 * One watch-only account's coins, found from its xpub at an address source ([AddressSource]) and
 * checked against the headers the wallet holds:
 *  - receiving (chain 0) and change (chain 1) addresses, with [gap] unused ones kept past the last used
 *    one on each chain (20), found in rounds (at most [maxRounds] a pass); an address is
 *    used when its history holds anything, the mempool included; the addresses of a round are asked
 *    in shuffled order. The highest index paid by a PROVEN transaction, its coin spent since or not
 *    (a receipt swept long ago still used its address), is kept ([Result.knownReceive],
 *    given back as `knownUsed` after a restart), every pass, complete or not, so the next pass asks up to it
 *    at once and reaches deeper where the round limit stopped the last one; only a transaction that would move it is proven for it, the highest index first and before
 *    the coins are, so a pass short of proofs still finds the depth, and a later pass asks no proof the
 *    depth already counts; an indexer can invent unmined payments for nothing, so what it only claims
 *    widens this pass's search and nothing after it. The index a complete pass reports used
 *    ([Complete.usedReceive], where the next receiving address is given) also counts the transactions
 *    it fetched, mempool ones included, but no further than the next address being at most [gap] past
 *    the proven depth: the last one a seed restore, searching [gap] past the last used, still finds;
 *    [Complete.beyondProven] says when that cap held it back from addresses seen used;
 *  - every transaction in those histories fetched, read whole and checked by its txid; a coin is an
 *    output to one of the account's P2PKH scripts that no transaction in those histories spends;
 *  - a coin is [State.CONFIRMED] only while its transaction's proof folds to the merkle root of the
 *    header held at the height its history gives (the [HeaderStore]'s, or below its pack one [older]
 *    fetches, after the proof and at most once a segment a pass, [MAX_SEGMENTS_PER_PASS] new ones a
 *    pass, a proof fetched kept until its segment is had), checked again on every pass against the
 *    header then held, so a change of chain takes it back until a proof folds again; below the pack,
 *    where the ladder the app ships fixes every header, a proof that folded stays proven at its height
 *    and its segment is not asked for again; [State.IMMATURE] while a coinbase's coin is under
 *    [COINBASE_MATURITY] blocks deep; [State.UNPROVEN] while it is mined
 *    but not proven here; [State.UNCONFIRMED] while its transaction is in the mempool;
 *  - a pass that could not read everything gives no coins at all ([Incomplete]): never a history it
 *    could not read taken as unused, nor a half-read balance to show or spend from; keep the last
 *    [Complete]. A proof that cannot be had only leaves its coin UNPROVEN, since no coin is missed;
 *  - an indexer can invent transactions (any bytes hash to the txid it lists for them) and can stall,
 *    so a pass lists at most [maxTxs] transactions, reads at most [maxPassBytes] bytes of replies (the
 *    header source's included), uses at most [maxHeldBytes] bytes of transactions, cached or not, and
 *    ends after [passDeadlineMs]; past any of them it stops, [Incomplete], as it does when its coins
 *    add up to more coins than there are, or when [cancelled] says the app has gone to the background.
 *    Between passes only the transactions that pay the account or spend its coins, and are still
 *    listed, are kept.
 * That a coin is still unspent, and every UNCONFIRMED coin, rests on the indexer's word: no one can
 * prove a coin unspent, and a mempool payment is proven nowhere yet.
 * Single-key P2PKH as [WatchOnly] derives. One pass at a time; not for several threads.
 */
class WatchOnlyScan(
    private val source: AddressSource,
    private val store: HeaderStore,
    accountXpub: String?,
    private val addressVersion: Int,
    private val gap: Int = Keygen.GAP_LIMIT,
    private val random: java.util.Random = SecureRandom(),
    private val maxTxs: Int = MAX_TXS,
    private val maxPassBytes: Long = MAX_PASS_BYTES,
    private val maxRounds: Int = MAX_ROUNDS,
    private val passDeadlineMs: Long = PASS_DEADLINE_MS,
    private val maxHeldBytes: Long = MAX_HELD_BYTES,
    /** Headers below the store's pack and the source to fetch them from; null where none ship (testnet). */
    private val older: Pair<OlderHeaders, HeaderFeed>? = null,
    /** Other header sources to try, in order, for an older segment the first could not give. */
    private val olderFallbacks: () -> List<HeaderFeed> = { emptyList() },
    /** The highest used index on each chain (receiving, change) from the last pass before a restart. */
    knownUsed: Pair<Long, Long> = -1L to -1L,
    private val nanoTime: () -> Long = System::nanoTime,
    /**
     * The highest receive index the wallet has claimed for a sweep batch (-1 for none): the search reaches [gap] past it too, so a
     * payment after a stretch of unpaid claimed addresses is still found. The proven depth never moves for it.
     */
    private val searchFloor: () -> Long = { -1L },
    /** True when the pass should stop where it is (the app left the front): it then ends [Incomplete]. */
    private val cancelled: () -> Boolean = { false },
    /** Public keys to scan instead of an account (a paper key, a handle key): chain 0, index by position, all asked at once. */
    private val fixedKeys: List<ByteArray>? = null,
    /** Outpoints ("txid:vout") whose spender this pass should prove, so the ledger can see that a refused payment was beaten by another spend. */
    private val proveSpendsOf: () -> Set<String> = { emptySet() },
    /** Told at every round how many addresses were asked so far and how many are wanted for now (the used depth plus the gap, both chains). */
    private val onProgress: (read: Int, wanted: Int) -> Unit = { _, _ -> },
) {
    enum class State { CONFIRMED, IMMATURE, UNPROVEN, UNCONFIRMED }

    /** [pin] is the hash (hex) of the header the proof folded to, "-" below the pack; null for a coin not proven. */
    data class Coin(val txid: String, val vout: Int, val sats: Long, val chain: Long, val index: Long,
                    val height: Int, val state: State, val pin: String? = null) {
        override fun toString(): String = "Coin(chain=$chain, index=$index, state=$state)"     // never the txid or the amount
    }

    /** Why something was read only in part, or not at all, in a pass that still completed. */
    enum class SetAsideReason {
        /** An address lists more transactions than a reply may hold, and its coins could not be read another way. */
        HISTORY_TOO_LONG,

        /** The pass lists more transactions than it will read, and this address was one of the long ones. */
        TOO_MANY_TRANSACTIONS,

        /** A listed transaction is longer than this wallet reads: what it pays or spends is not known. */
        TRANSACTION_TOO_LARGE,

        /** Not read this pass: the share of the pass kept for crowded addresses or big transactions was spent. */
        BUSY_BUDGET,

        /** A busy address's unspent list was read, and [SetAside.unread] smaller coins on it were left unread. Informational: the coins that were read count. */
        COINS_NOT_READ,
    }

    /**
     * One thing a complete pass did not read, with the reason. [txid] is set for [SetAsideReason.TRANSACTION_TOO_LARGE]; [height] is the
     * highest height a source gave that transaction (0 for the mempool). A transaction can only spend a coin mined at or below its own
     * height, so it sets aside the coins of its address that are not newer than it. Never printed with the txid.
     */
    data class SetAside(val chain: Long, val index: Long, val reason: SetAsideReason, val txid: String? = null, val height: Int = 0,
                        /** For [SetAsideReason.COINS_NOT_READ]: how many coins were left unread, and what they add up to on the operator's word. */
                        val unread: Int = 0, val unreadSats: Long = 0,
                        /** For [SetAsideReason.TRANSACTION_TOO_LARGE]: the operators that sent more than the limit for it. A claim of theirs; shown, never taken as proof of lying. */
                        val by: Set<String> = emptySet()) {
        /** True when a coin at ([chain], [index]) mined at [coinHeight] is not counted because of this entry. */
        fun covers(coinChain: Long, coinIndex: Long, coinHeight: Int): Boolean =
            reason != SetAsideReason.COINS_NOT_READ && chain == coinChain && index == coinIndex &&
                (reason != SetAsideReason.TRANSACTION_TOO_LARGE || height <= 0 || coinHeight <= 0 || height >= coinHeight)

        override fun toString(): String = "SetAside(chain=$chain, index=$index, reason=$reason)"
    }

    /** A pass's outcome. Only a [Complete] one gives coins. */
    sealed interface Result {
        /** The highest index holding a proven coin on each chain, or -1: give it back as `knownUsed` after a restart. */
        val knownReceive: Long
        val knownChange: Long
    }

    /**
     * Every coin, and the highest index used on each chain ([usedReceive], [usedChange]), counting
     * this pass's fetched transactions, so far that [nextReceive] is at most [gap] past the proven depth.
     */
    data class Complete(val coins: List<Coin>, val usedReceive: Long, val usedChange: Long,
                        override val knownReceive: Long, override val knownChange: Long,
                        /** Receiving addresses past [usedReceive] were seen used but not proven: [nextReceive] may be one of them. */
                        val beyondProven: Boolean = false,
                        /** Every transaction that pays the account or spends its coins, with the state its proof gave it. */
                        val transactions: List<TxRecord> = emptyList(),
                        /** The receiving and change indices whose history held anything this pass (the mempool included). */
                        val usedReceiveIndices: Set<Long> = emptySet(),
                        val usedChangeIndices: Set<Long> = emptySet(),
                        /** The highest receiving index the transactions fetched pay, mined or not, with no cap. */
                        val seenReceive: Long = -1,
                        /** What the pass read and proved everything else without: each with its reason. Coins there are not in [coins]. */
                        val setAside: List<SetAside> = emptyList()) : Result {
        val confirmedSats: Long get() = coins.filter { it.state == State.CONFIRMED }.sumOf { it.sats }

        /** Everything not yet CONFIRMED: immature, unproven, or in the mempool. */
        val pendingSats: Long get() = coins.filter { it.state != State.CONFIRMED }.sumOf { it.sats }

        /** Where the next receiving address is given: the first after the last one used. */
        val nextReceive: Long get() = usedReceive + 1
    }

    /** One transaction of the account: [delta] is what it paid the account less what it spent of it; [timeSeconds] is its block's time when mined and held. */
    class TxRecord(val txid: String, val height: Int, val state: State?, val delta: Long, val timeSeconds: Long?,
                   /** The (chain, index) of every account address its outputs pay. */
                   val paid: List<Pair<Long, Long>> = emptyList(),
                   /** The hash (hex) of the header the proof folded to, "-" below the pack; null when not proven this pass. */
                   val pin: String? = null,
                   /** The outpoints ("txid:vout") this transaction spends among those the pass was asked to prove spenders for. */
                   val spends: List<String> = emptyList()) {
        override fun toString(): String = "TxRecord(height=$height, state=$state)"
    }

    /**
     * The pass could not read everything: it gives no coins to show or spend. [provenCoins] are the proven coins at
     * addresses whose whole history was read, for a caller that says plainly the scan is not finished (the import).
     */
    data class Incomplete(override val knownReceive: Long, override val knownChange: Long,
                          val provenCoins: List<Coin> = emptyList()) : Result

    init {
        require(gap in 1..100) { "a gap of 1 to 100 addresses" }
        require((accountXpub == null) != (fixedKeys == null)) { "an account or fixed keys, not both" }
        require(fixedKeys == null || fixedKeys.size in 1..gap) { "the gap must cover the fixed keys" }
        require(maxRounds >= 1 && maxTxs >= 1 && maxPassBytes >= 1 && passDeadlineMs >= 1 && maxHeldBytes >= 1) { "limits are positive" }
    }

    private val chainNodes: Map<Long, Bip32?> =
        if (fixedKeys != null) mapOf(WatchOnly.RECEIVE_CHAIN to null)
        else listOf(WatchOnly.RECEIVE_CHAIN, WatchOnly.CHANGE_CHAIN).associateWith { WatchOnly.requireValidXpub(accountXpub!!).child(it) }
    private val addresses = HashMap<Pair<Long, Long>, Pair<String, String>>()   // (chain, index) -> address, locking script hex
    private val owners = HashMap<String, Pair<Long, Long>>()           // locking script hex -> (chain, index), of the addresses asked this pass
    private val txs = java.util.concurrent.ConcurrentHashMap<String, Tx>()                            // kept while listed and relevant
    private val sizes = HashMap<String, Int>()                         // their serialized sizes
    private val proofs = java.util.concurrent.ConcurrentHashMap<String, Tsc.Proof>()                  // kept while listed, checked every pass
    private val settled = HashMap<String, Int>()                       // txid -> the height below the pack its proof folded at
    private val provenAt = java.util.concurrent.ConcurrentHashMap<String, Int>()                      // txid -> the height its held proof folded at, this or an earlier pass
    private val proofAsked = java.util.concurrent.ConcurrentHashMap<String, Int>()                    // txid -> the height its held proof was asked at
    private val provenPin = java.util.concurrent.ConcurrentHashMap<String, String>()                  // txid -> the hash of the header its proof folded to, "-" below the pack
    private val claims = HashMap<String, java.util.TreeSet<Int>>()    // this pass: txid -> every mined height a source gave it, highest first
    private val known = mutableMapOf(
        WatchOnly.RECEIVE_CHAIN to knownUsed.first.coerceIn(-1L, MAX_INDEX),
        WatchOnly.CHANGE_CHAIN to knownUsed.second.coerceIn(-1L, MAX_INDEX))

    /** A pass's limits (the bytes of replies it may read, the time it may take) and the segments it tried. */
    private inner class Limits {
        /** The fallback feeds, taken once: a settings save swapping them mid-pass cannot restart their byte counts. */
        val feeds: List<HeaderFeed> = olderFallbacks()
        private fun bytes() = source.bytesRead + (older?.second?.bytesRead ?: 0L) + feeds.sumOf { it.bytesRead }
        private val startBytes = bytes()
        private val deadline = nanoTime() + passDeadlineMs * 1_000_000
        val triedSegments = HashSet<Int>()
        fun spent(): Boolean = cancelled() || bytes() - startBytes >= maxPassBytes || nanoTime() - deadline - source.longReadMillis * 1_000_000 >= 0
    }

    /** A transaction of the account and the proof that folded for it at [height]. Held in memory only; whoever uses it folds it again. */
    class HeldProof(val tx: Tx, val proof: Tsc.Proof, val height: Int)

    /** The transaction [txid] and its proof as last proven by a pass, or null when this scan holds no proof for it. */
    fun heldProof(txid: String): HeldProof? {
        val tx = txs[txid]?.takeIf { it.whole } ?: return null          // a transaction kept only in summary cannot be sent on
        val proof = proofs[txid] ?: return null
        val height = provenAt[txid] ?: return null
        return HeldProof(tx, proof, height)
    }

    /** One pass over the account. Throws [Transport.EgressBlocked] when the policy allows no route. */
    fun pass(): Result {
        source.beginPass()
        try {
            return run()
        } finally {
            source.endPass()
        }
    }

    private fun run(): Result {
        val limits = Limits()
        val usedAt = mapOf(WatchOnly.RECEIVE_CHAIN to HashSet<Long>(), WatchOnly.CHANGE_CHAIN to HashSet<Long>())
        val used = known.toMutableMap()                                // this pass's search: the indexer's word
        used[WatchOnly.RECEIVE_CHAIN] = maxOf(used.getValue(WatchOnly.RECEIVE_CHAIN), searchFloor().coerceAtMost(MAX_INDEX))
        val asked = mutableMapOf(WatchOnly.RECEIVE_CHAIN to -1L, WatchOnly.CHANGE_CHAIN to -1L)
        val heights = LinkedHashMap<String, Int>()                     // txid -> the highest height a history gives it
        claims.clear()
        owners.clear()
        val readOk = HashSet<Pair<Long, Long>>()                       // the addresses whose whole history was read
        val listedAt = HashMap<String, MutableList<Pair<Long, Long>>>()   // txid -> the addresses whose history lists it
        val entriesAt = HashMap<Pair<Long, Long>, List<AddressSource.Entry>>()
        val busyAt = HashMap<Pair<Long, Long>, AddressSource.Busy>()   // the addresses read by their unspent lists, or not read at all
        val floored = HashSet<Pair<Long, Long>>()                      // the busy ones the pass's transaction count made busy
        fun add(at: Pair<Long, Long>, e: AddressSource.Entry) {
            listedAt.getOrPut(e.txid) { ArrayList(1) }.add(at)
            heights[e.txid] = maxOf(heights[e.txid] ?: 0, e.height)
            if (e.height > 0) claims.getOrPut(e.txid) { java.util.TreeSet(java.util.Collections.reverseOrder()) }.add(e.height)
        }
        fun note(at: Pair<Long, Long>, entries: List<AddressSource.Entry>, b: AddressSource.Busy?) {
            val (chain, index) = at
            entriesAt[at] = entries
            if (b == null) { readOk.add(at); busyAt.remove(at) } else { busyAt[at] = b; readOk.remove(at) }
            // a busy address is used for the search whatever is known of it; the proven depth moves only by a proven payment, as ever
            if (entries.isNotEmpty() || b != null) { used[chain] = maxOf(used.getValue(chain), index); usedAt.getValue(chain).add(index) }
            for (e in entries) add(at, e)
        }
        var complete = true
        var stopped = false                                            // a hard limit: nothing more this pass
        var rounds = 0
        discovery@ while (true) {
            val todo = ArrayList<Pair<Long, Long>>()
            for (chain in chainNodes.keys) {
                val wanted = used.getValue(chain) + gap
                if (fixedKeys == null && wanted > MAX_INDEX) complete = false
                val top = minOf(wanted, if (fixedKeys != null) fixedKeys.size - 1L else MAX_INDEX)
                for (i in asked.getValue(chain) + 1..top) todo.add(chain to i)
                asked[chain] = maxOf(asked.getValue(chain), top)
            }
            onProgress((asked.values.sumOf { it + 1 }).toInt(), chainNodes.keys.sumOf { minOf(used.getValue(it) + gap, MAX_INDEX) + 1 }.toInt())
            if (todo.isEmpty()) break
            if (rounds == maxRounds) { complete = false; break }
            rounds++
            todo.shuffle(random)
            if (limits.spent()) { stopped = true; break@discovery }
            val keys = todo.map { (chain, index) -> addressAt(chain, index) }
            val round = source.histories(keys)
            for ((n, at) in todo.withIndex()) {
                val entries = round[keys[n]]
                val busy = source.busy(keys[n])
                if (entries == null && busy == null) { complete = false; continue }
                note(at, entries ?: emptyList(), busy)
            }
            if (heights.size > maxTxs) {
                // the addresses with the most lines are read by their unspent lists instead, before the pass gives up on the count:
                // first every one over BUSY_FLOOR, then, if the count is still over, the longest of the rest until it fits
                for (stage in 0..1) {
                    if (heights.size <= maxTxs || limits.spent()) break
                    val open = entriesAt.filter { (at, e) -> at !in busyAt && e.isNotEmpty() }
                    val heavy = if (stage == 0) open.filter { it.value.size > BUSY_FLOOR }.keys.toList() else {
                        var need = heights.size - maxTxs
                        val chosen = ArrayList<Pair<Long, Long>>()
                        for (e in open.entries.sortedByDescending { it.value.size }) { if (need <= 0) break; chosen += e.key; need -= e.value.size }
                        chosen
                    }
                    if (heavy.isEmpty()) continue
                    val names = heavy.map { (c, i) -> addressAt(c, i) }
                    source.readUnspentOnly(names)
                    val again = source.histories(names)
                    for ((k, at) in heavy.withIndex()) {
                        val entries = again[names[k]]
                        val busy = source.busy(names[k])
                        if (entries == null && busy == null) { complete = false; entriesAt[at] = emptyList(); continue }
                        floored.add(at)
                        note(at, entries ?: emptyList(), busy)
                    }
                    heights.clear(); claims.clear(); listedAt.clear()
                    for ((at, es) in entriesAt) for (e in es) add(at, e)
                }
                if (heights.size > maxTxs) { stopped = true; break@discovery }
            }
        }
        if (stopped) return Incomplete(known.getValue(WatchOnly.RECEIVE_CHAIN), known.getValue(WatchOnly.CHANGE_CHAIN))
        // What was found is read and proven even when the pass cannot be complete, so the proven depth
        // still moves on; only a complete pass gives coins.
        val read = HashMap<String, Tx>()                               // this pass's
        val readSizes = HashMap<String, Int>()
        var held = 0L
        val unread = LinkedHashSet<String>()                           // cut short or not started: the share for long transactions was spent
        val oversizeBy = HashMap<String, Set<String>>()
        val oversize = LinkedHashSet<String>()                         // listed transactions longer than the source reads: set aside, named
        val ownedNow = owners.keys.toSet()
        val listedNow = heights.keys.toSet()
        source.interest(ownedNow, listedNow, heights)
        // a transaction kept only in summary was read for what was asked then: asked about more now, it is read again
        fun heldTx(txid: String): Tx? = txs[txid]?.takeUnless { it is SparseTx && !it.covers(ownedNow, listedNow, heights) }
        val missing = heights.keys.filter { heldTx(it) == null }.shuffled(random)
        if (missing.isNotEmpty() && !limits.spent()) source.prefetch(missing, maxHeldBytes) { limits.spent() }
        for (txid in heights.keys.shuffled(random)) {
            val cached = heldTx(txid)
            val tx = if (cached != null) cached else {
                if (limits.spent()) { complete = false; break }
                try {
                    source.rawTx(txid)
                } catch (e: Transport.EgressBlocked) {
                    throw e
                } catch (e: AddressSource.TooLarge) {
                    oversize.add(txid)
                    if (e.saidBy.isNotEmpty()) oversizeBy[txid] = e.saidBy
                    continue
                } catch (e: AddressSource.NotReadThisPass) {
                    unread.add(txid)
                    continue
                } catch (e: IOException) {
                    complete = false
                    continue
                }
            }
            val size = sizes[txid] ?: tx.heldBytes
            if (tx.whole) held += size        // a summary is bounded by its own entry cap and is not counted against the bytes held
            if (held > maxHeldBytes) { complete = false; break }       // cached ones count too: invented payments cannot pile up
            read[txid] = tx
            readSizes[txid] = size
        }
        // Keep what pays the account, and what spends a coin that did; drop the rest, and what is no longer listed.
        val paying = read.filterValues { tx -> tx.outputs.any { Hex.encode(it.script) in owners } }
        txs.clear()
        sizes.clear()
        for ((txid, tx) in read) {
            val spends = tx.inputsWorthReading().any { input ->
                val parent = paying[Hex.encode(input.prevHash.reversedArray())]
                parent != null && parent.outputs.getOrNull(input.prevIndex.toInt())?.let { Hex.encode(it.script) in owners } == true
            }
            if (txid in paying || spends) { txs[txid] = tx; sizes[txid] = readSizes.getValue(txid) }
        }
        proofs.keys.retainAll(txs.keys)
        settled.keys.retainAll(txs.keys)
        provenAt.keys.retainAll(txs.keys)
        proofAsked.keys.retainAll(txs.keys)
        provenPin.keys.retainAll(txs.keys)

        // What the transactions kept show used, mined or not: the most the index reported may move.
        val shown = mutableMapOf(WatchOnly.RECEIVE_CHAIN to -1L, WatchOnly.CHANGE_CHAIN to -1L)
        fun saw(script: ByteArray) { owners[Hex.encode(script)]?.let { (c, i) -> shown[c] = maxOf(shown.getValue(c), i) } }
        for (tx in txs.values) {
            for (out in tx.outputs) saw(out.script)
            for (input in tx.inputsWorthReading()) txs[Hex.encode(input.prevHash.reversedArray())]?.outputs?.getOrNull(input.prevIndex.toInt())?.let { saw(it.script) }
        }

        val spent = HashSet<String>()
        for (tx in txs.values) {
            // Only the kept inputs: a placeholder added "0101…:0" to the spent set, which was junk
            // nothing could ever match (review finding 6, 2026-12-15).
            for (input in tx.inputsWorthReading()) spent.add(Hex.encode(input.prevHash.reversedArray()) + ":" + input.prevIndex)
        }
        val states = HashMap<String, State>()                          // each transaction's, once a pass
        fun stateFor(txid: String, tx: Tx): State? =
            states[txid] ?: stateOf(txid, tx, limits)?.also { states[txid] = it }
        fun proved(txid: String) = states[txid].let { it == State.CONFIRMED || it == State.IMMATURE }
        // The height shown for a transaction: the one its proof folded at, else the highest a source gave.
        fun heightOf(txid: String): Int = if (proved(txid)) provenAt[txid] ?: heights.getValue(txid) else heights.getValue(txid)
        // The depth kept moves as a restore walks: only along PROVEN use, each step at most [gap] past the one
        // before, upward from where it was. A proven payment further out shows as a coin and moves nothing. Only a
        // transaction that would move it is proven for it, the highest index in reach first and before the coins,
        // so a pass short of proofs or segments still finds the depth, and a later pass, or one after a restart,
        // asks for no proof the depth already counts.
        class Paying(val txid: String, val tx: Tx, val paid: List<Pair<Long, Long>>)
        val payers = heights.keys.mapNotNull { txid ->
            val tx = txs[txid] ?: return@mapNotNull null
            if (claims[txid].isNullOrEmpty()) return@mapNotNull null
            Paying(txid, tx, tx.outputs.mapNotNull { owners[Hex.encode(it.script)] }).takeIf { it.paid.isNotEmpty() }
        }
        val start = known.toMap()
        val provenIdx = mapOf(WatchOnly.RECEIVE_CHAIN to java.util.TreeSet<Long>(), WatchOnly.CHANGE_CHAIN to java.util.TreeSet<Long>())
        fun reach(chain: Long): Long {
            var k = start.getValue(chain)
            for (i in provenIdx.getValue(chain)) if (i > k && i <= k + gap) k = i
            return k
        }
        fun moveKnown(): Boolean {
            var moved = false
            for (chain in known.keys.toList()) {
                val k = reach(chain)
                if (k > known.getValue(chain)) { known[chain] = k; moved = true }
            }
            return moved
        }
        val tried = HashSet<String>()
        depth@ while (true) {
            var progress = false
            for (chain in known.keys.toList()) {
                val k = known.getValue(chain)
                fun inReach(p: Paying) = p.paid.filter { it.first == chain && it.second in k + 1..k + gap }.maxOfOrNull { it.second }
                val window = payers.filter { it.txid !in tried && inReach(it) != null }.sortedByDescending { inReach(it) }
                for (p in window) {
                    tried.add(p.txid)
                    val s = stateFor(p.txid, p.tx)
                    if (s == null) { complete = false; break@depth }
                    if (s == State.CONFIRMED || s == State.IMMATURE) {
                        for ((c, i) in p.paid) provenIdx.getValue(c).add(i)
                        if (moveKnown()) { progress = true; break }
                    }
                }
            }
            if (!progress) break
        }

        val setAside = ArrayList<SetAside>()
        for (txid in oversize) for ((c, i) in listedAt.getValue(txid)) setAside.add(SetAside(c, i, SetAsideReason.TRANSACTION_TOO_LARGE, txid, heights.getValue(txid).coerceAtLeast(0), by = oversizeBy[txid].orEmpty()))
        for ((txid, tx) in read) if (tx is SparseTx && tx.droppedOutputs > 0) for ((c, i) in listedAt.getValue(txid))
            setAside.add(SetAside(c, i, SetAsideReason.COINS_NOT_READ, txid, unread = tx.droppedOutputs, unreadSats = tx.droppedSats))
        for (txid in unread) for ((c, i) in listedAt.getValue(txid)) setAside.add(SetAside(c, i, SetAsideReason.BUSY_BUDGET, txid, heights.getValue(txid).coerceAtLeast(0)))
        for ((at, b) in busyAt) when (b) {
            is AddressSource.Busy.SetAside ->
                setAside.add(SetAside(at.first, at.second, if (at in floored) SetAsideReason.TOO_MANY_TRANSACTIONS else b.reason))
            is AddressSource.Busy.Unspent ->
                if (b.unread > 0) setAside.add(SetAside(at.first, at.second, SetAsideReason.COINS_NOT_READ, unread = b.unread, unreadSats = b.unreadSats))
        }
        fun isSetAside(chain: Long, index: Long, height: Int) = setAside.any { it.covers(chain, index, height) }
        val coins = ArrayList<Coin>()
        var total = 0L
        var believable = true
        coins@ for (txid in heights.keys) {
            val tx = txs[txid] ?: continue
            var state: State? = null
            for ((vout, out) in tx.outputs.withIndex()) {
                val (chain, index) = owners[Hex.encode(out.script)] ?: continue
                if ("$txid:$vout" in spent) continue
                if (isSetAside(chain, index, heights.getValue(txid))) continue    // named in the pass's set-aside list, never counted
                val busy = busyAt[chain to index] as? AddressSource.Busy.Unspent
                if (busy != null) { if ("$txid:$vout" !in busy.outpoints) continue }   // read by its unspent list: only what that lists can be a coin
                else if ((chain to index) !in readOk) { complete = false; continue }   // its own history was not read: a spender may be there
                total += out.value                                     // each at most 21M coins: no overflow
                if (total > Tx.MAX_SATS) { complete = false; believable = false; break@coins }   // more than there are: not to be believed
                val s = state ?: stateFor(txid, tx).also { state = it }
                if (s == null) { complete = false; break@coins }      // the pass's limits ran out
                coins.add(Coin(txid, vout, out.value, chain, index, heightOf(txid), s, if (proved(txid)) provenPin[txid] else null))
            }
        }
        val knownReceive = known.getValue(WatchOnly.RECEIVE_CHAIN)
        val knownChange = known.getValue(WatchOnly.CHANGE_CHAIN)
        if (!complete) {
            val sound = believable && read.size == heights.size - oversize.size - unread.size && setAside.isEmpty()
            return Incomplete(knownReceive, knownChange, if (sound) coins.filter { it.state == State.CONFIRMED } else emptyList())
        }
        fun reported(chain: Long) = maxOf(known.getValue(chain), minOf(shown.getValue(chain), known.getValue(chain) + gap - 1))
        val receive = reported(WatchOnly.RECEIVE_CHAIN)

        // Every transaction of the account for the history. A state is only the one this pass proved: a row with no
        // coin is asked a proof only for the newest [MAX_ROW_PROOFS] with none held (the ledger keeps what it pinned).
        val records = ArrayList<TxRecord>()
        val wantedSpends = proveSpendsOf()
        val rowProofs = heights.keys.filter { it !in states && !provenPin.containsKey(it) && !claims[it].isNullOrEmpty() }
            .sortedByDescending { heights.getValue(it) }.take(MAX_ROW_PROOFS).toSet()
        for (txid in heights.keys) {
            val tx = txs[txid] ?: continue
            val height = heightOf(txid)
            val spends = if (wantedSpends.isEmpty()) emptyList() else
                tx.inputsWorthReading().map { Hex.encode(it.prevHash.reversedArray()) + ":" + it.prevIndex }.filter { it in wantedSpends }
            val state = states[txid] ?: if (spends.isNotEmpty() || txid in rowProofs) stateFor(txid, tx) else null
            var delta = 0L
            for (out in tx.outputs) if (Hex.encode(out.script) in owners) delta += out.value
            for (input in tx.inputsWorthReading()) {
                val parent = txs[Hex.encode(input.prevHash.reversedArray())]?.outputs?.getOrNull(input.prevIndex.toInt()) ?: continue
                if (Hex.encode(parent.script) in owners) delta -= parent.value
            }
            val time = if (height > 0) (store.header(height) ?: older?.first?.header(height))?.time else null
            records.add(TxRecord(txid, height, state, delta, time, tx.outputs.mapNotNull { owners[Hex.encode(it.script)] }.distinct(),
                if (proved(txid)) provenPin[txid] else null, spends))
        }
        return Complete(coins, receive, reported(WatchOnly.CHANGE_CHAIN), knownReceive, knownChange,
            beyondProven = shown.getValue(WatchOnly.RECEIVE_CHAIN) > receive,
            transactions = records, usedReceiveIndices = usedAt.getValue(WatchOnly.RECEIVE_CHAIN),
            usedChangeIndices = usedAt.getValue(WatchOnly.CHANGE_CHAIN), seenReceive = shown.getValue(WatchOnly.RECEIVE_CHAIN),
            setAside = setAside)
    }

    /** What the source is asked by at (chain, index): the address. Derived once, its script remembered as the account's. */
    private fun addressAt(chain: Long, index: Long): String {
        val (address, script) = addresses.getOrPut(chain to index) {
            val pubKey = fixedKeys?.get(index.toInt()) ?: chainNodes.getValue(chain)!!.child(index).pubKey
            Address.p2pkh(pubKey, addressVersion) to Hex.encode(TxBuilder.p2pkhScript(pubKey))
        }
        owners[script] = chain to index                                // the account's only once asked this pass
        return address
    }

    /**
     * The state of [tx]'s coins, or null when the pass's limits ran out before it could say. A transaction the
     * sources gave at several heights is proven if a proof folds to the header held at ANY of them, the highest
     * first, at most [MAX_PROOF_TRIES] proofs that do not fold: one liar cannot keep a real coin unproven.
     */
    private fun stateOf(txid: String, tx: Tx, limits: Limits): State? {
        val mined = claims[txid]
        if (mined.isNullOrEmpty()) return State.UNCONFIRMED
        // The 64-byte leaf (CVE-2017-12842 class, [Tx.MERKLE_AMBIGUOUS_SIZE]): never proven by a path.
        if (tx.sizeBytes == Tx.MERKLE_AMBIGUOUS_SIZE) return State.UNPROVEN
        val reachable = mined.filter { it <= store.tipHeight }          // above the tip the store has not reached it yet
        settled[txid]?.let { h -> if (h in reachable) return proven(txid, tx, h, null) }   // below the pack: proven for good
        val tries = IntArray(1)
        for (h in reachable) {
            if (tries[0] >= MAX_PROOF_TRIES) break
            val s = stateAt(txid, tx, h, limits, tries) ?: return null
            if (s != State.UNPROVEN) return s
        }
        return State.UNPROVEN
    }

    /** [stateOf] at one height: UNPROVEN when no proof folds there, null when the limits ran out. */
    private fun stateAt(txid: String, tx: Tx, height: Int, limits: Limits, tries: IntArray): State? {
        var header = store.header(height) ?: older?.first?.header(height)
        // A proof held is checked against the header now held, and asked for again if the chain changed
        // under it; with no proof, one is asked for before any header below the pack is: a coin
        // without a proof costs the header source nothing.
        var proof = proofs[txid]?.takeIf { proofAsked[txid] == height }
        if (proof != null && header != null) {
            if (Tsc.verify(txid, proof, header)) return proven(txid, tx, height, header)
            proofs.remove(txid)
            proofAsked.remove(txid)
            proof = null
        }
        if (proof == null) {
            while (true) {
                if (limits.spent()) return null
                val got = try {
                    source.proof(txid, height)
                } catch (e: Transport.EgressBlocked) {
                    throw e
                } catch (e: IOException) {
                    null
                } ?: return State.UNPROVEN
                if (header == null) { proof = got; proofs[txid] = got; proofAsked[txid] = height; break }   // kept until its header is had, or it fails
                if (Tsc.verify(txid, got, header)) { proofs[txid] = got; proofAsked[txid] = height; return proven(txid, tx, height, header) }
                source.rejectProof(txid)                               // a branch that does not fold: that source is marked, another is asked
                if (++tries[0] >= MAX_PROOF_TRIES) return State.UNPROVEN
            }
        }
        if (header == null) {
            val (below, from) = older ?: return State.UNPROVEN
            val segment = below.segmentOf(height) ?: return State.UNPROVEN
            if (segment in limits.triedSegments || limits.triedSegments.size >= MAX_SEGMENTS_PER_PASS) return State.UNPROVEN
            limits.triedSegments.add(segment)
            if (limits.spent()) return null
            header = try { fetchOlder(below, from, txid, height, limits) } catch (e: IOException) { null } ?: return State.UNPROVEN   // blocked or refused
        }
        // The header is in hand now, so a proof that does not verify is one SOURCE's bad proof, not
        // a verdict on the transaction. This used to spend one try and return UNPROVEN, so a single
        // dishonest or faulty indexer could keep a legitimate below-checkpoint transaction
        // unproven for the whole pass (review finding 5, 2026-12-15). It now does what the loop
        // above does with a header already held: mark that source and ask another, up to
        // MAX_PROOF_TRIES in total. It still cannot accept a bad proof, every answer goes through
        // Tsc.verify against the same header.
        while (!Tsc.verify(txid, proof!!, header)) {
            proofs.remove(txid); proofAsked.remove(txid); source.rejectProof(txid)
            if (++tries[0] >= MAX_PROOF_TRIES) return State.UNPROVEN
            if (limits.spent()) return null
            proof = try {
                source.proof(txid, height)
            } catch (e: Transport.EgressBlocked) {
                throw e
            } catch (e: IOException) {
                null
            } ?: return State.UNPROVEN
        }
        proofs[txid] = proof!!
        proofAsked[txid] = height
        return proven(txid, tx, height, header)
    }

    /**
     * The header at [height] from below the pack. First the source that served [txid]'s proof is asked, on that proof's own
     * circuit (it already knows the height, and no circuit is shared between two buckets or wallets); only when that gives
     * none are the header feeds asked, each fetch on a circuit group of a fresh tag, never one shared with another fetch.
     */
    private fun fetchOlder(below: OlderHeaders, from: HeaderFeed, txid: String, height: Int, limits: Limits): BlockHeader? {
        val tag = TorGroups.tag("older\u0000" + Hex.encode(ByteArray(16).also { random.nextBytes(it) }))
        val feeds = (listOf(from) + limits.feeds).map { it.withIdentity(tag) }
        val own = source.headerFeed(txid) ?: return below.fetch(height, feeds.first(), feeds.drop(1))
        return below.fetch(height, own, feeds)
    }

    /**
     * [tx]'s state, its proof having folded to [header] at [height]: below the pack, where the ladder fixes the
     * header, for good. The hash of that header is kept as the pin the coin is held to.
     */
    private fun proven(txid: String, tx: Tx, height: Int, header: BlockHeader?): State {
        if (height < store.baseHeight) {
            settled[txid] = height
            provenPin[txid] = "-"
        } else if (header != null) {
            provenPin[txid] = header.hashHex()
        }
        provenAt[txid] = height
        return matured(tx, height)
    }

    /** CONFIRMED, or IMMATURE while a coinbase's coins are under [COINBASE_MATURITY] deep. */
    private fun matured(tx: Tx, height: Int): State {
        val coinbase = tx.inputs.size == 1 && tx.inputs[0].prevIndex == 0xffffffffL && tx.inputs[0].prevHash.all { it == 0.toByte() }
        return if (coinbase && store.tipHeight - height + 1 < COINBASE_MATURITY) State.IMMATURE else State.CONFIRMED
    }

    companion object {
        /** The most proofs asked of different sources for one transaction in a pass, while none folds. */
        const val MAX_PROOF_TRIES = 3
        /** Mined rows with no coin and no earlier proof that one pass asks a proof for, newest first. */
        const val MAX_ROW_PROOFS = 20

        /** The most rounds of a pass. */
        const val MAX_ROUNDS = 50

        /** The most transactions one pass lists, the bytes of replies it reads, and how long it takes. */
        const val MAX_TXS = 10_000
        const val MAX_PASS_BYTES = 64L * 1024 * 1024
        const val PASS_DEADLINE_MS = 20L * 60 * 1000

        /** The most bytes of transactions one pass uses, cached or fetched: they are kept in memory. */
        const val MAX_HELD_BYTES = 16L * 1024 * 1024

        /** An address with more lines than this goes to its unspent list when the pass lists more transactions than it will read. */
        const val BUSY_FLOOR = 100

        /** The most segments of older headers one pass tries: they hint at where old coins are. */
        const val MAX_SEGMENTS_PER_PASS = 4

        /** The deepest index asked on a chain. */
        const val MAX_INDEX = 100_000L

        /** How deep a coinbase's coins must be before they can be spent: the network's rule. */
        const val COINBASE_MATURITY = 100
    }
}
