// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vault

import io.github.rexstarbsv.simplysats.core.JsonReader
import io.github.rexstarbsv.simplysats.core.JsonWriter
import io.github.rexstarbsv.simplysats.core.backup.BackupFrozenCoin
import io.github.rexstarbsv.simplysats.core.backup.BackupPayee
import io.github.rexstarbsv.simplysats.core.backup.BackupTxNote
import io.github.rexstarbsv.simplysats.core.model.AddressBookStore
import io.github.rexstarbsv.simplysats.core.model.FrozenCoins
import io.github.rexstarbsv.simplysats.core.model.FrozenCoinsStore
import io.github.rexstarbsv.simplysats.core.model.TxNoteStore
import java.util.concurrent.ConcurrentHashMap

/**
 * One sealed list in the vault's folder ([DeviceSeal.Record]): private to the app, left out of the unlock path, sealed under the
 * phone's Keystore seal key like `settings/network` (the store has no typed secret to hand, and the book is wanted while
 * a backup is made). Not a defence against code running as the app. A record that does not open reads as an empty list and
 * is kept beside (`<path>.unreadable-<millis>`, one copy) before the next save; a Keystore that does not answer reads as
 * empty and refuses every save in that run, so a saved list is never replaced by an empty one.
 */
internal class SealedListFile<T>(
    private val files: VaultFiles,
    private val seal: DeviceSeal,
    private val record: DeviceSeal.Record,
    private val toMap: (T) -> Map<String, Any?>,
    private val fromMap: (Map<*, *>) -> T?,
    private val clock: () -> Long,
) {
    private enum class Seen { FINE, DAMAGED, UNAVAILABLE }

    @Volatile
    private var seen = Seen.FINE

    @Synchronized
    fun load(): List<T> {
        val bytes = files.read(record.name) ?: return emptyList<T>().also { seen = Seen.FINE }
        return when (val o = seal.open(record, bytes)) {
            is DeviceSeal.Opened.Ok -> parse(o.payload).also { seen = if (it == null) Seen.DAMAGED else Seen.FINE } ?: emptyList()
            DeviceSeal.Opened.Damaged -> emptyList<T>().also { seen = Seen.DAMAGED }
            DeviceSeal.Opened.Unavailable -> emptyList<T>().also { seen = Seen.UNAVAILABLE }
        }
    }

    /** Like [load], but null when the record was damaged or the keystore did not answer: a caller that must not read an unreadable record as empty refuses instead. */
    @Synchronized
    fun loadOrNull(): List<T>? {
        val list = load()
        return if (seen == Seen.FINE) list else null
    }

    @Synchronized
    fun save(list: List<T>) {
        check(seen != Seen.UNAVAILABLE) { "the phone's secure storage did not answer when ${record.name} was read; it is kept and not replaced" }
        val doc = linkedMapOf<String, Any?>("v" to 1L, "items" to list.map(toMap))
        val sealed = seal.seal(record, JsonWriter.write(doc).toByteArray(Charsets.UTF_8))
        if (seen == Seen.DAMAGED) setAside()
        files.write(record.name, sealed)
        seen = Seen.FINE
    }

    private fun setAside() {
        val old = files.read(record.name) ?: return
        val dir = record.name.substringBeforeLast('/', "")
        val prefix = record.name.substringAfterLast('/') + ".unreadable-"
        for (n in files.names(dir)) if (n.startsWith(prefix)) files.deleteFile(if (dir.isEmpty()) n else "$dir/$n")
        files.write("${record.name}.unreadable-${clock()}", old)
    }

    private fun parse(bytes: ByteArray): List<T>? = try {
        val map = JsonReader.parse(String(bytes, Charsets.UTF_8), record.capacity() + 1) as? Map<*, *>
        if (map == null || map["v"] != 1L) null
        else (map["items"] as? List<*>)?.mapNotNull { (it as? Map<*, *>)?.let(fromMap) }
    } catch (e: JsonReader.JsonError) {
        null
    }
}

/** The address book as `settings/addressbook` ([DeviceSeal.ADDRESS_BOOK]). */
class VaultAddressBook(files: VaultFiles, seal: DeviceSeal, clock: () -> Long = System::currentTimeMillis) : AddressBookStore {
    private val file = SealedListFile(
        files, seal, DeviceSeal.ADDRESS_BOOK,
        { p: BackupPayee -> linkedMapOf("kind" to p.kind, "value" to p.value, "label" to p.label, "note" to p.note) },
        { m ->
            val kind = m["kind"] as? String
            val value = m["value"] as? String
            val label = m["label"] as? String
            if (kind == null || value == null || label == null) null else BackupPayee(kind, value, label, m["note"] as? String)
        },
        clock,
    )

    override fun load(): List<BackupPayee> = file.load()
    override fun save(list: List<BackupPayee>) = file.save(list)
}

/** The transaction notes as `settings/txnotes` ([DeviceSeal.TX_NOTES]). */
class VaultTxNotes(files: VaultFiles, seal: DeviceSeal, clock: () -> Long = System::currentTimeMillis) : TxNoteStore {
    private val file = SealedListFile(
        files, seal, DeviceSeal.TX_NOTES,
        { n: BackupTxNote -> linkedMapOf("txid" to n.txid, "note" to n.note) },
        { m ->
            val txid = m["txid"] as? String
            val note = m["note"] as? String
            if (txid == null || note == null) null else BackupTxNote(txid, note)
        },
        clock,
    )

    override fun load(): List<BackupTxNote> = file.load()
    override fun save(list: List<BackupTxNote>) = file.save(list)
}

/**
 * The frozen coins as `frozen/<id>/coins` ([DeviceSeal.frozen]): one sealed list per wallet, kept beside that wallet's scan
 * state, left out of the unlock path and sealed under the same Keystore seal key. One [SealedListFile] is held per wallet id,
 * so its damaged/unavailable guard (a record that did not answer is never replaced by an empty one, a damaged one is set aside
 * before the next save) holds across a load and the save that follows. [load] says [FrozenCoins.Unreadable] when the record
 * could not be read, so a spend fails closed rather than offer a coin whose freeze cannot be confirmed.
 */
class VaultFrozenCoins(
    private val files: VaultFiles,
    private val seal: DeviceSeal,
    private val clock: () -> Long = System::currentTimeMillis,
) : FrozenCoinsStore {
    private val perWallet = ConcurrentHashMap<String, SealedListFile<BackupFrozenCoin>>()

    private fun of(walletId: String): SealedListFile<BackupFrozenCoin> = perWallet.getOrPut(walletId) {
        SealedListFile(
            files, seal, DeviceSeal.frozen(walletId),
            { c: BackupFrozenCoin -> linkedMapOf("txid" to c.txid, "vout" to c.vout.toLong()) },
            { m ->
                val txid = m["txid"] as? String
                val vout = (m["vout"] as? Long)?.toInt()
                if (txid == null || vout == null) null else BackupFrozenCoin(txid, vout)
            },
            clock,
        )
    }

    override fun load(walletId: String): FrozenCoins =
        of(walletId).loadOrNull()?.let { FrozenCoins.Known(it) } ?: FrozenCoins.Unreadable

    override fun save(walletId: String, coins: List<BackupFrozenCoin>) = of(walletId).save(coins)

    companion object {
        /** The folder that holds every wallet's frozen record, so an erase can drop one wallet's and a reset can drop them all. */
        const val DIR = "frozen"
    }
}
