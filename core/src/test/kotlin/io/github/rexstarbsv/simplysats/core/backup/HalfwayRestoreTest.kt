// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.backup

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.Keygen
import io.github.rexstarbsv.simplysats.core.NewWords
import io.github.rexstarbsv.simplysats.core.PHRASE_12
import io.github.rexstarbsv.simplysats.core.PHRASE_12_B
import io.github.rexstarbsv.simplysats.core.PHRASE_24
import io.github.rexstarbsv.simplysats.core.VaultRig
import io.github.rexstarbsv.simplysats.core.WatchOnly
import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.vault.VaultBackup
import io.github.rexstarbsv.simplysats.core.vm.BackupExportViewModel
import io.github.rexstarbsv.simplysats.core.vm.ChangeLevelViewModel
import io.github.rexstarbsv.simplysats.core.vm.ExportPhase
import io.github.rexstarbsv.simplysats.core.vm.LevelStep
import io.github.rexstarbsv.simplysats.core.vm.LevelTarget
import io.github.rexstarbsv.simplysats.core.vm.OpenPhase
import io.github.rexstarbsv.simplysats.core.vm.SendViewModel
import io.github.rexstarbsv.simplysats.core.vm.SettingsViewModel
import io.github.rexstarbsv.simplysats.core.vm.SetupError
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import java.security.SecureRandom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import io.github.rexstarbsv.simplysats.core.data.CommitResult
import io.github.rexstarbsv.simplysats.core.data.WalletRepository
import io.github.rexstarbsv.simplysats.core.model.MemoryAddressBookStore
import io.github.rexstarbsv.simplysats.core.model.MemoryFrozenCoinsStore
import io.github.rexstarbsv.simplysats.core.model.MemoryTxNoteStore

/** A file restore stopped halfway: the notice, the lists-only second run, and what clears or keeps the note. */
class HalfwayRestoreTest {
    private val pin = "4829150731"
    private val filePassword = "t7#Hq9!vLm2x purple"
    private val local = "com.android.externalstorage.documents"
    private val rnd = SecureRandom()

    private fun fast(plain: ByteArray, pw: ByteArray): ByteArray =
        Age.encryptFixed(plain, pw, 10, Age.Fixed(ByteArray(16).also { rnd.nextBytes(it) }, ByteArray(16).also { rnd.nextBytes(it) }, ByteArray(16).also { rnd.nextBytes(it) }))

    private class Hooked(val inner: WalletRepository) : WalletRepository by inner {
        var after: (() -> Unit)? = null
        override fun commit(id: String, secret: String?): CommitResult = inner.commit(id, secret).also { after?.invoke() }
    }

    private class Phone(val rig: VaultRig) {
        val hooked = Hooked(rig.wallets)
        val book = MemoryAddressBookStore(); val notes = MemoryTxNoteStore(); val frozen = MemoryFrozenCoinsStore()
        val fixtures = FakeBackend(rig.seals, SampleWordList(), { rig.now }, 0, null) { rig.wallets.wallets() }
        val services = Services(
            hooked, rig.wallets, rig.wallets, rig.wallets.addressBook(fixtures), fixtures, fixtures,
            rig.lock, Bip39WordList(), rig.seals,
        ) { rig.now }.also { it.backupVault = VaultBackup(rig.vault, rig.seals) }
    }

    private fun phone() = Phone(VaultRig(34)).also { assertEquals(null, it.services.lock.setSecret(LockKind.PIN, pin)) }

    private val phrases = (0 until 20).map { NewWords.generate(12, null) }

    private fun Phone.add(i: Int) {
        val name = "T%02d Gifts".format(i + 1)
        val id = if (i % 2 == 0) {
            services.wallets.addWatch(Keygen.account(phrases[i], "").xpub())!!.id
        } else {
            services.wallets.commitRestore(phrases[i].split(" "), null, ColdLevel.TWO).id
        }
        assertTrue(services.wallets.commit(id, pin) is io.github.rexstarbsv.simplysats.core.data.CommitResult.Saved)
        services.wallets.rename(id, name)
    }

    private fun export(p: Phone): ByteArray {
        val vm = BackupExportViewModel(p.services, addressBook = p.book, txNotes = p.notes, frozen = p.frozen, encrypt = ::fast)
        vm.unlock(pin); vm.setSaveTool(false); vm.continueFromSelect(); vm.submitTyped(filePassword, filePassword)
        assertEquals(ExportPhase.LOCATION, vm.state.phase, "at ${vm.state.phase} ${vm.state.error}")
        vm.locationChosen(local)
        val bytes = vm.fileBytes()!!.copyOf()
        vm.check(bytes)
        assertEquals(ExportPhase.DONE, vm.state.phase)
        return bytes
    }

    private fun source(count: Int = 20): ByteArray {
        val src = phone()
        for (i in 0 until count) src.add(i)
        return export(src)
    }

    private fun SetupViewModel.openFile(file: ByteArray) {
        chooseFile()
        opener.fileChosen(file)
        opener.open(filePassword)
        assertEquals(OpenPhase.SHOWN, opener.state.phase, opener.state.error.toString())
    }


    private fun rich(count: Int): ByteArray {
        val src = phone()
        for (i in 0 until count) src.add(i)
        src.book.value = listOf(BackupPayee("address", "1BoatSLRHtKNngkdXEeobR76b53LETtpyT", "Boat", null))
        src.notes.value = listOf(BackupTxNote("a".repeat(64), "rent"))
        src.frozen.save(src.services.wallets.wallets().first().id, listOf(BackupFrozenCoin("b".repeat(64), 1)))
        return export(src)
    }
    private fun model(p: Phone) = SetupViewModel(p.services, p.book, p.notes, p.frozen)
    private fun Phone.lists() = "book=${book.value.size} notes=${notes.value.size} walletsWithFrozen=${frozen.byWallet.count { it.value.isNotEmpty() }}/${services.wallets.wallets().size}"

    private fun stopAt(p: Phone, setup: SetupViewModel, nth: Int) {
        var n = 0
        p.hooked.after = { if (++n == nth) { setup.wipe(); setup.abandon(leftScreen = true) } }
        setup.setPassword(pin); setup.submitPassword()
        p.hooked.after = null
    }


    private fun three(p: Phone, wallets: Int) {
        assertEquals(1, p.book.value.size); assertEquals(1, p.notes.value.size)
        assertEquals(wallets, p.services.wallets.wallets().size)
        for (w in p.services.wallets.wallets()) assertEquals(1, p.frozen.byWallet[w.id].orEmpty().size)
    }

    @Test
    fun lastWalletThenListsOnlyTwice() {
        for (n in listOf(1, 3)) {
            val file = rich(n); val p = phone(); val a = model(p)
            a.openFile(file); a.restoreChosen(); stopAt(p, a, n)
            assertEquals(n, a.interrupted?.saved); assertEquals(n, a.interrupted?.total)
            assertEquals(0, p.book.value.size)
            for (k in 1..2) {
                a.openFile(file); assertTrue(a.listsOnlyRestore); a.restoreChosen()
                assertEquals(SetupStep.DONE, a.state.step); three(p, n); a.abandon()
            }
        }
    }

    @Test
    fun theNoteIsGoneAfterTheListsCameWithoutClosingIt() {
        val file = rich(2); val p = phone(); val a = model(p)
        a.openFile(file); a.restoreChosen(); stopAt(p, a, 2)
        a.openFile(file); a.restoreChosen()
        three(p, 2)
        a.abandon()
        assertNull(a.interrupted, "the lists are here, but the note still says to open the file again")
    }

    @Test
    fun oneTickedOfAllHereRestoresLikeBefore() {
        val file = rich(3); val p = phone(); val a = model(p)
        a.openFile(file); a.restoreChosen(); stopAt(p, a, 3); a.clearInterrupted()
        a.openFile(file); a.opener.toggle(0)
        assertFalse(a.listsOnlyRestore)
        a.restoreChosen()
        if (a.state.step == SetupStep.PASSWORD) { a.setPassword(pin); a.submitPassword() }
        assertEquals(SetupStep.DONE, a.state.step); three(p, 3); assertNull(a.interrupted)
    }

    @Test
    fun everythingUntickedWithNewWalletsRestoresNothingAndKeepsTheNote() {
        val file = rich(3); val p = phone(); val a = model(p)
        a.openFile(file); a.restoreChosen(); stopAt(p, a, 2)
        assertEquals(2, a.interrupted?.saved)
        a.openFile(file)
        for (i in a.opener.state.selected.toList()) a.opener.toggle(i)
        assertTrue(a.opener.state.selected.isEmpty()); assertFalse(a.listsOnlyRestore)
        a.restoreChosen()
        assertEquals(SetupStep.FILE, a.state.step); assertEquals(0, p.book.value.size)
        assertEquals(2, a.interrupted?.saved, "nothing was restored, so the note stays")
    }

    @Test
    fun aCancelMakesNoNoteAndANewRestoreClearsAnOldOne() {
        val file = rich(3); val p = phone(); val a = model(p)
        a.openFile(file); a.restoreChosen(); a.abandon()
        assertNull(a.interrupted)
        a.openFile(file); a.restoreChosen(); stopAt(p, a, 1)
        assertEquals(1, a.interrupted?.saved)
        a.openFile(file); a.restoreChosen()
        assertNull(a.interrupted)
        a.setPassword(pin); a.submitPassword()
        assertEquals(SetupStep.DONE, a.state.step); three(p, 3); assertNull(a.interrupted)
    }

    @Test
    fun theListsOnlyRestoreRunsAsSavingWorkAndEveryWriteIsInsideIt() {
        val file = rich(3); val p = phone(); val a = model(p)
        a.openFile(file); a.restoreChosen(); stopAt(p, a, 3)
        // every read and write of the lists happens while the state says saving, so the screen shows the working state and the button is off
        val seen = mutableListOf<Boolean>()
        val ref = arrayOfNulls<SetupViewModel>(1)
        val book = object : io.github.rexstarbsv.simplysats.core.model.AddressBookStore {
            override fun load() = p.book.load().also { seen += ref[0]!!.state.saving }
            override fun save(list: List<BackupPayee>) { seen += ref[0]!!.state.saving; p.book.save(list) }
        }
        val b = SetupViewModel(p.services, book, p.notes, p.frozen)
        ref[0] = b
        b.openFile(file)
        assertTrue(b.listsOnlyRestore)
        b.restoreChosen()
        assertTrue(seen.isNotEmpty(), "the address book was read and written")
        assertTrue(seen.all { it }, "inside the saving state: $seen")
        assertEquals(SetupStep.DONE, b.state.step)
        assertFalse(b.state.saving, "the working state ends with the work")
        three(p, 3)
    }
}
