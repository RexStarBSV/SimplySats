// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.backup.BackupFormat
import io.github.rexstarbsv.simplysats.core.backup.BackupPayee
import io.github.rexstarbsv.simplysats.core.backup.BackupTxNote
import io.github.rexstarbsv.simplysats.core.model.AddressBookStore
import io.github.rexstarbsv.simplysats.core.model.MemoryAddressBookStore
import io.github.rexstarbsv.simplysats.core.model.MemoryTxNoteStore
import io.github.rexstarbsv.simplysats.core.model.TxNoteStore

/** The address book and the notes as the screens see them. Plain data, never secret. */
data class AddressBookState(
    val payees: List<BackupPayee> = emptyList(),
    val notes: List<BackupTxNote> = emptyList(),
) {
    override fun toString(): String = "AddressBookState(payees=${payees.size}, notes=${notes.size})"
}

/**
 * The address book (payees) and the notes on transactions: one of each for every wallet. A payee is told apart by kind and
 * value, a note by txid. The calls here only refuse what cannot be kept (a duplicate, a full list, a store that did not
 * write) and answer false; checking and clamping what is typed belongs to the screen. A backup never waits on any of it.
 */
class AddressBookViewModel(
    private val book: AddressBookStore = MemoryAddressBookStore(),
    private val noteStore: TxNoteStore = MemoryTxNoteStore(),
) : Store<AddressBookState>(AddressBookState()) {
    init { reload() }

    /** Reads both lists again from the stores. */
    @Synchronized
    fun reload() {
        val payees = try { book.load() } catch (e: Exception) { emptyList() }
        val notes = try { noteStore.load() } catch (e: Exception) { emptyList() }
        update { it.copy(payees = payees, notes = notes) }
    }

    /** False when a payee of the same kind and value is there, the book is full, or it could not be written. */
    @Synchronized
    fun add(payee: BackupPayee): Boolean {
        val now = state.payees
        if (now.size >= BackupFormat.MAX_PAYEES || now.any { it.kind == payee.kind && it.value == payee.value }) return false
        return writePayees(now + payee)
    }

    /** Replaces the payee [old] by [new]. False when [old] is not there, [new] would clash with another payee, or it could not be written. */
    @Synchronized
    fun edit(old: BackupPayee, new: BackupPayee): Boolean {
        val now = state.payees
        val at = now.indexOfFirst { it.kind == old.kind && it.value == old.value }
        if (at < 0) return false
        if (now.withIndex().any { (i, p) -> i != at && p.kind == new.kind && p.value == new.value }) return false
        return writePayees(now.toMutableList().also { it[at] = new })
    }

    /** False when the payee is not there or the book could not be written. */
    @Synchronized
    fun delete(payee: BackupPayee): Boolean {
        val now = state.payees
        val left = now.filterNot { it.kind == payee.kind && it.value == payee.value }
        return left.size != now.size && writePayees(left)
    }

    /** The note on a transaction, or null. */
    fun note(txid: String): String? = state.notes.firstOrNull { it.txid == txid }?.note

    /** Sets the note on [txid]; an empty [text] removes it. False when the list is full or could not be written. */
    @Synchronized
    fun setNote(txid: String, text: String): Boolean {
        val now = state.notes
        val rest = now.filterNot { it.txid == txid }
        val next = if (text.isEmpty()) rest else {
            if (rest.size >= BackupFormat.MAX_TX_NOTES) return false
            rest + BackupTxNote(txid, text)
        }
        return writeNotes(next)
    }

    /** Sets the note on [txid] only when it has none (a note the user wrote is never replaced). False when one is there or it could not be kept. */
    @Synchronized
    fun addNoteIfAbsent(txid: String, text: String): Boolean {
        if (text.isEmpty() || state.notes.any { it.txid == txid }) return false
        return setNote(txid, text)
    }

    private fun writePayees(next: List<BackupPayee>): Boolean = try {
        book.save(next)
        update { it.copy(payees = next) }
        true
    } catch (e: Exception) {
        false
    }

    private fun writeNotes(next: List<BackupTxNote>): Boolean = try {
        noteStore.save(next)
        update { it.copy(notes = next) }
        true
    } catch (e: Exception) {
        false
    }
}
