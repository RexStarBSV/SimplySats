// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.ledger.CoinState
import io.github.rexstarbsv.simplysats.core.ledger.StoredCoin

/**
 * The spendable coins of a wallet, mapped from the ledger's coins into the [TxBuilder] input shape.
 *
 * Spends draw ONLY from proven coins. A coin is [CoinState.PROVEN] only once its proof folds to the wallet's OWN
 * header at the coin's height, re-checked every pass and put back to reported on a chain change, so spending is as
 * trust-minimised as the reads: a lying source cannot conjure a spendable coin, and a reorged-out coin stops being
 * spendable. Reported (mined but not proven here, or in the mempool) and immature (young coinbase) coins are never
 * spent. Coins that may carry a 1Sat Ordinal are excluded too, so one is never paid away as a fee or change (the same
 * guard [TxBuilder.selectCoins] applies).
 *
 * The locking script comes from PUBLIC derivation off the account xpub ([WatchOnly.publicKeyAt]), so this needs no
 * private key; signing a selected coin later derives its key from the seed at (coin.chain, coin.index). Pure JVM.
 */
object SpendSource {

    /**
     * The proven, non-ordinal coins of [accountXpub], each with the (chain, index) needed to sign it
     * ([SpendBuilder.SpendableCoin]). The one place the proven + ordinal + frozen filter lives: a coin whose outpoint is in
     * [frozenOutpoints] is never offered, so a frozen coin cannot be selected, folded into fee or change, or sent.
     */
    fun spendableCoins(coins: List<StoredCoin>, accountXpub: String, frozenOutpoints: Set<Pair<String, Int>> = emptySet()): List<SpendBuilder.SpendableCoin> =
        coins.asSequence()
            .filter { it.state == CoinState.PROVEN }
            .map { c ->
                SpendBuilder.SpendableCoin(
                    utxo = TxBuilder.Utxo(
                        txidHex = c.txid,
                        vout = c.vout.toLong(),
                        valueSats = c.sats,
                        scriptPubKey = TxBuilder.p2pkhScript(WatchOnly.publicKeyAt(accountXpub, c.chain, c.index)),
                    ),
                    chain = c.chain,
                    index = c.index,
                    height = c.height,
                )
            }
            .filterNot { TxBuilder.mayCarryAnOrdinal(it.utxo) }
            .filterNot { (it.utxo.txidHex to it.utxo.vout.toInt()) in frozenOutpoints }
            .toList()

    /**
     * The held coins of [accountXpub] ([io.github.rexstarbsv.simplysats.core.ledger.HeldCoin]: proven earlier at an address the last pass
     * could not read) in the same shape, the immature ones and any that may carry an ordinal left out. Offered only to a spend the user
     * ticked "spend anyway" for.
     */
    fun heldCoins(held: List<io.github.rexstarbsv.simplysats.core.ledger.HeldCoin>, accountXpub: String, frozenOutpoints: Set<Pair<String, Int>> = emptySet()): List<SpendBuilder.SpendableCoin> =
        held.asSequence()
            .filter { !it.immature }
            .map { c ->
                SpendBuilder.SpendableCoin(
                    utxo = TxBuilder.Utxo(c.txid, c.vout.toLong(), c.sats, TxBuilder.p2pkhScript(WatchOnly.publicKeyAt(accountXpub, c.chain, c.index))),
                    chain = c.chain, index = c.index, height = c.height,
                )
            }
            .filterNot { TxBuilder.mayCarryAnOrdinal(it.utxo) }
            .filterNot { (it.utxo.txidHex to it.utxo.vout.toInt()) in frozenOutpoints }
            .toList()
}
