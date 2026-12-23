// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.ledger

import io.github.rexstarbsv.simplysats.core.Chain
import io.github.rexstarbsv.simplysats.core.HeaderStore
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Keygen
import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.WatchOnly
import io.github.rexstarbsv.simplysats.core.WatchOnlyScan
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumAddressSource
import io.github.rexstarbsv.simplysats.core.electrum.LAG_BLOCKS
import io.github.rexstarbsv.simplysats.core.electrum.LookupEngine
import io.github.rexstarbsv.simplysats.core.electrum.NotEnoughOperators
import io.github.rexstarbsv.simplysats.core.electrum.Purpose
import io.github.rexstarbsv.simplysats.core.electrum.RestoreScan
import io.github.rexstarbsv.simplysats.core.data.SecondSourceOutcome
import io.github.rexstarbsv.simplysats.core.data.SecondSourceRow
import io.github.rexstarbsv.simplysats.core.send.CheckCoin
import io.github.rexstarbsv.simplysats.core.send.CoinVerdict
import io.github.rexstarbsv.simplysats.core.send.HeldTip
import io.github.rexstarbsv.simplysats.core.send.SecondSourceCheck
import java.io.IOException
import java.security.SecureRandom

/** What the screens say about the last run, besides the figures. */
enum class Notice {
    NONE,

    /** Nothing leaves the phone without Tor, and Tor is not running. */
    NO_ROUTE,

    /** No header source answered: the last proven figure stays, with its age, and nothing new is marked proven. */
    NO_HEADERS,

    /** This phone's date is far behind or far ahead of the chain's. Advisory: confirmations still show. */
    CLOCK_BEHIND,
    CLOCK_AHEAD,

    /** This phone's date is so far behind real time that no source can extend the chain: set the clock and retry. */
    CLOCK_FAR_BEHIND,

    /** The app ships no header checkpoint for this network yet, so nothing can be proven. */
    CHECKPOINT_MISSING,

    /** The pass could not read everything (or hit a cap): no partial balance, the last complete figures stay. */
    INCOMPLETE,

    /** No operator answered for a bounded time (the network is down or too weak): nothing blamed, nothing lost, retry or go offline. */
    NO_ANSWER,
    /**
     * The pass read and proved everything except what [LedgerSnapshot.setAside] lists, each with a reason. The figures are those of
     * what was read; coins there are not counted, and coins an earlier pass proved there are shown as held.
     */
    PARTIAL,

    /** A restore needs two operators and fewer are set. */
    NOT_ENOUGH_SOURCES,

    /** The two-operator restore check of a wallet kept after an unfinished restore has now completed. */
    RESTORE_CHECKED,
}

/** The wallet's figures and the receive side as the screens read them. */
class LedgerSnapshot(
    val state: LedgerState, val notice: Notice, val running: Boolean, val nowMillis: Long, val sources: SourceNotes = SourceNotes(),
    /** What the last complete pass did not read, with the reason for each (kept in memory: one pass after a restart learns it again). */
    val setAside: List<WatchOnlyScan.SetAside> = emptyList(),
) {
    /** Coins proven earlier that the last complete pass could not re-check: outside every total. */
    val held: List<HeldCoin> get() = state.held

    /** What the held coins add up to, never part of [proven]. */
    val heldSats: Long get() = state.held.sumOf { it.sats }

    private fun sum(s: CoinState) = state.coins.filter { it.state == s }.sumOf { it.sats }

    /** What folds to a header we hold. */
    val proven: Long get() = sum(CoinState.PROVEN)

    /** What a source says is there and this phone has not proven. */
    val reported: Long get() = sum(CoinState.REPORTED)

    /** A coinbase's coins under 100 blocks. */
    val immature: Long get() = sum(CoinState.IMMATURE)

    /** How old the figures are, or null when no pass has ever read everything. */
    val ageMillis: Long? get() = state.completeMillis?.let { (nowMillis - it).coerceAtLeast(0) }

    val receive: ReceiveView
        get() = ReceiveGuard.view(
            state.knownReceive, state.seenReceive, state.cursor,
            if (state.reserved.isEmpty()) emptyList() else ReceiveGuard.holes(state.reserved, state.usedReceive(false), state.outgoing.keys),
            ReceiveGuard.gapRisk(state.usedReceive(true)),
            hidden = if (state.reserved.isEmpty()) emptySet() else state.outgoing.keys + state.reserved.intersect(state.usedReceive(false)),
            reserved = state.reserved,
            reach = ReceiveGuard.reachTop(state.usedReceive(true)),
        )

    /** The restore check a kept wallet still owes: it runs at the next online moment. */
    val restorePending: Boolean get() = state.restorePending

    /**
     * Proven coins at an index more than [ReceiveGuard.LIMIT] past the proven depth of their chain: a restore from the
     * words would not look there. They are spendable; the screens say "found beyond the restore window: move it".
     */
    val beyondWindow: List<StoredCoin>
        get() = state.coins.filter {
            it.state != CoinState.REPORTED && it.index > (if (it.chain == 0L) state.knownReceive else state.knownChange) + ReceiveGuard.LIMIT
        }
}

/** Operators a pass or a restore caught lying, and those that left out what another reported. */
class SourceNotes(
    val badProof: Map<String, Int> = emptyMap(),
    val disagreeing: Set<String> = emptySet(),
    /** How many operators the last restore asked: 0 when no restore ran. */
    val restoreAsked: Int = 0,
)

/** The state file cannot be read now (the phone's secure storage did not answer). Nothing was read and nothing replaced. */
class StateUnavailable : RuntimeException("the saved scan state cannot be opened now")

/**
 * One wallet's coins, found from its xpub through [newEngine] (the lookup engine's buckets and circuits) and proven
 * against the header chain [headers] holds. Figures are only ever those of the last complete pass; a pass that cannot
 * read everything, has no header source, or finds the phone's clock far off leaves them as they were, with a [Notice].
 * One refresh at a time.
 */
class WalletLedger(
    val id: String,
    private val xpub: String,
    private val chain: Chain,
    private val store: LedgerStore,
    private val headers: HeaderService,
    private val newEngine: (secret: ByteArray, addressVersion: Int) -> LookupEngine,
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
) {
    private var state: LedgerState
    private var notice = Notice.NONE
    private var clockNotice = Notice.NONE                // a wrong device clock rides along a finished pass, it never ends it
    private var running = false
    private var sources = SourceNotes()
    @Volatile private var cancelled = false

    /** What the last complete pass set aside; not saved. */
    private var setAside: List<WatchOnlyScan.SetAside> = emptyList()

    /** Set when a kept wallet's restore check ran to its end or was stopped by unproven claims: that is not repeated at every pass. A check that never reached the sources is tried again. */
    @Volatile private var restoreCheckTried = false
    @Volatile private var restoreRetried = false
    private var retryCheck = false
    private val addresses = HashMap<Pair<Long, Long>, String>()
    private val lock = Any()
    private val runLock = Any()

    /** Reservations whose bytes are leaving the phone now (guarded by [lock]). */
    private val going = HashSet<String>()

    /** True when the state file was damaged and a fresh pass rebuilds it. */
    var rebuilt: Boolean = false
        private set

    init {
        state = when (val l = store.load(id)) {
            is LedgerStore.Loaded.Ok -> l.state.let { s ->
                val kept = s.pending.filter { it.handedOver || it.mayHaveGoneOut }
                if (kept.size == s.pending.size) s else s.copy(pending = kept).also {
                    try { store.save(id, it) } catch (e: Exception) { throw StateUnavailable() }
                }
            }
            LedgerStore.Loaded.Missing -> LedgerState.fresh(random)
            LedgerStore.Loaded.Damaged -> LedgerState.fresh(random).also { rebuilt = true }
            LedgerStore.Loaded.Unavailable -> throw StateUnavailable()
        }
    }

    /** What the screens read. Never waits for a pass: only the short updates of the state share this lock. */
    fun snapshot(): LedgerSnapshot {
        val missing = headers.start() is HeaderStart.CheckpointMissing
        return synchronized(lock) { LedgerSnapshot(heldOverlaid(), if (missing && (notice == Notice.NONE || notice == Notice.PARTIAL)) Notice.CHECKPOINT_MISSING else notice, running, clock(), sources, shownSetAside()) }
    }

    private class HeldKey(val state: LedgerState, val store: HeaderStore?, val tip: String?)
    private var heldKey: HeldKey? = null
    private var heldValue: LedgerState? = null

    /**
     * [held] of [overlaid] of the state, kept while the state, the header store and its tip are the same ones: the
     * answer depends on nothing else (a header at a height cannot change without the tip changing). Call under [lock].
     */
    private fun heldOverlaid(): LedgerState {
        val s = state
        val store = (headers.start() as? HeaderStart.Ready)?.store
        val tip = store?.tip?.hashHex()
        val k = heldKey
        val v = heldValue
        if (k != null && v != null && k.state === s && k.store === store && k.tip == tip) return v
        val made = held(overlaid(s))
        heldKey = HeldKey(s, store, tip)
        heldValue = made
        return made
    }

    /**
     * The state with every coin and row Proven or Immature only while the header store still holds, at the height
     * stored, the header its proof folded to. Read at every look, so a change of chain seen by any wallet's or sweep's
     * header sync takes the coins of every wallet back to Reported at once, whatever pass is running.
     */
    private fun held(s: LedgerState): LedgerState {
        val store = (headers.start() as? HeaderStart.Ready)?.store
        val hashes = HashMap<Int, String?>()
        fun holds(height: Int, pin: String?): Boolean = when {
            pin == null || store == null -> false
            pin == "-" -> height < store.baseHeight
            else -> hashes.getOrPut(height) { store.header(height)?.hashHex() } == pin
        }
        if (s.coins.none { it.state != CoinState.REPORTED && !holds(it.height, it.pin) } &&
            s.txs.none { it.state != CoinState.REPORTED && !holds(it.height, it.pin) } && s.held.all { holds(it.height, it.pin) }) return s
        return s.copy(
            held = s.held.filter { holds(it.height, it.pin) },
            coins = s.coins.map { if (it.state != CoinState.REPORTED && !holds(it.height, it.pin)) StoredCoin(it.txid, it.vout, it.sats, it.chain, it.index, it.height, CoinState.REPORTED) else it },
            txs = s.txs.map { if (it.state != CoinState.REPORTED && !holds(it.height, it.pin)) StoredTx(it.txid, it.height, it.delta, CoinState.REPORTED, it.timeSeconds, it.firstSeenMillis, null, it.paid) else it },
        )
    }

    /**
     * The state with the payments sent since the last complete pass laid over it: their coins gone, their change an
     * unmined coin, their change index used, and the transaction in the history as reported. A pass that reports the
     * transaction settles them ([applied]).
     */
    private fun overlaid(s: LedgerState): LedgerState {
        if (s.pending.isEmpty()) return s
        val spent = s.pending.flatMap { it.spent }.toSet()
        val known = s.txs.map { it.txid }.toSet()
        val sent = s.pending.filter { it.txid != null && it.txid !in known }
        val change = sent.filter { it.changeIndex != null && it.changeSats > 0 }
            .map { StoredCoin(it.txid!!, it.changeVout, it.changeSats, 1, it.changeIndex!!, 0, CoinState.REPORTED) }
        val rows = sent.map { StoredTx(it.txid!!, 0, it.delta, CoinState.REPORTED, null, it.sentMillis, null,
            it.changeIndex?.let { i -> listOf(it.changeVout.toLong() to i) } ?: emptyList()) }
        return s.copy(
            coins = s.coins.filter { (it.txid to it.vout) !in spent } + change, txs = s.txs + rows,
            held = s.held.filter { (it.txid to it.vout) !in spent },
            usedChange = s.usedChange + s.pending.mapNotNull { it.changeIndex },
        )
    }

    /**
     * Sets aside the coins and the change index of a payment about to be signed. Null when one of the coins is no
     * longer a proven coin here (another payment holds it, or a pass took it away) or the change index is taken: the caller
     * makes its plan again. Returns the reservation's id.
     */
    fun reserve(spent: List<Pair<String, Int>>, changeIndex: Long?, changeSats: Long, delta: Long, changeVout: Int, allowHeld: Boolean = false): String? = synchronized(lock) {
        val now = held(overlaid(state))
        val have = now.coins.filter { it.state == CoinState.PROVEN }.map { it.txid to it.vout }.toSet() +
            (if (allowHeld) now.held.filter { !it.immature }.map { it.txid to it.vout } else emptyList())
        if (spent.any { it !in have } || (changeIndex != null && (changeIndex in now.usedChange || changeIndex > ReceiveGuard.maxIndex(state.knownChange)))) return null
        val id = Hex.encode(ByteArray(8).also { random.nextBytes(it) })
        mutate { it.copy(pending = it.pending + PendingSpend(id, null, spent, changeIndex, changeSats, delta, clock(), false, false, changeVout)) }
        id
    }

    /** The signed transaction's id, once it exists: from here a pass can tell that it has been reported. */
    fun attach(id: String, txid: String) = replace(id) { it.copy(txid = txid) }

    /**
     * The signed bytes are about to leave the phone: saved first, and until an answer says otherwise the payment may have
     * gone out. False when there is no such reservation any more: nothing may be sent, since no hold would stand behind it.
     */
    fun handOver(id: String): Boolean = synchronized(lock) {
        replace(id) { it.copy(mayHaveGoneOut = true, handedOver = true) }.also { if (it) going += id }
    }

    /** An operator took the payment: it is "sent, not yet seen" until a pass proves it. */
    fun taken(id: String) = landed(id) { it.copy(mayHaveGoneOut = false) }

    /** Nobody took the payment and no party holds its bytes: it is waiting to be sent again, as before the hand-over. */
    fun handBack(id: String) = landed(id) { it.copy(mayHaveGoneOut = false, handedOver = false) }

    /** An operator's answer was lost: the payment is treated as spent until a pass settles it. */
    fun mayHaveGoneOut(id: String) = landed(id) { it.copy(mayHaveGoneOut = true) }

    /** Nothing was sent: the coins and the change index are given back. */
    fun release(id: String) = synchronized(lock) {
        going -= id
        mutate { s -> s.copy(pending = s.pending.filter { it.id != id }) }
    }

    /** The broadcast of [id] ended, whatever the outcome: from here its flag is the answer's, and Release may free it. */
    fun settleFlight(id: String) = synchronized(lock) { going -= id }

    /** The payments whose bytes are leaving the phone right now: no answer yet, so none can be released. */
    fun sending(): Set<String> = synchronized(lock) { going.toSet() }

    /**
     * The user, warned in plain words, lets go of every payment flagged "may have gone out": its coins and change index
     * are given back although no pass has settled it. Never called by the wallet itself. A payment still going out is
     * not let go: its answer has not come yet, and it lands on its hold. Returns how many were released.
     */
    fun releaseMayHaveGoneOut(): Int = synchronized(lock) {
        val freed = state.pending.filter { it.mayHaveGoneOut && it.id !in going }
        if (freed.isNotEmpty()) mutate { s -> s.copy(pending = s.pending.filter { p -> freed.none { it.id == p.id } }) }
        freed.size
    }

    private fun landed(id: String, f: (PendingSpend) -> PendingSpend): Boolean = synchronized(lock) {
        going -= id
        replace(id, f)
    }

    /** False, and nothing saved, when [id] is not a reservation of this wallet (any more). */
    private fun replace(id: String, f: (PendingSpend) -> PendingSpend): Boolean = synchronized(lock) {
        if (state.pending.none { it.id == id }) return false
        mutate { s -> s.copy(pending = s.pending.map { if (it.id == id) f(it) else it }) }
        true
    }

    /** Payments that are not yet reported by a pass, newest last. */
    fun pending(): List<PendingSpend> = synchronized(lock) { state.pending }

    /** A second operator did not confirm these coins: they are not offered again until a pass proves them. */
    fun markForRecheck(outpoints: Set<Pair<String, Int>>) = mutate { s ->
        s.copy(coins = s.coins.map { c ->
            if ((c.txid to c.vout) in outpoints && c.state == CoinState.PROVEN)
                StoredCoin(c.txid, c.vout, c.sats, c.chain, c.index, c.height, CoinState.REPORTED) else c
        })
    }

    /**
     * Spec 7.2, on request: every coin this wallet holds is asked of the second operator of its address, never the one
     * that reported it. A coin it lists as spent (or with another value or height) goes back to Reported, so a fresh
     * pass has to prove it again. Blocking; the caller runs it off the main thread.
     */
    fun checkWithSecondSource(
        check: (LookupEngine, List<CheckCoin>) -> Map<Pair<String, Int>, CoinVerdict>? = { e, c -> SecondSourceCheck.check(e, c, heldTip()) },
    ): SecondSourceOutcome = synchronized(runLock) {
        // The one LookupEngine is shared with refresh()/restore(); hold runLock (as they do) so a concurrent balance refresh
        // and a second-source check cannot clobber the engine's per-request volatile state (cancel flag, server and elapsed
        // figures) or cancel each other.
        val coins = snapshot().state.coins
        if (coins.isEmpty()) return SecondSourceOutcome.NoCoins
        val asked = coins.map { c ->
            CheckCoin(c.txid, c.vout, c.sats, address(c.chain, c.index), c.height.takeIf { c.state != CoinState.REPORTED && it > 0 }, reportersOf(c.txid, c.vout))
        }
        val verdicts = check(checkEngine(), asked) ?: return SecondSourceOutcome.CannotCheck
        val spent = verdicts.filterValues { it == CoinVerdict.SPENT }.keys
        if (spent.isNotEmpty()) markForRecheck(spent)
        val rows = coins.map { c ->
            SecondSourceRow(address(c.chain, c.index), c.chain.toInt(), c.index, c.txid, c.vout, c.sats, verdicts[c.txid to c.vout] ?: CoinVerdict.UNKNOWN)
        }
        return SecondSourceOutcome.Checked(rows)
    }

    /**
     * The operators that listed [txid] in the history of the address of its coin [vout] in the pass that found it (saved with the
     * coins): empty when not known, as in a file from before it was kept. A file from before it was kept per coin has the
     * operators of the whole transaction under the txid, read until a pass rewrites it.
     */
    fun reportersOf(txid: String, vout: Int): Set<String> = synchronized(lock) { state.reporters["$txid:$vout"] ?: state.reporters[txid].orEmpty() }

    /** The transaction and merkle proof the last scan proved [txid] with, or null: held in memory, never stored. */
    fun heldProof(txid: String): WatchOnlyScan.HeldProof? = routineScan?.heldProof(txid)

    /** The header held at [height] by the store the scans run against, or in an older segment already held, or null. */
    fun headerAt(height: Int): io.github.rexstarbsv.simplysats.core.BlockHeader? =
        (headers.start() as? HeaderStart.Ready)?.let { it.store.header(height) ?: it.older?.header(height) }

    /** The tip of the header chain the scans run against, with its headers, or null when that chain is not held yet. */
    fun heldTip(): HeldTip? = (headers.start() as? HeaderStart.Ready)?.store?.let { s -> HeldTip(s.tipHeight, s::header) }

    /** The engine of this wallet's own spreader, so the second operator it asks is never the one that reported. */
    fun checkEngine(): LookupEngine = engine ?: newEngine(Hex.decode(state.secret), chain.addressVersion).also { engine = it }

    fun address(chainIndex: Long, index: Long): String = synchronized(addresses) {
        addresses.getOrPut(chainIndex to index) { WatchOnly.addressAt(xpub, chainIndex, index, chain.addressVersion) }
    }

    /**
     * The change index to spend to: the lowest one with no history, and never past the last index a restore from the
     * words reaches (the proven change depth plus 20). Null when every index up to there shows use: no spend is planned.
     */
    fun changeIndex(): Long? = synchronized(lock) { ReceiveGuard.changeIndexFor(overlaid(state).usedChange, state.knownChange) }

    /** The wallet was kept though its restore could not finish: the two-operator check runs at the next pass. */
    fun deferRestore() = mutate { it.copy(restorePending = true) }

    /**
     * "Check again" on Home: the user asks for the restore check to run once more. The once-per-process limit of [restoreCheckTried]
     * and the single retry of [restoreRetried] stop unattended refreshes from asking both operators about every address again and again;
     * a tap is not unattended, so it lifts both. Nothing else changes: the check still has to complete to clear [restorePending].
     */
    fun forceRestoreCheck() { restoreCheckTried = false; restoreRetried = false }

    /** "New address": moves the receive address on by one, inside the limit. False when the limit is reached. */
    fun newAddress(): Boolean = synchronized(lock) {
        val next = ReceiveGuard.next(snapshot().receive) ?: return false
        mutate { it.copy(cursor = next) }
        true
    }

    /** The reserved receive indices nobody has paid yet, lowest first: each is the next address given out, before any new one. */
    fun receiveHoles(): List<Long> = synchronized(lock) { ReceiveGuard.holes(state.reserved, state.usedReceive(false), state.outgoing.keys) }

    /**
     * The receive indices a batch of [count] destinations would use: the unpaid reserved ones first (lowest first), then new ones in a
     * row from where the receive screen would go on. Null when the batch could leave a restore from the words short of a payment
     * ([ReceiveGuard.batchReachable]). Nothing is claimed.
     */
    fun peekBatch(count: Int, prefer: Set<Long> = emptySet()): List<Long>? = synchronized(lock) {
        if (count < 1) return null
        val pool = (receiveHoles() + lapsedFree().filter { it in prefer && it < freshStart() }).distinct()
        val take = (pool.filter { it in prefer } + pool.filter { it !in prefer }).take(count).sorted()
        val start = freshStart()
        val all = take + (0 until count - take.size).map { start + it }
        // reachability counts only the proven use a restore reaches from nothing: a proven coin past a gap it cannot cross lends no reach to a new batch
        if (!ReceiveGuard.batchReachable(all, reachableUsed())) return null
        all
    }

    /** The proven receive indices a restore from the words reaches, following the used ones up from nothing. */
    fun reachableUsed(): Set<Long> = synchronized(lock) {
        val top = ReceiveGuard.reachTop(state.usedReceive(true))
        state.usedReceive(true).filter { it <= top }.toSet()
    }

    /** Reserved indices whose hold ran out, each with the old coins it was to take: a batch sweeping any of them pays that index again. */
    fun lapsedHolds(): Map<Long, List<String>> = synchronized(lock) { lapsedFree().toSet().let { free -> state.lapsed.filterKeys { it in free } } }

    /** Lapsed indices no proof has paid and no sweep holds (a source may still list a payment to one): a batch sweeping their coins may take them again, even if they are no longer holes. */
    private fun lapsedFree(): List<Long> = state.lapsed.keys.filter { it !in state.outgoing && it !in state.usedReceive(true) }.sorted()

    /** How many of [indices] lie before where new addresses are given from: the reserved or lapsed ones of a batch. */
    fun heldIn(indices: List<Long>): Int = synchronized(lock) { indices.count { it < freshStart() } }

    /** Where new receive addresses are given from: the receive screen's own cursor, whatever the limit has held the shown address at. */
    private fun freshStart(): Long = maxOf(state.cursor, state.seenReceive + 1, state.knownReceive + 1, 0L)

    /**
     * Claims a batch at once, the destinations of the transactions of one sweep and nothing else: [indices] are the batch [peekBatch]
     * gave ([holes] of them reserved ones, lowest first, the rest new ones in a row from where addresses are given). False, nothing
     * moved, when that is no longer what the wallet would give. A claimed address stays reserved until a proven payment uses it, so
     * one whose transaction fails is paid by the next send and is the next address shown.
     */
    fun reserveBatch(indices: List<Long>, holes: Int, prefer: Set<Long> = emptySet()): Boolean = synchronized(lock) {
        if (peekBatch(indices.size, prefer) != indices) return false
        val fresh = indices.drop(holes)
        val open = receiveHoles()
        if (holes != heldIn(indices) || !(open + lapsedFree()).toSet().containsAll(indices.take(holes))) return false
        // every address of the batch counts as on its way from this moment, saved with the claim: a restart mid-batch does not forget it
        val now = clock()
        mutate { it.copy(reserved = it.reserved + indices, cursor = maxOf(it.cursor, (fresh.lastOrNull() ?: -1L) + 1), outgoing = it.outgoing + indices.map { i -> i to OutRec(null, now) }) }
        true
    }

    /**
     * What became of the transactions of a batch: [sent] are the indices whose transaction went out or may have (with its id and the old
     * coins it takes), [notOut] those that certainly did not and will not be sent. An address whose transaction is on its way is not a hole, is
     * not shown and is not offered to a batch, until a proof pays it, a proven transaction takes the sweep's coins, or a day passes with
     * no source listing it. Addresses in neither list stay held (a Send again may still reach them).
     */
    fun batchSent(sent: Map<Long, OutRec>, notOut: List<Long> = emptyList()) = synchronized(lock) {
        if (sent.isEmpty() && notOut.isEmpty()) return@synchronized
        val now = clock()
        mutate { s -> s.copy(outgoing = (s.outgoing - notOut.toSet()) + sent.mapValues { (_, o) -> OutRec(o.txid, now, o.spends) }) }
    }

    /** Takes the new addresses of a claim back when none of the batch went out and the screen has not moved on since. */
    fun releaseBatch(fresh: List<Long>) = synchronized(lock) {
        if (fresh.isEmpty()) return@synchronized
        mutate { it.copy(reserved = it.reserved - fresh.toSet(), outgoing = it.outgoing - fresh.toSet(), cursor = if (it.cursor == fresh.last() + 1) fresh.first() else it.cursor) }
    }

    /** The history was opened now: rows seen from here on are new. */
    fun markViewed() = mutate { it.copy(viewedMillis = clock()) }

    /** Asks the running pass to stop where it is; it ends incomplete. */
    fun cancel() { cancelled = true }

    @Volatile private var runStarted = 0L
    @Volatile private var scanRead = 0
    @Volatile private var scanWanted = 0
    @Volatile private var wasCancelled = false
    @Volatile private var finishedAt = 0L

    /** Coins a pass listed but did not read (a summary's dropped outputs, the small coins of a crowded address) that the user has accepted as left out: kept in memory for this run. */
    private val acknowledged = HashSet<String>()
    private fun keyOf(a: WatchOnlyScan.SetAside) = "${a.chain}:${a.index}:${a.txid.orEmpty()}:${a.unreadSats}"
    private fun isAcknowledged(a: WatchOnlyScan.SetAside) = a.reason == WatchOnlyScan.SetAsideReason.COINS_NOT_READ && synchronized(acknowledged) { keyOf(a) in acknowledged }
    private fun shownSetAside(): List<WatchOnlyScan.SetAside> = setAside.filterNot(::isAcknowledged)

    /**
     * "I accept that these are left out": the coins the last pass listed and did not read stop being a notice and stop holding the move back.
     * Asked with their amount shown; for this run only, a rescan that reads them (or the next start) shows them again.
     */
    fun acknowledgeUnread() {
        synchronized(acknowledged) { setAside.filter { it.reason == WatchOnlyScan.SetAsideReason.COINS_NOT_READ }.forEach { acknowledged += keyOf(it) } }
        synchronized(lock) { if (notice == Notice.PARTIAL && shownSetAside().isEmpty()) notice = Notice.NONE }
    }

    /** What the pass is doing now, or how the last one ended. */
    fun progress(): io.github.rexstarbsv.simplysats.core.data.ScanProgress {
        val e = engine
        val now = clock()
        val sent = e?.requestSentAtMs ?: 0L
        val server = e?.let { en -> en.spreader.operators.indexOfFirst { it.id == en.lastOperatorId } + 1 } ?: 0
        return io.github.rexstarbsv.simplysats.core.data.ScanProgress(
            runStarted, maxOf(scanRead, checkedReceive + checkedChange), scanWanted, e?.longReadBytes ?: 0L, server,
            if (sent > 0) (now - sent).coerceAtLeast(0) else 0L, wasCancelled, finishedAt,
        )
    }

    /**
     * One routine pass; or, for a wallet kept after an unfinished restore, the two-operator restore check (nothing
     * held is wiped) until one completes, and its result is the notice.
     */
    fun refresh(): LedgerSnapshot = synchronized(runLock) {
        val check = synchronized(lock) { state.restorePending } && !restoreCheckTried
        guarded { run(restore = check, wipe = false) }
    }

    /** Restore after typing the words: two operators for every address, on until 20 unused follow the last used. */
    fun restore(): LedgerSnapshot = synchronized(runLock) { guarded { run(restore = true, wipe = true) } }

    /** A failure nobody planned for (a header store changed under the pass, say) ends the pass incomplete and never leaves it running. */
    private fun guarded(f: () -> LedgerSnapshot): LedgerSnapshot = try {
        f()
    } catch (e: RuntimeException) {
        finish(Notice.INCOMPLETE)
    }

    /** Set when the wallet is erased: nothing is written for it again, whatever a pass still under way does. */
    @Volatile private var closed = false

    /** The wallet is being erased: the pass under way stops and the history file is never written again. */
    fun close() {
        synchronized(lock) { closed = true }
        cancelled = true
    }

    private fun mutate(f: (LedgerState) -> LedgerState) {
        synchronized(lock) {
            if (closed) return
            state = f(state)
            store.save(id, state)
        }
    }

    private fun finish(n: Notice): LedgerSnapshot = synchronized(lock) {
        notice = if (n == Notice.NONE && clockNotice != Notice.NONE) clockNotice else n
        running = false
        wasCancelled = cancelled
        finishedAt = clock()
        LedgerSnapshot(held(overlaid(state)), notice, false, clock(), sources, shownSetAside())
    }

    /** How many addresses of each chain the running restore has read so far; counted from the sources' answers, never saved. */
    @Volatile var checkedReceive = 0
        private set
    @Volatile var checkedChange = 0
        private set

    private fun run(restore: Boolean, wipe: Boolean): LedgerSnapshot {
        synchronized(lock) { running = true }
        runStarted = clock(); scanRead = 0; scanWanted = 0; wasCancelled = false; finishedAt = 0
        checkedReceive = 0
        checkedChange = 0
        cancelled = closed
        clockNotice = Notice.NONE
        val start = headers.start()
        if (start !is HeaderStart.Ready) return finish(Notice.CHECKPOINT_MISSING)
        when (val s = headers.sync(clock() / 1000)) {
            SyncOutcome.NoSource -> return finish(Notice.NO_HEADERS)
            is SyncOutcome.Synced -> {
                s.reorganizedFrom?.let { fork -> takeBack(fork) }
                clockNotice = when (s.clock) {
                    ClockState.FAR_BEHIND -> Notice.CLOCK_FAR_BEHIND
                    ClockState.BEHIND -> Notice.CLOCK_BEHIND
                    ClockState.AHEAD -> Notice.CLOCK_AHEAD
                    ClockState.OK -> Notice.NONE
                }
            }
        }
        if (wipe) {
            mutate { LedgerState(secret = it.secret, restorePending = true) }
            routineScan = null
        }
        val eng = engine ?: newEngine(Hex.decode(state.secret), chain.addressVersion).also { engine = it }
        eng.cancelCheck = { cancelled }
        var omissions: Map<String, Set<String>> = emptyMap()
        val source = if (restore) ElectrumAddressSource(eng, Purpose.RESTORE, { start.store.tipHeight }) else routine(eng)
        try {
            if (restore) {
                source.beginPass()
                val scanner = RestoreScan(source.lookups(), Keygen.GAP_LIMIT, tip = { start.store.tipHeight })
                val receive = scanner.scanChain({ checkedReceive = it }, { cancelled }) { WatchOnly.addressAt(xpub, 0, it.toLong(), chain.addressVersion) }
                val change = scanner.scanChain({ checkedChange = it }, { cancelled }) { WatchOnly.addressAt(xpub, 1, it.toLong(), chain.addressVersion) }
                if (receive.unproven || change.unproven) source.forgetDisagreement()
                if (!wipe && (receive.unproven || change.unproven || (receive.complete && change.complete))) restoreCheckTried = true
                // nobody is named until the pass below has proven what was left out: an unfinished restore names no one
                synchronized(lock) { sources = SourceNotes(source.badSources, emptySet(), source.sourcesAsked) }
                omissions = (source.omissions.entries + receive.omissions.entries + change.omissions.entries)
                    .groupBy({ it.key }, { it.value }).mapValues { (_, l) -> l.flatten().toSet() }
                if (!receive.complete || !change.complete) {
                    source.endPass()
                    return finish(if (source.stalled) Notice.NO_ANSWER else Notice.INCOMPLETE)
                }
            }
            val scan = if (restore) scanFor(start, source) else routineScan(start, source)
            val result = scan.pass()
            // an operator that left something out is named only for a transaction this run proved, mined at least LAG_BLOCKS under the held tip
            val deepest = start.store.tipHeight - LAG_BLOCKS
            val named = if (result is WatchOnlyScan.Complete)
                omissions.filterValues { txids -> txids.any { t -> scan.heldProof(t)?.let { it.height in 1..deepest } == true } }.keys
            else emptySet()
            synchronized(lock) { sources = SourceNotes(source.badSources, if (restore) named else named + sources.disagreeing, sources.restoreAsked) }
            return when (result) {
                // a pass that went quiet during its proofs holds coins it could not prove for want of an answer: no figures, no restore check, no partial
                is WatchOnlyScan.Complete -> if (source.stalled) finish(Notice.NO_ANSWER) else {
                    // a check that left an address unread is tried again, once in this run: never for coins left unread or a transaction
                    // that is itself too much, never after a restore from the words, and never on every refresh
                    val unreadAddress = result.setAside.any { it.reason == WatchOnlyScan.SetAsideReason.HISTORY_TOO_LONG ||
                        it.reason == WatchOnlyScan.SetAsideReason.TOO_MANY_TRANSACTIONS || it.reason == WatchOnlyScan.SetAsideReason.BUSY_BUDGET }
                    retryCheck = restore && !wipe && unreadAddress && !restoreRetried
                    if (retryCheck) { restoreCheckTried = false; restoreRetried = true }
                    apply(result, start.store, result.coins.associate { "${it.txid}:${it.vout}" to source.reportersAt(it.txid, address(it.chain, it.index)) }, restore)
                    synchronized(lock) { setAside = result.setAside }
                    finish(if (result.setAside.any { !isAcknowledged(it) }) Notice.PARTIAL else if (restore && !wipe) Notice.RESTORE_CHECKED else Notice.NONE)
                }
                is WatchOnlyScan.Incomplete -> {
                    mutate { it.copy(knownReceive = maxOf(it.knownReceive, result.knownReceive), knownChange = maxOf(it.knownChange, result.knownChange)) }
                    finish(if (source.stalled) Notice.NO_ANSWER else Notice.INCOMPLETE)
                }
            }
        } catch (e: NotEnoughOperators) {
            return finish(Notice.NOT_ENOUGH_SOURCES)
        } catch (e: Transport.EgressBlocked) {
            return finish(Notice.NO_ROUTE)
        } catch (e: IOException) {
            return finish(if (source.stalled) Notice.NO_ANSWER else Notice.INCOMPLETE)
        } finally {
            source.endPass()
        }
    }

    private fun scanFor(start: HeaderStart.Ready, source: ElectrumAddressSource): WatchOnlyScan {
        val feeds = headers.olderFeeds()
        val older = start.older?.let { o -> feeds.firstOrNull()?.let { o to it } }
        return WatchOnlyScan(
            source, start.store, xpub, chain.addressVersion, random = random, older = older,
            olderFallbacks = { headers.olderFeeds().drop(1) },
            knownUsed = state.knownReceive to state.knownChange, cancelled = { cancelled },
            searchFloor = { synchronized(lock) { state.reserved.maxOrNull() ?: -1L } },
            proveSpendsOf = { heldOutpoints() },
            onProgress = { r, w -> scanRead = r; scanWanted = w },
        )
    }

    private fun heldOutpoints(): Set<String> = synchronized(lock) {
        state.pending.flatMap { p -> p.spent.map { "${it.first}:${it.second}" } }.toSet() + state.outgoing.values.flatMap { it.spends }
    }

    private var engine: LookupEngine? = null
    private var routineSource: ElectrumAddressSource? = null
    @Volatile private var routineScan: WatchOnlyScan? = null
    private var routineStore: Any? = null

    private fun routine(engine: LookupEngine) = routineSource ?: ElectrumAddressSource(engine, Purpose.ROUTINE).also { routineSource = it }

    /** The routine scan lives across passes, so the transactions and proofs it holds are not fetched again. */
    private fun routineScan(start: HeaderStart.Ready, source: ElectrumAddressSource): WatchOnlyScan {
        if (routineScan == null || routineStore !== start.store) {
            routineScan = scanFor(start, source)
            routineStore = start.store
        }
        return routineScan!!
    }

    /** A change of chain at [fork]: what was proven at or above it is only reported until a proof folds again. */
    private fun takeBack(fork: Int) {
        mutate { s ->
            val coins = s.coins.map { if (it.height >= fork && it.state != CoinState.REPORTED) StoredCoin(it.txid, it.vout, it.sats, it.chain, it.index, it.height, CoinState.REPORTED) else it }
            val txs = s.txs.map { if (it.height >= fork && it.state != CoinState.REPORTED) StoredTx(it.txid, it.height, it.delta, CoinState.REPORTED, it.timeSeconds, it.firstSeenMillis, null, it.paid) else it }
            s.copy(coins = coins, txs = txs)
        }
    }

    private fun apply(r: WatchOnlyScan.Complete, headerStore: io.github.rexstarbsv.simplysats.core.HeaderStore, reporters: Map<String, Set<String>>, restore: Boolean) {
        val now = clock()
        mutate { s -> applied(s, r, headerStore, now).let { it.copy(reporters = reporters.filterValues { v -> v.isNotEmpty() }, restorePending = s.restorePending && (!restore || retryCheck)) } }   // a check that set something aside did not read every address: it runs again
    }

    /** A hold of any kind is settled only by a proof: a listing from a party that may hold the bytes proves nothing. */
    private fun settled(p: PendingSpend, r: WatchOnlyScan.Complete): Boolean = r.transactions.any {
        it.txid == p.txid && (it.state == WatchOnlyScan.State.CONFIRMED || it.state == WatchOnlyScan.State.IMMATURE)
    }

    /** An unmined listing only stops the age flag. */
    private fun listed(p: PendingSpend, r: WatchOnlyScan.Complete): Boolean = p.txid != null && r.transactions.any { it.txid == p.txid }

    /** A held payment can never be mined once a proven, mined transaction spends one of its coins: the hold has nothing left to guard. */
    private fun beaten(p: PendingSpend, r: WatchOnlyScan.Complete): Boolean =
        r.transactions.any { t ->
            t.state == WatchOnlyScan.State.CONFIRMED && t.txid != p.txid && t.spends.any { o -> p.spent.any { "${it.first}:${it.second}" == o } }
        }

    /**
     * A sweep transaction is let go of only when: its address is proven paid, a complete pass shows a confirmed transaction taking the
     * coins it takes (the same rule as [beaten]), or a day has passed and no source lists it. Until then it may be on the network.
     */
    private fun keepOutgoing(index: Long, o: OutRec, r: WatchOnlyScan.Complete, proven: Set<Long>, now: Long): Boolean = when {
        index in proven -> false
        o.spends.isNotEmpty() && r.transactions.any { t -> t.state == WatchOnlyScan.State.CONFIRMED && t.txid != o.txid && t.spends.any { it in o.spends } } -> false
        aged(o, r, now) -> false
        else -> true
    }

    /** A day with no source listing it, or the hard limit whatever is listed: a listing proves nothing, and one source can keep a dropped transaction for ever. */
    private fun aged(o: OutRec, r: WatchOnlyScan.Complete, now: Long): Boolean =
        now - o.sinceMillis >= PendingSpend.HARD_LIMIT_MS ||
            now - o.sinceMillis >= PendingSpend.MAX_AGE_MS && (o.txid == null || r.transactions.none { it.txid == o.txid })

    /** A busy address read by its unspent list left smaller coins unread: a coin proven earlier that is not among those read is held, not lost from view. */
    private fun unreadAt(r: WatchOnlyScan.Complete, chain: Long, index: Long): WatchOnlyScan.SetAside? =
        r.setAside.firstOrNull { it.reason == WatchOnlyScan.SetAsideReason.COINS_NOT_READ && it.chain == chain && it.index == index }

    private fun applied(s: LedgerState, r: WatchOnlyScan.Complete, headerStore: io.github.rexstarbsv.simplysats.core.HeaderStore, now: Long): LedgerState {
        val prior = s.txs.associateBy { it.txid }
        val coins = r.coins.map {
            val st = CoinState.of(it.state)
            StoredCoin(it.txid, it.vout, it.sats, it.chain, it.index, it.height, st, if (st == CoinState.REPORTED) null else it.pin)
        }
        val txs = r.transactions.map { rec ->
            val before = prior[rec.txid]
            val fresh = rec.state?.let { CoinState.of(it) }
            val held = if (fresh == null && before != null && before.height == rec.height && before.state != CoinState.REPORTED && before.pin != null &&
                (before.pin == "-" || headerStore.header(rec.height)?.hashHex() == before.pin)) before.state else null
            val st = fresh ?: held ?: CoinState.REPORTED
            val pin = when {
                fresh != null && fresh != CoinState.REPORTED -> rec.pin ?: "-"
                held != null -> before!!.pin
                else -> null
            }
            StoredTx(rec.txid, rec.height, rec.delta, st, rec.timeSeconds, before?.firstSeenMillis ?: now, pin, rec.paid)
        }
        // Coins an earlier pass proved at a place this pass set aside stay, named, outside every total; a coin a pass proved spent leaves.
        val gone = s.pending.filter { settled(it, r) || beaten(it, r) }.flatMap { p -> p.spent.map { it.first to it.second } }.toSet()
        val fresh = coins.map { it.txid to it.vout }.toSet()
        val priorHeld = s.held.associateBy { it.txid to it.vout }
        val held = (s.coins.filter { it.state != CoinState.REPORTED }.mapNotNull { c ->
            val key = c.txid to c.vout
            val why = r.setAside.firstOrNull { it.covers(c.chain, c.index, c.height) } ?: unreadAt(r, c.chain, c.index)
            if (why == null || key in fresh || key in gone) null
            else HeldCoin(c.txid, c.vout, c.sats, c.chain, c.index, c.height, c.pin, s.completeMillis ?: now, why.reason, c.state == CoinState.IMMATURE)
        } + s.held.mapNotNull { h ->
            val key = h.txid to h.vout
            val why = r.setAside.firstOrNull { it.covers(h.chain, h.index, h.height) } ?: unreadAt(r, h.chain, h.index)
            if (why == null || key in fresh || key in gone) null else priorHeld.getValue(key).let { HeldCoin(it.txid, it.vout, it.sats, it.chain, it.index, it.height, it.pin, it.lastProvenMillis, why.reason, it.immature) }
        }).distinctBy { it.txid to it.vout }
        val knownReceive = maxOf(s.knownReceive, r.knownReceive)
        val provenNow = provenReceive(coins, txs)
        val outgoing = s.outgoing.filter { (i, o) -> keepOutgoing(i, o, r, provenNow, now) }
        // a hold that ran out by age (not by proof) keeps the old coins it was to take, so a later batch sweeping them pays the same address
        val takenByProof = r.transactions.filter { it.state == WatchOnlyScan.State.CONFIRMED }.flatMap { it.spends }.toSet()
        val lapsed = (s.lapsed + s.outgoing.filter { (i, o) -> i !in outgoing && i !in provenNow && o.spends.isNotEmpty() && aged(o, r, now) }.mapValues { it.value.spends })
            .filter { (i, sp) -> i !in provenNow && i !in outgoing && sp.none { it in takenByProof } }
        // The stored cursor follows proven use only; what is merely reported moves the screen live (seenReceive), never this.
        val view = ReceiveGuard.view(knownReceive, -1, s.cursor)
        return s.copy(
            knownReceive = knownReceive, knownChange = maxOf(s.knownChange, r.knownChange),
            cursor = maxOf(s.cursor, view.index), seenReceive = r.seenReceive, usedChange = r.usedChangeIndices,
            coins = coins, txs = txs, completeMillis = now, restorePending = false, held = held,
            reserved = if (s.reserved.isEmpty()) s.reserved else ReceiveGuard.keepReserved(
                s.reserved - provenNow, outgoing.keys, provenNow + knownReceive, usedAny(coins, txs) + provenNow + knownReceive + r.seenReceive,
            ),
            outgoing = outgoing, lapsed = lapsed,
            pending = s.pending.mapNotNull { p ->
                when {
                    settled(p, r) || beaten(p, r) -> null
                    p.mayHaveGoneOut || now - p.sentMillis < PendingSpend.MAX_AGE_MS || listed(p, r) -> p
                    p.handedOver && p.txid != null -> p.copy(mayHaveGoneOut = true)
                    else -> null
                }
            },
        )
    }
}

/** The receive indices any transaction (mined or not) paid, from the coins and transactions of a pass. */
private fun usedAny(coins: List<StoredCoin>, txs: List<StoredTx>): Set<Long> {
    val out = HashSet<Long>()
    for (c in coins) if (c.chain == 0L) out += c.index
    for (t in txs) for (p in t.paid) if (p.first == 0L) out += p.second
    return out
}

/** The receive indices a proof backs a payment to, from the coins and transactions of a pass. */
private fun provenReceive(coins: List<StoredCoin>, txs: List<StoredTx>): Set<Long> {
    val out = HashSet<Long>()
    for (c in coins) if (c.chain == 0L && c.state != CoinState.REPORTED) out += c.index
    for (t in txs) if (t.state != CoinState.REPORTED) for (p in t.paid) if (p.first == 0L) out += p.second
    return out
}
