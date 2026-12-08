// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import io.github.rexstarbsv.simplysats.core.AddressSource
import io.github.rexstarbsv.simplysats.core.BlockHeader
import io.github.rexstarbsv.simplysats.core.EgressPolicy
import io.github.rexstarbsv.simplysats.core.HeaderFeed
import io.github.rexstarbsv.simplysats.core.RawHeaders
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Merkle
import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.SparseTx
import io.github.rexstarbsv.simplysats.core.Tsc
import io.github.rexstarbsv.simplysats.core.Tx
import io.github.rexstarbsv.simplysats.core.WatchOnlyScan
import java.io.IOException

/** The most coins of a busy address whose transactions are fetched and proven in a pass: the largest ones, the rest named as unread. */
const val BUSY_COIN_READS = 100

/** Passes a busy address is read by its unspent list before its history is tried whole again. */
const val BUSY_RETRY_PASSES = 8

/** After this many reads in one pass that gave not one byte (each costs the idle time, 20 s), an operator is asked last for the rest of the pass. Not a mark: silence proves nothing. */
const val SILENT_READS_LIMIT = 2

/**
 * The most kept inputs and outputs of all summaries held together: heap for them is bounded whatever the number of long transactions. 40,000 coins
 * is also what the saved scan state holds comfortably (about 6 MB of its 16 MiB largest record), so a flood of coins cannot make the state unsavable.
 */
const val MAX_SUMMARY_ENTRIES = 40_000

/** The branch a server sent as the TSC proof [Tsc.verify] checks: the one fold, whoever asks. */
fun MerkleClaim.toTsc(): Tsc.Proof {
    val probe = Tsc.Proof(position, branch, "", Tsc.TargetType.MERKLE_ROOT)
    val root = Tsc.root(Hex.encode(txid.reversedArray()), probe) ?: ByteArray(32)
    return Tsc.Proof(position, branch, Hex.encode(root.reversedArray()), Tsc.TargetType.MERKLE_ROOT)
}

/**
 * The production [MerkleProofChecker]: the bytes must hash to the txid and not be 64 long, and the branch must fold
 * ([Tsc.verify], the same check the scan makes) to the merkle root of the header held at the claim's height.
 */
class StoreProofChecker(private val header: (Int) -> BlockHeader?) : MerkleProofChecker {
    override fun check(rawTx: ByteArray, claim: MerkleClaim): ProofOutcome {
        if (rawTx.size == Tx.MERKLE_AMBIGUOUS_SIZE || !Merkle.sha256d(rawTx).contentEquals(claim.txid)) return ProofOutcome.Invalid
        val held = header(claim.height) ?: return ProofOutcome.NoHeader
        return if (Tsc.verify(Hex.encode(claim.txid.reversedArray()), claim.toTsc(), held)) ProofOutcome.Proven else ProofOutcome.Invalid
    }
}

/**
 * The scan's [AddressSource] over ElectrumX servers. Histories go through the [LookupEngine]'s buckets, operator
 * assignment and circuits, one round at a time in one [LookupEngine.Pass]; no operator is asked about an address it
 * was not assigned. A transaction and its merkle branch are asked of an operator that listed it, on the circuit of
 * the bucket that asked about its address; a source that sends bytes or a branch that cannot be true is marked, and
 * the next ranked operator is asked in its place. With [purpose] RESTORE every address goes to two operators and a
 * transaction counts once either listed it.
 */
class ElectrumAddressSource(
    private val engine: LookupEngine,
    private val purpose: Purpose = Purpose.ROUTINE,
    /** The phone's own held header tip. With none given nobody is named for leaving out a transaction. */
    private val tip: () -> Int = { 0 },
    private val lag: Int = LAG_BLOCKS,
) : AddressSource {
    private class Route(val operator: Operator, val circuit: Circuit)

    override val bytesRead: Long get() = engine.bytesRead

    private var pass: LookupEngine.Pass? = null
    private val cache = HashMap<String, List<AddressSource.Entry>>()
    private val routes = HashMap<String, MutableList<Route>>()
    private val fallbackAdded = HashSet<String>()
    private val claimed = HashMap<String, LinkedHashMap<Int, LinkedHashSet<String>>>()   // txid -> each height an operator gave it -> who
    private val addressOf = HashMap<String, String>()
    private val txs = HashMap<String, Tx>()
    private val proofTried = HashMap<String, MutableSet<String>>()
    private val proofFrom = HashMap<String, String>()
    private val proofRoute = HashMap<String, Route>()

    private val reporters = HashMap<Pair<String, String>, LinkedHashSet<String>>()           // (txid, address) -> the operators that listed it in that address's history, kept across passes

    /** Every operator that listed [txid] in the history of [address] in a pass of this source: the ones a later check must not ask about the coin at that address. */
    fun reportersAt(txid: String, address: String): Set<String> = reporters[txid to address]?.toSet().orEmpty()

    /** Transactions an operator sent in a reply over the cap. Kept between passes, so each is read at most once; pruned when no longer listed. */
    private val oversize = HashSet<String>()

    /** Transactions this pass cut short for want of the big budget: not asked again in it. */
    private val unread = HashSet<String>()

    private var interest = TxInterest(emptySet(), emptySet())

    /** Transactions too long to hold, as the summary of what the wallet needs of each, kept between passes so each is read once. */
    private val summaries = HashMap<String, SparseTx>()

    private var interestHeights: Map<String, Int> = emptyMap()

    override fun interest(ownedScripts: Set<String>, listed: Set<String>, heights: Map<String, Int>) {
        interest = TxInterest(ownedScripts, listed)
        interestHeights = heights
    }

    /** Operators that sent more than the limit for a txid. One operator's say is a claim: another is asked before the transaction is set aside. */
    private val bigClaims = HashMap<String, LinkedHashSet<String>>()

    /** Long reads that were cut, stalled or too slow: per txid and operator how often, and how many bytes the last one sent. A strike moves the txid to the next operator, nothing more. */
    private val cuts = HashMap<String, HashMap<String, Int>>()
    private val cutSent = HashMap<String, HashMap<String, Long>>()

    /** Passes left before a txid whose long reads were cut three times is tried again. */
    private val cooldown = HashMap<String, Int>()

    /** Operators a read of was cut this pass (too slow, stalled, closed, or over its share): asked last for every txid for the rest of the pass. */
    private val slowNow = HashSet<String>()

    /** The order routes are tried in: fewest strikes first. An operator that sent no byte is behind every one that sent some, an operator cut this pass behind every one not cut, and the more silent reads the further back. */
    private fun strikes(txid: String, route: Route): Int {
        val silent = pass?.silentReads(route.operator.id) ?: 0
        return (cuts[txid]?.get(route.operator.id) ?: 0) + silent * 100 +
            (if (route.operator.id in slowNow) 1_000 else 0) + (if (silent >= SILENT_READS_LIMIT) 2_000 else 0)
    }
    private fun strike(txid: String, op: String, sent: Long) {
        cuts.getOrPut(txid) { HashMap() }.merge(op, 1, Int::plus)
        cutSent.getOrPut(txid) { HashMap() }[op] = sent
        slowNow += op
    }

    /** What a served transaction says of the operators that were cut for it: one that had sent more than the whole of it (as hex) was not sending it. */
    private fun served(txid: String, tx: Tx) {
        bigClaims.remove(txid)?.forEach { mark(it) }
        cutSent.remove(txid)?.forEach { (op, sent) -> if (sent > 2L * tx.sizeBytes + 1_024) mark(op) }
        cuts.remove(txid)
    }

    /** Kept kept-entry counts of every summary: past [MAX_SUMMARY_ENTRIES] together, the next is set aside rather than held. */
    private fun summaryEntries(): Int = summaries.values.sumOf { it.keptCount }

    override val longReadMillis: Long get() = pass?.longReadMs ?: 0L

    /** How each busy address was read this pass. */
    private val busyNow = HashMap<String, AddressSource.Busy>()

    /** Addresses an operator said list more than a reply holds, and the passes since: read by their unspent lists until [BUSY_RETRY_PASSES] have gone, then tried whole again. */
    private val busyKnown = HashMap<String, Int>()

    override fun busy(address: String): AddressSource.Busy? = busyNow[address]

    override fun readUnspentOnly(addresses: List<String>) {
        for (a in addresses) { busyKnown[a] = 0; cache.remove(a); busyNow.remove(a) }
        histories(addresses)
    }

    private val badNow = HashSet<String>()
    private val marks = LinkedHashMap<String, Int>()
    private val disagree = LinkedHashSet<String>()
    private val omitted = LinkedHashMap<String, LinkedHashSet<String>>()

    /** How often each operator was caught sending bytes, a branch or a reply that cannot be true, since this source was made. */
    val badSources: Map<String, Int> get() = marks.toMap()

    private fun count(id: String) { marks[id] = (marks[id] ?: 0) + 1 }

    /** An operator caught sending bytes or a reply that cannot be true is left out for the rest of the pass, and counted. */
    private fun mark(id: String) { badNow += id; count(id) }

    private val asked = LinkedHashSet<String>()
    private val failed = LinkedHashSet<String>()

    /** How many operators were asked in the passes of this source, and how many of those read every address they were given. */
    val sourcesAsked: Int get() = asked.size
    val sourcesAnswered: Int get() = (asked - failed).size

    /** Operators that left out a mined transaction (at least [LAG_BLOCKS] under the tip) another operator reported: candidates, named only on a proof. */
    val disagreeing: Set<String> get() = disagree.toSet()

    /** For each operator in [disagreeing], the txids it left out. */
    val omissions: Map<String, Set<String>> get() = omitted.mapValues { it.value.toSet() }

    /** Drops what was held against any operator: a scan that one operator's unproven word carried on blames neither. */
    fun forgetDisagreement() { disagree.clear(); omitted.clear() }

    private var stalledLast = false

    /** True when the last pass of this source ended because no operator answered for the stall bound. */
    val stalled: Boolean get() = pass?.stalled ?: stalledLast

    private fun pass(): LookupEngine.Pass = pass ?: engine.newPass(unbounded = purpose == Purpose.RESTORE || purpose == Purpose.SWEEP_IMPORT).also { pass = it; stalledLast = false }

    override fun beginPass() { pass() }

    override fun endPass() {
        stalledLast = pass?.stalled ?: stalledLast
        pass?.close()
        pass = null
        if (claimed.isNotEmpty()) { oversize.retainAll(claimed.keys); summaries.keys.retainAll(claimed.keys); bigClaims.keys.retainAll(claimed.keys); cuts.keys.retainAll(claimed.keys); cutSent.keys.retainAll(claimed.keys) }
        for (k in cooldown.keys.toList()) { val v = cooldown.getValue(k) - 1; if (v <= 0) cooldown.remove(k) else cooldown[k] = v }
        cache.clear(); routes.clear(); fallbackAdded.clear(); claimed.clear(); addressOf.clear(); txs.clear()
        proofTried.clear(); proofFrom.clear(); proofRoute.clear(); badNow.clear(); unread.clear(); busyNow.clear(); secondAsked.clear(); slowNow.clear()
        for (k in busyKnown.keys.toList()) busyKnown[k] = busyKnown.getValue(k) + 1
    }

    /** The engine as [RestoreScan] asks it, every report also read into this source so the scan that follows asks nothing twice. */
    fun lookups(): Lookups = Lookups { addresses, p ->
        val report = pass().lookup(addresses, p)
        absorb(report)
        report
    }

    override fun history(address: String): List<AddressSource.Entry> =
        histories(listOf(address))[address] ?: throw AddressSource.AddressSourceError("the history could not be read")

    override fun histories(addresses: List<String>): Map<String, List<AddressSource.Entry>?> {
        var todo = addresses.filter { it !in cache }.distinct()
        // What an operator's cap deferred is asked again, on fresh buckets and circuits, until nothing is deferred: a
        // wallet of any size completes a pass. Each round is still held to the engine's request cap and deadline.
        while (todo.isNotEmpty()) {
            val known = busyKnown.filterValues { it < BUSY_RETRY_PASSES }.keys
            val report = pass().lookup(todo, purpose, known)
            if (absorb(report)) throw Transport.EgressBlocked("no route to any source")
            val deferred = report.deferred.map { it.address }.toSet()
            val next = todo.filter { it in deferred && it !in cache }
            if (next.isEmpty() || next.size >= todo.size) break
            todo = next
        }
        secondSourceForBusy(addresses)
        return addresses.associateWith { cache[it] }
    }

    /**
     * An address both lists of whose operator are too long is asked of the next ranked operator once, for its unspent list: that
     * operator learns this address (no one else has), and the user is told so (docs/reference/lookups-and-privacy.md).
     */
    private fun secondSourceForBusy(addresses: List<String>) {
        if (purpose != Purpose.ROUTINE) return
        val both = addresses.filter { (busyNow[it] as? AddressSource.Busy.SetAside)?.reason == WatchOnlyScan.SetAsideReason.HISTORY_TOO_LONG && it !in secondAsked }
        if (both.isEmpty()) return
        secondAsked += both
        val report = try { pass().unspent(both, Purpose.SECOND_SOURCE, rank = 1) } catch (e: NotEnoughOperators) { return }
        for ((address, list) in report.answers) {
            val listed = list.filterIsInstance<UnspentAnswer.Listed>().firstOrNull() ?: continue
            takeBusy(address, listOf(OperatorAnswer.Busy(listed.operatorId, listed.coins, BusyWhy.LISTED)), null)
        }
    }

    private val secondAsked = HashSet<String>()

    /** Reads a report in; true when something failed for want of a route. */
    private fun absorb(report: LookupReport): Boolean {
        var blocked = false
        val deferred = report.deferred.map { it.address }.toSet()
        for ((address, list) in report.answers) {
            for (a in list) { asked += a.operatorId; if (a is OperatorAnswer.Failed) failed += a.operatorId }
            val ok = list.filterIsInstance<OperatorAnswer.Answered>()
            val busy = list.filterIsInstance<OperatorAnswer.Busy>()
            if (ok.size + busy.size != list.size) {
                if (list.any { it is OperatorAnswer.Failed && it.reason == FailReason.BLOCKED }) blocked = true
                // A paper key is read by every operator and what any of them lists is proven here before it counts, so
                // the ones that answered are used; the screen says how many did.
                if (!(purpose == Purpose.SWEEP_KEY && ok.isNotEmpty())) continue
            }
            if (address in deferred) continue
            if (busy.isNotEmpty()) busyKnown[address] = 0
            if (ok.isEmpty()) {
                if (busy.isNotEmpty()) takeBusy(address, busy, report)
                continue
            }
            val byTxid = LinkedHashMap<String, LinkedHashMap<Int, LinkedHashSet<String>>>()
            for (a in ok) for (h in a.history) byTxid.getOrPut(h.txid) { LinkedHashMap() }.getOrPut(maxOf(h.height, 0)) { LinkedHashSet() }.add(a.operatorId)
            take(address, byTxid, report)
            for ((op, txids) in report.blamable(address, tip(), lag)) { disagree += op; omitted.getOrPut(op) { LinkedHashSet() } += txids }
        }
        report.flagged.forEach { mark(it) }
        return blocked
    }

    /** One address's lines, as the operators gave them, read into the caches. */
    private fun take(address: String, byTxid: Map<String, Map<Int, Set<String>>>, report: LookupReport?) {
        cache[address] = byTxid.flatMap { (txid, hs) -> hs.keys.map { AddressSource.Entry(txid, it) } }
        for ((txid, hs) in byTxid) {
            val seen = claimed.getOrPut(txid) { LinkedHashMap() }
            for ((height, who) in hs) {
                seen.getOrPut(height) { LinkedHashSet() }.addAll(who)
                reporters.getOrPut(txid to address) { LinkedHashSet() }.addAll(who)
            }
            addressOf.putIfAbsent(txid, address)
            val list2 = routes.getOrPut(txid) { ArrayList() }
            for (p in report?.placements?.get(address).orEmpty()) {
                val op = engine.spreader.operators.firstOrNull { it.id == p.operatorId } ?: continue
                if (list2.none { it.operator.id == op.id && it.circuit.token == p.circuit.token }) list2 += Route(op, p.circuit)
            }
        }
    }

    /**
     * An address whose every answer was "too many lines": read by the unspent list one operator gave (the largest [BUSY_COIN_READS]
     * coins, the rest counted and named as unread), or set aside with its reason when no list could be read.
     */
    private fun takeBusy(address: String, answers: List<OperatorAnswer.Busy>, report: LookupReport?) {
        val lists = answers.filter { it.unspent != null }
        val listed = lists.firstOrNull()
        if (listed == null) {
            val why = if (answers.any { it.why == BusyWhy.BOTH_TOO_LONG }) WatchOnlyScan.SetAsideReason.HISTORY_TOO_LONG else WatchOnlyScan.SetAsideReason.BUSY_BUDGET
            busyNow[address] = AddressSource.Busy.SetAside(why)
            cache[address] = emptyList()
            return
        }
        // what any operator listed counts (as for a paper key in history mode): each coin is still proven before it is counted
        val union = LinkedHashMap<Pair<String, Int>, Pair<UnspentEntry, String>>()
        for (a in lists) for (u in a.unspent!!) union.putIfAbsent(u.txid to u.vout, u to a.operatorId)
        val sorted = union.values.sortedByDescending { it.first.value }
        val read = sorted.take(BUSY_COIN_READS)
        val rest = sorted.drop(BUSY_COIN_READS)
        busyNow[address] = AddressSource.Busy.Unspent(read.map { "${it.first.txid}:${it.first.vout}" }.toSet(), rest.size, rest.sumOf { it.first.value })
        val byTxid = LinkedHashMap<String, LinkedHashMap<Int, LinkedHashSet<String>>>()
        for ((u, op) in read) byTxid.getOrPut(u.txid) { LinkedHashMap() }.getOrPut(maxOf(u.height, 0)) { LinkedHashSet() }.add(op)
        take(address, byTxid, report)
    }

    /** The routes to try for [txid]: the buckets that listed it, then the other ranked operators on circuits of their own. */
    private fun candidates(txid: String): List<Route> {
        val list = routes.getOrPut(txid) { ArrayList() }
        if (fallbackAdded.add(txid)) {
            val address = addressOf[txid]
            if (address != null) {
                for (op in engine.spreader.ranked(address)) {
                    if (list.none { it.operator.id == op.id }) list += Route(op, engine.freshCircuit(purpose.traffic))
                }
            }
        }
        return list.filter { it.operator.id !in badNow }
    }

    override fun rawTx(txid: String): Tx {
        txs[txid]?.let { return it }
        summaries[txid]?.let { if (it.covers(interest.owned, interest.listed, interestHeights)) return it else summaries.remove(txid) }
        if (txid in oversize) throw AddressSource.TooLarge(bigClaims[txid].orEmpty().toSet())
        if (txid in unread || (cooldown[txid] ?: 0) > 0) throw AddressSource.NotReadThisPass()
        var last: IOException? = null
        var capped = false
        val tried = HashSet<Route>()
        val failedOps = HashSet<String>()
        while (true) {
            // ranked again before every read: what the reads so far taught (silence, a cut) counts for the next, whatever circuit it is on
            val r = candidates(txid).filter { it !in tried && it.operator.id !in bigClaims[txid].orEmpty() }
                .minWithOrNull(compareBy<Route> { it.operator.id in failedOps }.thenBy { strikes(txid, it) }) ?: break
            tried += r
            try {
                val tx = pass().withClient(r.operator, r.circuit) { it.transactionStreamed(txid, interest) }
                // served within the limit what others said was over it: they are marked as sources that send what cannot be true
                served(txid, tx)
                // over the cap for all summaries together: set aside once, here, with the transaction that hashed right; no other operator is asked for it
                if (tx is SparseTx && summaryEntries() + tx.keptCount > MAX_SUMMARY_ENTRIES) { oversize += txid; capped = true; break }
                return tx.also { keep(txid, it) }
            } catch (e: LongReadCut) {
                strike(txid, r.operator.id, e.received)
                last = e
            } catch (e: BigBudgetSpent) {
                unread += txid
                throw AddressSource.NotReadThisPass()
            } catch (e: Transport.EgressBlocked) {
                throw e
            } catch (e: TxTooLarge) {
                if (e.verified) { oversize += txid; throw AddressSource.TooLarge() }     // its own bytes hashed right: the transaction itself is too much to keep
                // more bytes than the limit came in before any hash could be checked: that is a claim of this operator, not yet a fact
                bigClaims.getOrPut(txid) { LinkedHashSet() } += r.operator.id
            } catch (e: ProtocolViolation) {
                mark(r.operator.id)
                last = e
            } catch (e: IOException) {
                failedOps += r.operator.id
                last = e
            }
        }
        if (capped) throw AddressSource.TooLarge()
        if (last is LongReadCut) {
            // every operator that could be asked was cut off in this read: left for a later pass, and after three cuts for a few passes
            if ((cuts[txid]?.values?.sum() ?: 0) >= 3) cooldown[txid] = 4
            unread += txid
            throw AddressSource.NotReadThisPass()
        }
        val claims = bigClaims[txid]
        if (claims != null && claims.isNotEmpty() && last == null) {
            // every operator that could be asked sent more than the limit: set aside, saying who said it
            oversize += txid
            throw AddressSource.TooLarge(claims.toSet())
        }
        throw last ?: AddressSource.AddressSourceError("no source could give the transaction")
    }

    private fun keep(txid: String, tx: Tx) { if (tx is SparseTx) summaries[txid] = tx else txs[txid] = tx }

    override fun prefetch(txids: List<String>, maxBytes: Long, stop: () -> Boolean) {
        val startBytes = engine.bytesRead
        val groups = LinkedHashMap<String, Pair<Route, MutableList<String>>>()
        for (txid in txids) {
            if (txid in txs || txid in oversize || txid in unread || summaries[txid]?.covers(interest.owned, interest.listed, interestHeights) == true) continue
            if ((cooldown[txid] ?: 0) > 0) continue
            val r = candidates(txid).minByOrNull { strikes(txid, it) } ?: continue
            groups.getOrPut(r.operator.id + "/" + r.circuit.token) { r to ArrayList() }.second += txid
        }
        for ((route, ids) in groups.values) {
            // the groups were made before any read: an operator that went silent, was cut or was caught lying since is not asked for what another operator can still be asked for (rawTx does that, behind the ranking)
            if (route.operator.id in badNow) continue
            val now = ids.filter { txid -> candidates(txid).let { c -> c.isNotEmpty() && strikes(txid, route) <= c.minOf { strikes(txid, it) } } }
            if (now.isEmpty()) continue
            try {
                pass().withClient(route.operator, route.circuit) { client ->
                    for (txid in now) {
                        if (stop() || engine.bytesRead - startBytes >= maxBytes) return@withClient
                        try {
                            val got = client.transactionStreamed(txid, interest)
                            served(txid, got)
                            if (got is SparseTx && summaryEntries() + got.keptCount > MAX_SUMMARY_ENTRIES) oversize += txid else keep(txid, got)
                        } catch (e: LongReadCut) {
                            strike(txid, route.operator.id, e.received)
                            throw e                                    // cut mid-line: the connection is dropped, the next operator is asked by rawTx
                        } catch (e: BigBudgetSpent) {
                            unread += txid
                            throw e                                    // cut mid-line: the connection is dropped
                        } catch (e: TxTooLarge) {
                            if (e.verified) oversize += txid else bigClaims.getOrPut(txid) { LinkedHashSet() } += route.operator.id
                            throw e                                    // the stream is out of step after a cut line: the connection is dropped, the rest is asked one by one
                        } catch (e: ProtocolViolation) {
                            mark(route.operator.id)
                            return@withClient
                        } catch (e: ServerRefused) {
                            continue
                        }
                    }
                }
            } catch (e: Transport.EgressBlocked) {
                throw e
            } catch (e: IOException) {
                continue
            }
            if (stop() || engine.bytesRead - startBytes >= maxBytes) return
        }
    }

    override fun proof(txid: String): Tsc.Proof? =
        claimed[txid]?.keys?.filter { it > 0 }?.maxOrNull()?.let { proof(txid, it) }

    /** Asked of the operators that gave this height first, then of the others: a liar's other height costs the honest ones nothing. */
    override fun proof(txid: String, height: Int): Tsc.Proof? {
        if (height <= 0) return null
        val tried = proofTried.getOrPut("$txid@$height") { HashSet() }
        val who = claimed[txid]?.get(height).orEmpty()
        for (r in candidates(txid).sortedBy { if (it.operator.id in who) 0 else 1 }) {
            if (r.operator.id in tried) continue
            try {
                val claim = pass().withClient(r.operator, r.circuit) { it.merkle(txid, height) }
                tried += r.operator.id
                proofFrom[txid] = r.operator.id
                proofRoute[txid] = r
                return claim.toTsc()
            } catch (e: Transport.EgressBlocked) {
                throw e
            } catch (e: ProtocolViolation) {
                count(r.operator.id)
                tried += r.operator.id
            } catch (e: ServerRefused) {
                tried += r.operator.id
            } catch (e: IOException) {
                continue
            }
        }
        return null
    }

    override fun headerFeed(txid: String): HeaderFeed? {
        val route = proofRoute[txid] ?: candidates(txid).firstOrNull() ?: return null
        return object : HeaderFeed {
            override val bytesRead: Long get() = 0L        // its replies are counted by the engine
            override fun tipHeight(): Int = throw IOException("no tip from this route")
            override fun batchOn(start: Int, parentHash: ByteArray, limit: Int, kind: EgressPolicy.TrafficKind): List<BlockHeader> {
                val raw = pass().withClient(route.operator, route.circuit) { it.blockHeaders(start, limit) }
                return RawHeaders.link(raw, start, parentHash, limit)
            }
        }
    }

    /** A branch that does not fold is held against its source for this transaction (another is asked) and counted. */
    override fun rejectProof(txid: String) {
        proofFrom[txid]?.let { count(it) }
    }
}
