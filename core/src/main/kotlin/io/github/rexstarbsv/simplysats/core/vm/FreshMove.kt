// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.data.LedgerStatus
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.data.current
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.data.UnlockResult
import io.github.rexstarbsv.simplysats.core.model.Balance
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.signer.Level3

/**
 * "Change cold level" to fresh words on a signer: the wallet whose coins are to move to the new level 3 wallet, held in
 * memory only while Setup runs. It is cleared whenever Setup is left without finishing and whenever the app locks, so a
 * later, unrelated wallet never inherits a pre-filled "send everything".
 */
class FreshMove {
    private var from: String? = null

    val active: Boolean get() = from != null

    fun begin(oldWalletId: String?) { from = oldWalletId }

    fun clear() { from = null }

    /** Where the old wallet's coins go: the old wallet and the receive address of the new one. */
    class Offer(val fromId: String, val address: String)

    /**
     * Setup reached DONE. Returns the move to offer, or null (and forgets the move) unless the wallet just made is a
     * different, level 3 wallet with a signer and the old one is still a spendable level 1 or 2 wallet. The old wallet is
     * marked "move pending" first: it is kept, with a banner, until the coins have arrived.
     */
    fun offer(s: Services): Offer? {
        val old = from ?: return null
        from = null
        val fresh = s.wallets.current() ?: return null
        if (!Level3.enabled || fresh.id == old || fresh.level != ColdLevel.THREE || !fresh.signer) return null
        val oldInfo = s.wallets.wallets().firstOrNull { it.id == old } ?: return null
        if (oldInfo.level == ColdLevel.THREE || oldInfo.watchOnly) return null
        val address = s.addresses.receiveAddress(fresh.id)?.address ?: return null
        if (!s.wallets.markMovePending(old)) return null
        return Offer(old, address)
    }
}

/** What the banner on a wallet with a move pending offers. */
enum class MoveBannerState { NONE, WAITING, CAN_FINISH }

/**
 * NONE unless a move is pending. CAN_FINISH only when the proven balance is 0 AND the wallet's ledger has no payment
 * reserved, sent and not yet seen, or flagged "may have gone out", and no history row without a proof, and no held coin, set-aside place or unread coin (a coin that could not be read is not a coin that is not there); anything else
 * (or no ledger answer, or a saved history that cannot be read) is WAITING. A balance of 0 alone is not enough: a signed payment's coins leave the balance at once.
 */
fun moveBannerState(wallet: WalletInfo?, balance: Balance?, ledger: LedgerStatus?): MoveBannerState = when {
    wallet == null || !wallet.movePending -> MoveBannerState.NONE
    balance != null && ledger != null && ledger.ageMillis != null && !ledger.running && !ledger.rebuilt && !ledger.restorePending &&
        balance.proven == 0L && balance.reportedOnly == 0L && balance.immature == 0L &&
        ledger.sentNotSeen == 0 && ledger.mayHaveGoneOut == 0 && ledger.unprovenRows == 0 &&
        ledger.heldCoins == 0 && ledger.setAsideHistory == 0 && ledger.setAsideCrowded == 0 && ledger.setAsideLong == 0 &&
        ledger.setAsideBudget == 0 && ledger.coinsUnread == 0 && ledger.notice != io.github.rexstarbsv.simplysats.core.ledger.Notice.PARTIAL -> MoveBannerState.CAN_FINISH
    else -> MoveBannerState.WAITING
}

/**
 * The banner of a wallet whose coins are moving to a fresh level 3 wallet. While the move is not proven it only says
 * so. When it is (see [moveBannerState]) it offers Erase, and "keep for watching only",
 * which needs the typed PIN or password: a level 1 wallet's seed and its key go then, through the vault's verified deletion.
 */
class MoveBannerViewModel(private val s: Services) {
    fun state(wallet: WalletInfo?): MoveBannerState =
        if (wallet == null) MoveBannerState.NONE else moveBannerState(wallet, s.wallets.balance(wallet.id), s.ledger.status(wallet.id))

    /** Give up the move (typed secret): the wallet is as it was. Allowed while the move is pending, whatever the balance. */
    fun cancel(wallet: WalletInfo, secret: String): UnlockResult {
        if (state(wallet) == MoveBannerState.NONE) return UnlockResult.Wrong
        return s.wallets.cancelMove(wallet.id, secret)
    }

    /** Keep the old wallet for watching only. Refused unless the banner would offer it. */
    fun finish(wallet: WalletInfo, secret: String): UnlockResult {
        if (state(wallet) != MoveBannerState.CAN_FINISH) return UnlockResult.Wrong
        return s.wallets.finishMove(wallet.id, secret)
    }
}
