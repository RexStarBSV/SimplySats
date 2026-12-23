// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.ledger

import io.github.rexstarbsv.simplysats.core.WatchOnlyScan
import io.github.rexstarbsv.simplysats.core.data.AddressBook
import io.github.rexstarbsv.simplysats.core.data.BatchOut
import io.github.rexstarbsv.simplysats.core.data.HistorySource
import io.github.rexstarbsv.simplysats.core.data.LedgerStatus
import io.github.rexstarbsv.simplysats.core.data.LedgerView
import io.github.rexstarbsv.simplysats.core.data.ReceiveBatch
import io.github.rexstarbsv.simplysats.core.data.SealProvider
import io.github.rexstarbsv.simplysats.core.data.SecondSourceOutcome
import io.github.rexstarbsv.simplysats.core.data.WalletNetwork
import io.github.rexstarbsv.simplysats.core.model.AddressEntry
import io.github.rexstarbsv.simplysats.core.model.Balance
import io.github.rexstarbsv.simplysats.core.model.Chain
import io.github.rexstarbsv.simplysats.core.model.GapStatus
import io.github.rexstarbsv.simplysats.core.model.HistoryRow
import io.github.rexstarbsv.simplysats.core.model.ProofState
import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.vault.DeviceSeal

/**
 * The scan as the screens read it: balance, the receive address and the address lists, the history rows, and the
 * notes of the last run, for every saved wallet that has an xpub. A wallet whose backup gate has not passed has no
 * ledger: nothing is asked about it and it is given no address. [create] builds a wallet's ledger the first time it
 * is wanted.
 */
class LedgerHub(
    private val wallets: () -> List<WalletInfo>,
    private val xpubOf: (String) -> String?,
    private val seals: SealProvider,
    private val store: LedgerStore,
    private val clock: () -> Long = System::currentTimeMillis,
    /** One wallet's line, without building the whole list. */
    private val walletOf: (String) -> WalletInfo? = { id -> wallets().firstOrNull { it.id == id } },
    private val create: (id: String, xpub: String) -> WalletLedger,
) : AddressBook, HistorySource, LedgerView {
    private companion object { const val RETRY_AFTER_MILLIS = 5_000L }

    private val ledgers = java.util.concurrent.ConcurrentHashMap<String, WalletLedger>()
    private val viewedAtOpen = HashMap<String, Long>()
    private val restoring = HashSet<String>()
    private val unavailableAt = HashMap<String, Long>()

    /** What asking for a wallet's ledger found: it, no ledger by design, or a saved state that cannot be read now. */
    private sealed interface Opened {
        class Have(val ledger: WalletLedger) : Opened
        data object None : Opened
        data object Unreadable : Opened
    }

    /** Wallets whose saved history has been asked for at least once: their figure is known now (or known to be unreadable). */
    private val tried: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Whether [balance] of this wallet answers from memory now. Never waits for a load in progress. */
    fun loaded(id: String): Boolean = id in tried

    fun <T> batched(block: () -> T): T = store.batch(block)

    /** Debug builds and tests set this to fail when a wallet's saved history is opened where it must not be (the main thread). */
    @Volatile var loadGuard: ((String) -> Unit)? = null

    /** Wallets that are being erased: nothing is loaded or saved for them again. */
    private val erased: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * Called before a wallet's folders are deleted. It waits for a load of this wallet that is under way (so its save
     * cannot come after the delete), drops what is held, and refuses every later load of the id.
     */
    fun forget(id: String) {
        synchronized(this) {
            erased += id
            ledgers.remove(id)?.close()
            tried.remove(id)
            unavailableAt.remove(id)
        }
    }

    /** The erase did not happen (a wrong secret, a refusal): the wallet loads again as before. */
    fun unforget(id: String) { erased -= id }

    /** A wallet already loaded answers at once, whatever another wallet's load is doing; only a load waits for the hub. */
    private fun open(id: String): Opened {
        ledgers[id]?.let { if (id !in erased) return Opened.Have(it) }
        return synchronized(this) { openLocked(id).also { tried += id } }
    }

    private fun openLocked(id: String): Opened {
        if (id in erased) return Opened.Unreadable   // while an erase is under way the wallet reads unreadable, never 0
        ledgers[id]?.let { return Opened.Have(it) }
        val info = walletOf(id) ?: return Opened.None
        if (!info.backupPassed && id !in restoring) return Opened.None
        val xpub = xpubOf(id) ?: return Opened.None
        unavailableAt[id]?.let { if (clock() - it < RETRY_AFTER_MILLIS) return Opened.Unreadable }
        loadGuard?.invoke(id)
        val made = try { create(id, xpub) }
        catch (e: StateUnavailable) { return unavailable(id) }
        catch (e: DeviceSeal.SealFault) { return unavailable(id) }
        unavailableAt.remove(id)
        return Opened.Have(made.also { ledgers[id] = it })
    }

    private fun unavailable(id: String): Opened { unavailableAt[id] = clock(); return Opened.Unreadable }

    fun ledger(id: String): WalletLedger? = (open(id) as? Opened.Have)?.ledger

    /** True when this wallet has a saved history that cannot be read now (busy Keystore, a seal fault, a state that will not open). */
    fun unreadable(id: String): Boolean = open(id) === Opened.Unreadable

    /** Retry: the next read asks the saved state again at once, not after the pause. */
    @Synchronized
    override fun retryHistory(walletId: String) { unavailableAt.remove(walletId) }

    /** The shared header tip, read from any wallet's ledger (all share one header store); null when none can be opened. */
    override fun tipHeight(): Int? = wallets().asSequence().mapNotNull { ledger(it.id)?.heldTip()?.height }.firstOrNull()

    /** The app is closing: every pass under way ends where it is, incomplete. */
    @Synchronized
    fun cancelAll() = ledgers.values.forEach { it.cancel() }

    /** Drops what is held for wallets that are not in [keep] (every wallet folder, readable or not), and their state files. */
    @Synchronized
    fun prune(keep: Set<String>) {
        if (keep.isEmpty()) return
        ledgers.keys.retainAll(keep)
        tried.retainAll(keep)
        store.prune(keep)
    }

    /** The scan's figures; zero when the wallet has no scan by design; null when its saved history cannot be read ([unreadable]). */
    fun balance(id: String): Balance? = when (val o = open(id)) {
        is Opened.Have -> o.ledger.snapshot().let { Balance(it.proven, it.reported, it.immature) }
        Opened.None -> Balance(0, 0)
        Opened.Unreadable -> null
    }

    private fun view(id: String) = ledger(id)?.snapshot()

    private fun entry(l: WalletLedger, snap: LedgerSnapshot, chain: Chain, index: Long, isGap: Boolean): AddressEntry {
        val address = l.address(chain.index.toLong(), index)
        val coins = snap.state.coins.filter { it.chain == chain.index.toLong() && it.index == index }
        val paying = snap.state.txs.filter { t -> t.paid.contains(chain.index.toLong() to index) }
        val state = when {
            coins.isEmpty() && paying.isEmpty() -> ProofState.UNUSED
            coins.any { it.state == CoinState.REPORTED } -> ProofState.REPORTED
            coins.any { it.state == CoinState.IMMATURE } -> ProofState.IMMATURE
            coins.isNotEmpty() -> ProofState.PROVEN
            paying.any { it.state != CoinState.REPORTED } -> ProofState.PROVEN
            else -> ProofState.REPORTED
        }
        return AddressEntry(chain, index.toInt(), address, state, coins.sumOf { it.sats }, seals.address(address), isGap)
    }

    /** The highest receive index the screens handed out as the receive address, per wallet. Kept in memory only: it decides whether a reservation may be given back. */
    private val shownUpTo = java.util.concurrent.ConcurrentHashMap<String, Long>()

    override fun receiveAddress(walletId: String): AddressEntry? {
        val l = ledger(walletId) ?: return null
        val snap = l.snapshot()
        if (snap.receive.waiting || snap.state.restorePending) return null
        shownUpTo.merge(walletId, snap.receive.index, ::maxOf)
        return entry(l, snap, Chain.RECEIVE, snap.receive.index, false)
    }

    override fun peekReceive(walletId: String, count: Int, prefer: Set<Int>): ReceiveBatch? {
        val l = ledger(walletId) ?: return null
        if (held(l)) return null
        val want = prefer.map { it.toLong() }.toSet()
        val indices = l.peekBatch(count, want) ?: return null
        val snap = l.snapshot()
        val holes = l.heldIn(indices)
        return ReceiveBatch(indices.map { entry(l, snap, Chain.RECEIVE, it, false) }, holes, l.reachableUsed(), prefer)
    }

    override fun checkAgain(walletId: String) { ledger(walletId)?.forceRestoreCheck() }

    private fun held(l: WalletLedger) = l.snapshot().state.restorePending

    override fun lapsedHolds(walletId: String): Map<Int, List<String>> = ledger(walletId)?.lapsedHolds()?.mapKeys { it.key.toInt() } ?: emptyMap()

    override fun reserveReceive(walletId: String, batch: ReceiveBatch): Boolean =
        ledger(walletId)?.takeIf { !held(it) }?.reserveBatch(batch.entries.map { it.index.toLong() }, batch.holes, batch.prefer.map { it.toLong() }.toSet()) == true

    /** Hands the ledger what became of each transaction of the batch (see [AddressBook.batchSent]). */
    override fun batchSent(walletId: String, batch: ReceiveBatch, sent: List<BatchOut>, notOut: List<Int>) {
        ledger(walletId)?.batchSent(
            sent.mapNotNull { o -> batch.entries.getOrNull(o.place)?.let { it.index.toLong() to OutRec(o.txid, 0L, o.spends) } }.toMap(),
            notOut.mapNotNull { batch.entries.getOrNull(it)?.index?.toLong() },
        )
    }

    /**
     * Gives a reservation back only when the receive address after it was never handed out meanwhile. If the screen showed it, the
     * cursor stays where it is: a payer may hold that address, and a spent address costs only gap, never a missed payment.
     */
    override fun releaseReceive(walletId: String, batch: ReceiveBatch) {
        val fresh = batch.fresh.map { it.index.toLong() }
        if (fresh.isEmpty() || (shownUpTo[walletId] ?: -1L) > fresh.last()) return
        ledger(walletId)?.releaseBatch(fresh)
    }

    override fun nextAddress(walletId: String): AddressEntry? {
        val l = ledger(walletId) ?: return null
        if (held(l) || !l.newAddress()) return null
        return receiveAddress(walletId)
    }

    override fun outstanding(walletId: String): List<AddressEntry> {
        val l = ledger(walletId) ?: return emptyList()
        val snap = l.snapshot()
        val shown = if (snap.state.restorePending) snap.receive.outstandingIndices.filter { it < snap.receive.index } else snap.receive.outstandingIndices
        return shown.map { entry(l, snap, Chain.RECEIVE, it, false) }
    }

    override fun list(walletId: String, chain: Chain): List<AddressEntry> {
        val l = ledger(walletId) ?: return emptyList()
        val snap = l.snapshot()
        return when (chain) {
            Chain.RECEIVE -> {
                val v = snap.receive
                val maxPaid = snap.state.txs.flatMap { it.paid }.filter { it.first == 0L }.maxOfOrNull { it.second } ?: -1L
                val last = minOf(maxOf(v.index + 4, maxPaid), maxOf(ReceiveGuard.maxIndex(v.provenUsed), snap.state.reserved.maxOrNull() ?: -1L))
                // while a restore check is unfinished the receive address is withheld, so it and every one after it are not listed
                val shown = if (snap.state.restorePending) minOf(last, v.index - 1) else last
                (0..shown).map { entry(l, snap, Chain.RECEIVE, it, it > v.index) }
            }
            Chain.CHANGE -> {
                val lowest = ReceiveGuard.lowestUnusedChange(snap.state.usedChange)
                val top = maxOf(snap.state.usedChange.maxOrNull() ?: -1L, lowest)
                (0..top + 3).map { entry(l, snap, Chain.CHANGE, it, it > top) }
            }
        }
    }

    override fun gap(walletId: String): GapStatus {
        val v = view(walletId)?.receive ?: return GapStatus(0, ReceiveGuard.LIMIT, ReceiveGuard.LIMIT)
        return GapStatus(v.outstanding, maxOf(v.remaining, 0), ReceiveGuard.LIMIT, v.warn, v.stopped, v.mayHaveBeenUsed, v.holes, v.gapRisk, v.waiting, scanWait = ledger(walletId)?.snapshot()?.state?.restorePending == true)
    }

    override fun xpub(walletId: String): String = xpubOf(walletId).orEmpty()

    override fun page(walletId: String, offset: Int, limit: Int): List<HistoryRow> {
        val l = ledger(walletId) ?: return emptyList()
        val snap = l.snapshot()
        if (offset == 0) {
            viewedAtOpen[walletId] = snap.state.viewedMillis
            l.markViewed()
        }
        val viewed = viewedAtOpen[walletId] ?: snap.state.viewedMillis
        val rows = snap.state.txs.sortedWith(
            compareBy<StoredTx> { if (it.height == 0) 0 else 1 }
                .thenByDescending { if (it.height == 0) it.firstSeenMillis else it.height.toLong() }
                .thenBy { it.txid },
        )
        return rows.drop(offset).take(limit).map { t ->
            HistoryRow(
                txid = t.txid,
                timeMillis = t.timeSeconds?.let { it * 1000 } ?: t.firstSeenMillis,
                delta = t.delta,
                state = when (t.state) {
                    CoinState.PROVEN -> ProofState.PROVEN
                    CoinState.IMMATURE -> ProofState.IMMATURE
                    CoinState.REPORTED -> ProofState.REPORTED
                },
                height = t.height.takeIf { it > 0 },
                seen = t.firstSeenMillis <= viewed,
            )
        }
    }

    override fun status(walletId: String): LedgerStatus {
        val l = ledger(walletId) ?: return LedgerStatus(Notice.NONE, null, false)
        val s = l.snapshot()
        val held = l.pending()
        val going = l.sending()
        val beyond = s.beyondWindow
        return LedgerStatus(s.notice, s.ageMillis, s.running, l.rebuilt, s.sources.badProof.size,
            sentNotSeen = held.count { it.handedOver && (!it.mayHaveGoneOut || it.id in going) },
            mayHaveGoneOut = held.count { it.mayHaveGoneOut && it.id !in going },
            restorePending = s.restorePending, beyondWindowCoins = beyond.size, beyondWindowSats = beyond.sumOf { it.sats },
            restoreSources = s.sources.restoreAsked, unprovenRows = s.state.txs.count { it.state != CoinState.PROVEN },
            checkedReceive = l.checkedReceive, checkedChange = l.checkedChange,
            setAsideHistory = s.setAside.count { it.reason == WatchOnlyScan.SetAsideReason.HISTORY_TOO_LONG },
            setAsideCrowded = s.setAside.count { it.reason == WatchOnlyScan.SetAsideReason.TOO_MANY_TRANSACTIONS },
            setAsideLong = s.setAside.filter { it.reason == WatchOnlyScan.SetAsideReason.TRANSACTION_TOO_LARGE }.map { it.txid }.distinct().size,
            setAsideBudget = s.setAside.count { it.reason == WatchOnlyScan.SetAsideReason.BUSY_BUDGET },
            coinsUnread = s.setAside.filter { it.reason == WatchOnlyScan.SetAsideReason.COINS_NOT_READ }.sumOf { it.unread },
            coinsUnreadSats = s.setAside.filter { it.reason == WatchOnlyScan.SetAsideReason.COINS_NOT_READ }.sumOf { it.unreadSats },
            setAsideLongBy = s.setAside.filter { it.reason == WatchOnlyScan.SetAsideReason.TRANSACTION_TOO_LARGE }.flatMap { it.by }.toSet(),
            progress = l.progress(),
            heldCoins = s.held.size, heldSats = s.heldSats, heldSinceMillis = s.held.minOfOrNull { it.lastProvenMillis })
    }

    override fun deferRestore(walletId: String) {
        synchronized(this) { restoring += walletId }
        ledger(walletId)?.deferRestore()
    }

    override fun acknowledgeUnread(walletId: String) { ledger(walletId)?.acknowledgeUnread() }

    override fun cancel(walletId: String) { ledger(walletId)?.cancel() }

    override fun refresh(walletId: String) {
        ledger(walletId)?.refresh()
    }

    override fun releaseHeld(walletId: String): Int = ledger(walletId)?.releaseMayHaveGoneOut() ?: 0

    override fun secondSource(walletId: String): SecondSourceOutcome =
        ledger(walletId)?.checkWithSecondSource() ?: SecondSourceOutcome.NoCoins

    override fun coins(walletId: String): List<io.github.rexstarbsv.simplysats.core.data.CoinRow> {
        val snap = view(walletId) ?: return emptyList()
        val xpub = xpubOf(walletId)
        // The same ordinal test the spend side applies ([io.github.rexstarbsv.simplysats.core.SpendSource]): a coin's locking
        // script is the bare P2PKH of its own key (that is how a watch-only wallet matched it), so this is the exact flag the
        // exclusion uses. Null xpub (nothing to derive) falls back to the value signal, which is all that test can see anyway.
        fun ordinal(txid: String, vout: Int, sats: Long, chain: Long, index: Long): Boolean =
            if (xpub == null) sats == 1L
            else io.github.rexstarbsv.simplysats.core.TxBuilder.mayCarryAnOrdinal(
                io.github.rexstarbsv.simplysats.core.TxBuilder.Utxo(
                    txid, vout.toLong(), sats,
                    io.github.rexstarbsv.simplysats.core.TxBuilder.p2pkhScript(io.github.rexstarbsv.simplysats.core.WatchOnly.publicKeyAt(xpub, chain, index)),
                ),
            )
        val proven = snap.state.coins.map {
            io.github.rexstarbsv.simplysats.core.data.CoinRow(
                it.txid, it.vout, it.sats, it.state, held = false, immature = it.state == CoinState.IMMATURE,
                ordinal = ordinal(it.txid, it.vout, it.sats, it.chain, it.index),
            )
        }
        val held = snap.held.map {
            io.github.rexstarbsv.simplysats.core.data.CoinRow(
                it.txid, it.vout, it.sats, if (it.immature) CoinState.IMMATURE else CoinState.PROVEN, held = true, immature = it.immature,
                ordinal = ordinal(it.txid, it.vout, it.sats, it.chain, it.index),
            )
        }
        return proven + held
    }

    /** A restore of words just typed: the wallet is not saved yet, and its scan is the one thing asked about it. */
    override fun restore(walletId: String) {
        synchronized(this) { restoring += walletId }
        ledger(walletId)?.restore()
    }
}

/** The wallet network of the app: the scan's balance, null when the saved history cannot be read, and the route as the inner one says. */
class LedgerNetwork(private val inner: WalletNetwork, private val hub: LedgerHub) : WalletNetwork {
    override fun balance(id: String): Balance? = hub.balance(id)
    override fun balanceLoaded(id: String): Boolean = hub.loaded(id)
    override fun <T> batched(block: () -> T): T = hub.batched(block)
    override fun forget(id: String) = hub.forget(id)
    override fun unforget(id: String) = hub.unforget(id)
    override fun route(): RouteState = inner.route()
    override fun retryRoute() = inner.retryRoute()
}
