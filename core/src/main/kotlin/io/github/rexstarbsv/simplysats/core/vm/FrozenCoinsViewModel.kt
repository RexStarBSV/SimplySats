// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.backup.BackupFormat
import io.github.rexstarbsv.simplysats.core.backup.BackupFrozenCoin
import io.github.rexstarbsv.simplysats.core.model.FrozenCoins
import io.github.rexstarbsv.simplysats.core.model.FrozenCoinsStore
import io.github.rexstarbsv.simplysats.core.model.MemoryFrozenCoinsStore

/**
 * The coins a wallet keeps out of its spends, by outpoint: one set for every wallet. The freeze/unfreeze screen is slice 2;
 * the store and the exclusion at the one chokepoint ([io.github.rexstarbsv.simplysats.core.SpendSource]) are live now. Each
 * call reads the store fresh and refuses (false) when the record could not be read, so a set that cannot be trusted is never
 * overwritten and a spend keeps failing closed until it is cleared.
 */
class FrozenCoinsViewModel(private val store: FrozenCoinsStore = MemoryFrozenCoinsStore()) {
    /** The frozen outpoints of [walletId], or null when the record could not be read. */
    fun frozen(walletId: String): List<BackupFrozenCoin>? = (store.load(walletId) as? FrozenCoins.Known)?.coins

    /** True when [txid]:[vout] is frozen; false when it is not or the record could not be read. */
    fun isFrozen(walletId: String, txid: String, vout: Int): Boolean =
        frozen(walletId)?.any { it.txid == txid && it.vout == vout } ?: false

    /** False when the record could not be read, it is already frozen, the set is full, or it could not be written. */
    fun freeze(walletId: String, txid: String, vout: Int): Boolean {
        val now = frozen(walletId) ?: return false
        if (now.size >= BackupFormat.MAX_FROZEN || now.any { it.txid == txid && it.vout == vout }) return false
        return runCatching { store.save(walletId, now + BackupFrozenCoin(txid, vout)) }.isSuccess
    }

    /** False when the record could not be read, it was not frozen, or it could not be written. */
    fun unfreeze(walletId: String, txid: String, vout: Int): Boolean {
        val now = frozen(walletId) ?: return false
        val left = now.filterNot { it.txid == txid && it.vout == vout }
        return left.size != now.size && runCatching { store.save(walletId, left) }.isSuccess
    }
}
