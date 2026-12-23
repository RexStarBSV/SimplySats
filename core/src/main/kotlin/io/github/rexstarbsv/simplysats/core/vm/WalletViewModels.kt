// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.data.SecondSourceOutcome
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.data.RevealResult
import io.github.rexstarbsv.simplysats.core.data.StorageProblem
import io.github.rexstarbsv.simplysats.core.data.current
import io.github.rexstarbsv.simplysats.core.model.AddressEntry
import io.github.rexstarbsv.simplysats.core.model.AmountUnit
import io.github.rexstarbsv.simplysats.core.model.Chain
import io.github.rexstarbsv.simplysats.core.model.FiatLine
import io.github.rexstarbsv.simplysats.core.model.GapStatus
import io.github.rexstarbsv.simplysats.core.model.HistoryRow
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

enum class UnlockError { WRONG, THROTTLED, UNAVAILABLE, STORAGE }

data class BackupState(
    val unlocked: Boolean,
    val words: List<String>? = null,
    val error: UnlockError? = null,
    val waitSeconds: Int = 0,
    val problem: StorageProblem? = null,
) {
    override fun toString(): String = "BackupState(unlocked=$unlocked, error=$error)"
}

/** Level 1 shows the words after the password. Levels 2 and 3 never hold words and show path and seal only. */
class BackupViewModel(private val s: Services) :
    Store<BackupState>(BackupState(unlocked = s.wallets.current()?.holdsWords != true)), Wipeable {
    val wallet: WalletInfo get() = s.wallets.current()!!
    val pathLine: String get() = s.backup.pathLine(wallet.id)
    val wordsAreElsewhere: Boolean get() = !wallet.holdsWords
    val wordCount: Int get() = wallet.wordCount

    /** The words come out of the vault only for a typed PIN or password; the fingerprint is never enough here. */
    fun unlock(secret: String): Unit = work {
        when (val r = s.backup.reveal(wallet.id, secret)) {
            is RevealResult.Words -> update { it.copy(unlocked = true, words = r.words, error = null) }
            RevealResult.Wrong -> update { it.copy(error = UnlockError.WRONG) }
            is RevealResult.Throttled -> update { it.copy(error = UnlockError.THROTTLED, waitSeconds = r.waitSeconds) }
            RevealResult.Unavailable -> update { it.copy(error = UnlockError.UNAVAILABLE) }
            is RevealResult.CannotOpen -> update { it.copy(error = UnlockError.STORAGE, problem = r.problem) }
        }
    }

    /** Wipes the words from state when the screen is left. */
    fun hide() = update { BackupState(unlocked = !wallet.holdsWords) }

    /** The screen went off or the app left: the words go at once, not when the screen is next drawn. */
    override fun wipe() {
        markWiped()
        reset(BackupState(unlocked = s.wallets.current()?.holdsWords != true))
    }
}

enum class AddressTab { RECEIVE, CHANGE, UNSPENT }

/** The manual second-source check: first it says what it costs in privacy, then it runs, then it shows the result per coin. */
enum class SecondCheckPhase { IDLE, EXPLAIN, WORKING, DONE }

data class AddressesState(
    val tab: AddressTab = AddressTab.RECEIVE,
    val query: String = "",
    val showGap: Boolean = false,
    val checkPhase: SecondCheckPhase = SecondCheckPhase.IDLE,
    val checkOutcome: SecondSourceOutcome? = null,
)

class AddressesViewModel(private val s: Services) : Store<AddressesState>(AddressesState()) {
    private val id: String get() = s.wallets.currentId()!!

    /** Opens the privacy notice. Nothing is asked of anyone until [confirmSecondCheck]. */
    fun startSecondCheck() = update { it.copy(checkPhase = SecondCheckPhase.EXPLAIN, checkOutcome = null) }

    /** Puts the check in a given phase without asking anyone: the debug gallery's way to show each state. */
    fun showSecondCheck(phase: SecondCheckPhase, outcome: SecondSourceOutcome? = null) =
        update { it.copy(checkPhase = phase, checkOutcome = outcome) }

    fun closeSecondCheck() = update { it.copy(checkPhase = SecondCheckPhase.IDLE, checkOutcome = null) }

    /**
     * After the notice: offline asks "Go online?" first. Then every coin of the wallet is asked of a second operator.
     * Blocking, run off the main thread. Spent coins are already marked for a fresh pass when this returns.
     */
    fun confirmSecondCheck() {
        if (state.checkPhase != SecondCheckPhase.EXPLAIN) return
        if (!s.net.ensure(::runSecondCheck, declined = { closeSecondCheck() })) return
        runSecondCheck()
    }

    private fun runSecondCheck() {
        update { it.copy(checkPhase = SecondCheckPhase.WORKING) }
        val walletId = id
        val out = try {
            s.ledger.secondSource(walletId)
        } catch (e: Exception) {
            SecondSourceOutcome.CannotCheck
        }
        update { it.copy(checkPhase = SecondCheckPhase.DONE, checkOutcome = out) }
    }

    val gap: GapStatus get() = s.addresses.gap(id)

    /** The saved history cannot be read now: the lists and their amounts are not shown. */
    val historyUnavailable: Boolean get() = s.wallets.balance(id) == null

    /** Retry after "unavailable": the saved history is asked again at once. */
    fun retryHistory() {
        s.ledger.retryHistory(id)
        update { it.copy() }
    }

    fun setTab(t: AddressTab) = update { it.copy(tab = t) }
    fun setQuery(q: String) = update { it.copy(query = q) }
    fun toggleGap() = update { it.copy(showGap = !it.showGap) }

    fun rows(): List<AddressEntry> {
        if (historyUnavailable) return emptyList()
        val st = state
        val base = when (st.tab) {
            AddressTab.RECEIVE -> s.addresses.list(id, Chain.RECEIVE).filter { st.showGap || !it.isGap }
            AddressTab.CHANGE -> s.addresses.list(id, Chain.CHANGE).filter { st.showGap || !it.isGap }
            AddressTab.UNSPENT -> Chain.values().flatMap { s.addresses.list(id, it) }.filter { it.balance > 0 }
        }
        val q = st.query.trim()
        if (q.isEmpty()) return base
        return base.filter {
            it.address.contains(q, ignoreCase = true) || it.pathLabel.contains(q) || it.seal.code.contains(q, ignoreCase = true)
        }
    }

    fun entry(chain: Chain, index: Int): AddressEntry? = s.addresses.list(id, chain).firstOrNull { it.index == index }
}

data class XpubState(val acknowledged: Boolean = false, val confirmingCopy: Boolean = false, val copied: Boolean = false)

class XpubViewModel(private val s: Services) : Store<XpubState>(XpubState()) {
    val wallet: WalletInfo get() = s.wallets.current()!!
    val xpub: String get() = s.addresses.xpub(wallet.id)

    fun acknowledge() = update { it.copy(acknowledged = true) }
    fun requestCopy() {
        if (state.acknowledged) update { it.copy(confirmingCopy = true, copied = false) }
    }
    fun cancelCopy() = update { it.copy(confirmingCopy = false) }

    /** Returns the text to put on the clipboard, only after the second confirm. */
    fun confirmCopy(): String? {
        if (!state.confirmingCopy) return null
        update { it.copy(confirmingCopy = false, copied = true) }
        return xpub
    }
}

data class DateGroup(val date: LocalDate, val isToday: Boolean, val rows: List<HistoryRow>)

data class HistoryState(
    val unit: AmountUnit,
    val rows: List<HistoryRow> = emptyList(),
    val allLoaded: Boolean = false,
    val selected: HistoryRow? = null,
    val copied: Boolean = false,
    /** The saved history cannot be read now: no row, until Retry reads it. */
    val unavailable: Boolean = false,
)

class HistoryViewModel(
    private val s: Services,
    private val settings: SettingsViewModel,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val pageSize: Int = 15,
) : Store<HistoryState>(HistoryState(settings.state.unit)) {
    private val id: String get() = s.wallets.currentId()!!

    /** The proven balance; null when the saved history cannot be read now (never a number then). */
    val balance: Long? get() = s.wallets.balance(id)?.proven

    init { read() }

    /** The fiat figures beside the balance and beside a row, at the user's own rate; null with no rate or no balance. */
    fun fiatBalance(locale: Locale): FiatLine? = balance?.let { settings.fiat.line(it, locale) }
    fun fiatRow(row: HistoryRow, locale: Locale): FiatLine? = settings.fiat.line(row.delta, locale)

    private fun read() {
        if (balance == null) update { it.copy(unavailable = true, rows = emptyList(), allLoaded = true) }
        else {
            update { it.copy(unavailable = false, rows = emptyList(), allLoaded = false) }
            loadMore()
        }
    }

    /** Retry after "unavailable": the saved history is asked again at once and the screen shows what it finds. */
    fun retryHistory() {
        s.ledger.retryHistory(id)
        read()
    }

    fun loadMore() {
        if (state.allLoaded || state.unavailable) return
        val page = s.history.page(id, state.rows.size, pageSize)
        update { it.copy(rows = it.rows + page, allLoaded = page.size < pageSize) }
    }

    fun toggleUnit() = update { it.copy(unit = if (it.unit == AmountUnit.BSV) AmountUnit.SATS else AmountUnit.BSV) }
    fun select(row: HistoryRow) = update { it.copy(selected = row, copied = false) }
    fun dismiss() = update { it.copy(selected = null) }
    fun markCopied() = update { it.copy(copied = true) }

    fun groups(): List<DateGroup> {
        val today = Instant.ofEpochMilli(s.clock()).atZone(zone).toLocalDate()
        return state.rows.groupBy { Instant.ofEpochMilli(it.timeMillis).atZone(zone).toLocalDate() }
            .map { (d, r) -> DateGroup(d, d == today, r) }
    }
}
