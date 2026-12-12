// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

import io.github.rexstarbsv.simplysats.core.backup.BackupFrozenCoin
import io.github.rexstarbsv.simplysats.core.backup.BackupPayee
import io.github.rexstarbsv.simplysats.core.backup.BackupTxNote

/**
 * Where the address book (payees) is kept: one book for every wallet. [load] never throws; a record that cannot be read
 * reads as an empty book. [save] may throw when the phone's storage refuses, and then nothing is written.
 */
interface AddressBookStore {
    fun load(): List<BackupPayee>
    fun save(list: List<BackupPayee>)
}

/** Where the notes on transactions are kept, by txid: one set for every wallet. Same contract as [AddressBookStore]. */
interface TxNoteStore {
    fun load(): List<BackupTxNote>
    fun save(list: List<BackupTxNote>)
}

/**
 * The outcome of reading a wallet's frozen coins. [Unreadable] means the sealed record was damaged or the keystore did not
 * answer: a spend must refuse on it, never read it as "nothing is frozen", or a coin the user froze could be offered and spent.
 */
sealed interface FrozenCoins {
    data class Known(val coins: List<BackupFrozenCoin>) : FrozenCoins
    data object Unreadable : FrozenCoins

    /** The coins when the record read cleanly, an empty list when it did not: for a reader that may treat an unreadable set as empty (a backup, a screen), never for a spend. */
    fun orEmpty(): List<BackupFrozenCoin> = when (this) {
        is Known -> coins
        Unreadable -> emptyList()
    }
}

/**
 * Where the frozen coins are kept, by outpoint: one set for every wallet, keyed per wallet like the scan state. [load] never
 * throws; it answers [FrozenCoins.Unreadable] when the record could not be trusted so a spend can fail closed. [save] may throw
 * when the storage refuses (or when the record was unreadable and must not be overwritten), and then nothing is written.
 */
interface FrozenCoinsStore {
    fun load(walletId: String): FrozenCoins
    fun save(walletId: String, coins: List<BackupFrozenCoin>)
}

/** Memory only, for the gallery and the tests. */
class MemoryAddressBookStore(var value: List<BackupPayee> = emptyList()) : AddressBookStore {
    override fun load(): List<BackupPayee> = value
    override fun save(list: List<BackupPayee>) { value = list.toList() }
}

/** Memory only, for the gallery and the tests. */
class MemoryTxNoteStore(var value: List<BackupTxNote> = emptyList()) : TxNoteStore {
    override fun load(): List<BackupTxNote> = value
    override fun save(list: List<BackupTxNote>) { value = list.toList() }
}

/** Memory only, for the gallery and the tests. One set per wallet id; a read is always [FrozenCoins.Known]. */
class MemoryFrozenCoinsStore(val byWallet: MutableMap<String, List<BackupFrozenCoin>> = HashMap()) : FrozenCoinsStore {
    override fun load(walletId: String): FrozenCoins = FrozenCoins.Known(byWallet[walletId].orEmpty())
    override fun save(walletId: String, coins: List<BackupFrozenCoin>) { byWallet[walletId] = coins.toList() }
}

/** How a restored book and notes join the ones already on the phone: a union, and what is already here wins a clash. */
object UserListMerge {
    /** A payee is the same payee when kind and value match. */
    fun payees(existing: List<BackupPayee>, incoming: List<BackupPayee>): List<BackupPayee> {
        val seen = HashSet<Pair<String, String>>()
        val out = ArrayList<BackupPayee>(existing.size + incoming.size)
        for (p in existing + incoming) if (seen.add(p.kind to p.value)) out += p
        return out
    }

    /** A note is the same note when the txid matches. */
    fun notes(existing: List<BackupTxNote>, incoming: List<BackupTxNote>): List<BackupTxNote> {
        val seen = HashSet<String>()
        val out = ArrayList<BackupTxNote>(existing.size + incoming.size)
        for (n in existing + incoming) if (seen.add(n.txid)) out += n
        return out
    }

    /** A frozen coin is the same coin when the outpoint (txid and vout) matches. */
    fun frozen(existing: List<BackupFrozenCoin>, incoming: List<BackupFrozenCoin>): List<BackupFrozenCoin> {
        val seen = HashSet<Pair<String, Int>>()
        val out = ArrayList<BackupFrozenCoin>(existing.size + incoming.size)
        for (c in existing + incoming) if (seen.add(c.txid to c.vout)) out += c
        return out
    }
}
