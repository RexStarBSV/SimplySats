// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.ledger.CoinState
import io.github.rexstarbsv.simplysats.core.model.AmountUnit

/** One coin's line on the coins screen: its outpoint, amount, where it stands, and whether this wallet keeps it out of spends. */
data class CoinLine(
    val txid: String, val vout: Int, val sats: Long,
    val state: CoinState, val held: Boolean, val immature: Boolean, val frozen: Boolean,
    /** Looks like it may carry a 1Sat Ordinal: the wallet keeps it out of spends on its own, so the screen shows it view-only rather than a freeze switch. */
    val ordinal: Boolean = false,
) {
    override fun toString(): String = "CoinLine(vout=$vout, state=$state, held=$held, frozen=$frozen, ordinal=$ordinal)"
}

data class CoinsState(
    val unit: AmountUnit = AmountUnit.BSV,
    val coins: List<CoinLine> = emptyList(),
    /** What the frozen coins in [coins] add up to (they still count in the balance; they are only left out of spends). */
    val frozenSats: Long = 0,
    /** The wallet's frozen set could not be read now: the screen says so and the toggles are off, because a set that cannot be trusted is never changed. */
    val frozenUnread: Boolean = false,
    /** No wallet is open, or its saved history cannot be read now: there is nothing to list. */
    val unavailable: Boolean = false,
) {
    override fun toString(): String = "CoinsState(coins=${coins.size}, frozenUnread=$frozenUnread, unavailable=$unavailable)"
}

/**
 * The current wallet's unspent coins and which of them it keeps out of its spends (frozen). The ledger lists the coins; the
 * per-wallet frozen set ([FrozenCoinsViewModel]) says which are frozen and is where freeze and unfreeze write. Freezing never
 * changes a balance or moves a coin: a frozen coin is simply never chosen for a spend (the one chokepoint,
 * [io.github.rexstarbsv.simplysats.core.SpendSource], leaves it out). Fail-closed: when the frozen set cannot be read, the
 * screen shows it plainly and changes nothing, so a set that cannot be trusted is left alone and the spend side stays safe.
 */
class CoinsViewModel(
    private val s: Services,
    private val settings: SettingsViewModel,
    private val frozen: FrozenCoinsViewModel = FrozenCoinsViewModel(),
) : Store<CoinsState>(CoinsState(settings.state.unit)) {
    init { refresh() }

    private val id: String? get() = s.wallets.currentId()

    /** Reads the coins and the frozen set again. Called at open, after a freeze or unfreeze, and when the screen asks. */
    @Synchronized
    fun refresh() {
        val walletId = id
        if (walletId == null) {
            update { it.copy(unavailable = true, coins = emptyList(), frozenSats = 0, frozenUnread = false) }
            return
        }
        val rows = s.ledger.coins(walletId)
        val frozenList = frozen.frozen(walletId) // null when the frozen record could not be read
        val frozenSet = frozenList?.map { it.txid to it.vout }?.toHashSet()
        val lines = rows.map { r ->
            CoinLine(r.txid, r.vout, r.sats, r.state, r.held, r.immature, frozen = frozenSet?.contains(r.txid to r.vout) ?: false, ordinal = r.ordinal)
        }.sortedWith(compareByDescending<CoinLine> { it.frozen }.thenByDescending { it.sats }.thenBy { it.txid }.thenBy { it.vout })
        update {
            it.copy(
                unit = settings.state.unit,
                coins = lines,
                frozenSats = lines.filter { c -> c.frozen }.sumOf { c -> c.sats },
                frozenUnread = frozenList == null,
                unavailable = false,
            )
        }
    }

    /** Keeps [line] out of this wallet's spends. False (and nothing changes) when the set could not be read or written; the screen then refreshes to show the true state. */
    @Synchronized
    fun freeze(line: CoinLine): Boolean {
        val walletId = id ?: return false
        val ok = frozen.freeze(walletId, line.txid, line.vout)
        refresh()
        return ok
    }

    /** Lets [line] be spent again. False (and nothing changes) when the set could not be read or written. */
    @Synchronized
    fun unfreeze(line: CoinLine): Boolean {
        val walletId = id ?: return false
        val ok = frozen.unfreeze(walletId, line.txid, line.vout)
        refresh()
        return ok
    }

    fun toggleUnit() = update { it.copy(unit = if (it.unit == AmountUnit.BSV) AmountUnit.SATS else AmountUnit.BSV) }
}
