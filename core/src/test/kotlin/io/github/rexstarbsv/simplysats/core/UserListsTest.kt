// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.backup.BackupFrozenCoin
import io.github.rexstarbsv.simplysats.core.backup.BackupPayee
import io.github.rexstarbsv.simplysats.core.backup.BackupTxNote
import io.github.rexstarbsv.simplysats.core.model.FrozenCoins
import io.github.rexstarbsv.simplysats.core.model.MemoryFrozenCoinsStore
import io.github.rexstarbsv.simplysats.core.vault.VaultFrozenCoins
import io.github.rexstarbsv.simplysats.core.model.MemoryAddressBookStore
import io.github.rexstarbsv.simplysats.core.model.MemoryTxNoteStore
import io.github.rexstarbsv.simplysats.core.model.UserListMerge
import io.github.rexstarbsv.simplysats.core.vault.DeviceSeal
import io.github.rexstarbsv.simplysats.core.vault.VaultAddressBook
import io.github.rexstarbsv.simplysats.core.vault.VaultTxNotes
import io.github.rexstarbsv.simplysats.core.vm.AddressBookViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UserListsTest {
    private val txA = "a".repeat(64)
    private val txB = "b".repeat(64)

    @JvmName("payeeFields") private fun fields(l: List<BackupPayee>) = l.map { listOf(it.kind, it.value, it.label, it.note) }
    @JvmName("noteFields") private fun fields(l: List<BackupTxNote>) = l.map { it.txid to it.note }

    private val sample = listOf(
        BackupPayee("paymail", "bob@example.com", "Bob", "rent"),
        BackupPayee("address", "1BoatSLRHtKNngkdXEeobR76b53LETtpyT", "Boat", null),
    )

    @Test
    fun memoryStoresRoundTrip() {
        val b = MemoryAddressBookStore()
        b.save(sample)
        assertEquals(fields(sample), fields(b.load()))
        val n = MemoryTxNoteStore()
        n.save(listOf(BackupTxNote(txA, "coffee")))
        assertEquals(listOf(txA to "coffee"), fields(n.load()))
    }

    @Test
    fun vaultStoresRoundTripThroughSealedFiles() {
        val files = MemoryFiles()
        val seal = DeviceSeal(SoftKeys())
        assertTrue(VaultAddressBook(files, seal).load().isEmpty())
        VaultAddressBook(files, seal).save(sample)
        VaultTxNotes(files, seal).save(listOf(BackupTxNote(txA, "coffee"), BackupTxNote(txB, "rent é")))
        assertEquals(fields(sample), fields(VaultAddressBook(files, seal).load()))
        assertEquals(listOf(txA to "coffee", txB to "rent é"), fields(VaultTxNotes(files, seal).load()))
        // The value must not sit in the file in the clear. Match the whole paymail: its '@' is outside the Base64
        // alphabet of a sealed record, so this can never collide with the ciphertext by chance (plain "bob" could).
        assertFalse(String(files.read("settings/addressbook")!!, Charsets.US_ASCII).contains("bob@example.com"))
    }

    @Test
    fun aDamagedRecordReadsAsEmptyAndIsKeptBesideBeforeTheNextSave() {
        val files = MemoryFiles()
        val seal = DeviceSeal(SoftKeys())
        VaultAddressBook(files, seal).save(sample)
        val good = files.read("settings/addressbook")!!
        files.write("settings/addressbook", good.copyOf().also { it[30] = if (it[30] == 'A'.code.toByte()) 'B'.code.toByte() else 'A'.code.toByte() })
        val store = VaultAddressBook(files, seal, clock = { 7L })
        assertTrue(store.load().isEmpty())
        store.save(listOf(sample[0]))
        assertTrue(files.map.keys.contains("settings/addressbook.unreadable-7"))
        assertEquals(1, store.load().size)
    }

    @Test
    fun aKeystoreThatDoesNotAnswerNeverLetsAnEmptyListReplaceTheSavedOne() {
        val files = MemoryFiles()
        val keys = SoftKeys()
        VaultTxNotes(files, DeviceSeal(keys)).save(listOf(BackupTxNote(txA, "coffee")))
        val before = files.read("settings/txnotes")!!
        keys.fault = IllegalStateException("busy")
        val store = VaultTxNotes(files, DeviceSeal(keys))
        assertTrue(store.load().isEmpty())
        assertFailsWith<IllegalStateException> { store.save(emptyList()) }
        assertTrue(before.contentEquals(files.read("settings/txnotes")!!))
    }

    @Test
    fun mergeKeepsWhatIsAlreadyHereAndAddsTheRest() {
        val here = listOf(BackupPayee("paymail", "bob@example.com", "Bob here", null))
        val file = listOf(BackupPayee("paymail", "bob@example.com", "Bob file", null), BackupPayee("address", "bob@example.com", "other kind", null))
        assertEquals(listOf("Bob here", "other kind"), UserListMerge.payees(here, file).map { it.label })
        val notes = UserListMerge.notes(listOf(BackupTxNote(txA, "here")), listOf(BackupTxNote(txA, "file"), BackupTxNote(txB, "new")))
        assertEquals(listOf(txA to "here", txB to "new"), fields(notes))
    }

    @Test
    fun vaultFrozenCoinsAreKeptPerWalletAndFailClosedWhenDamaged() {
        val files = MemoryFiles()
        val seal = DeviceSeal(SoftKeys())
        val store = VaultFrozenCoins(files, seal)
        val coins = listOf(BackupFrozenCoin(txA, 0), BackupFrozenCoin(txB, 2))
        store.save("w1", coins)
        assertEquals(coins.map { it.txid to it.vout }, (store.load("w1") as FrozenCoins.Known).coins.map { it.txid to it.vout })
        assertTrue((store.load("w2") as FrozenCoins.Known).coins.isEmpty(), "another wallet's set is empty, not shared")
        // a damaged record must read as Unreadable (so a spend fails closed), never as an empty Known that would un-freeze a coin
        val good = files.read("frozen/w1/coins")!!
        files.write("frozen/w1/coins", good.copyOf().also { it[30] = if (it[30] == 'A'.code.toByte()) 'B'.code.toByte() else 'A'.code.toByte() })
        assertTrue(VaultFrozenCoins(files, seal).load("w1") is FrozenCoins.Unreadable)
    }

    @Test
    fun frozenMergeIsByOutpointAndKeepsWhatIsAlreadyHere() {
        val here = listOf(BackupFrozenCoin(txA, 0))
        val file = listOf(BackupFrozenCoin(txA, 0), BackupFrozenCoin(txA, 1), BackupFrozenCoin(txB, 0))
        assertEquals(listOf(txA to 0, txA to 1, txB to 0), UserListMerge.frozen(here, file).map { it.txid to it.vout })
    }

    @Test
    fun memoryFrozenStoreRoundTripsPerWallet() {
        val s = MemoryFrozenCoinsStore()
        s.save("w1", listOf(BackupFrozenCoin(txA, 3)))
        assertEquals(listOf(txA to 3), (s.load("w1") as FrozenCoins.Known).coins.map { it.txid to it.vout })
        assertTrue((s.load("w2") as FrozenCoins.Known).coins.isEmpty())
    }

    @Test
    fun theViewModelAddsEditsDeletesAndKeepsNotes() {
        val book = MemoryAddressBookStore()
        val notes = MemoryTxNoteStore()
        val vm = AddressBookViewModel(book, notes)
        val bob = BackupPayee("paymail", "bob@example.com", "Bob", null)
        assertTrue(vm.add(bob))
        assertFalse(vm.add(BackupPayee("paymail", "bob@example.com", "Again", null)))
        val renamed = BackupPayee("paymail", "bob@example.com", "Robert", "note")
        assertTrue(vm.edit(bob, renamed))
        assertEquals(listOf("Robert"), book.load().map { it.label })
        assertTrue(vm.delete(renamed))
        assertFalse(vm.delete(renamed))
        assertTrue(book.load().isEmpty())
        assertNull(vm.note(txA))
        assertTrue(vm.setNote(txA, "coffee"))
        assertEquals("coffee", vm.note(txA))
        assertEquals(listOf(txA to "coffee"), fields(notes.load()))
        assertTrue(vm.setNote(txA, ""))
        assertNull(vm.note(txA))
    }

    @Test
    fun aStoreThatCannotWriteMakesTheCallAnswerFalse() {
        val failing = object : io.github.rexstarbsv.simplysats.core.model.AddressBookStore {
            override fun load(): List<BackupPayee> = emptyList()
            override fun save(list: List<BackupPayee>) = throw IllegalStateException("full")
        }
        val vm = AddressBookViewModel(failing, MemoryTxNoteStore())
        assertFalse(vm.add(sample[0]))
        assertTrue(vm.state.payees.isEmpty())
    }
}
