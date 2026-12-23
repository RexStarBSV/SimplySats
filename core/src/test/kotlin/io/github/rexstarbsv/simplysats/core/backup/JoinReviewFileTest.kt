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
import io.github.rexstarbsv.simplysats.core.vm.leavesSetup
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

/** What a file restore keeps when the lists could not be saved, and what Done does when several notes pile up. */
class JoinReviewFileTest {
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




    private class FailingFrozen(val inner: io.github.rexstarbsv.simplysats.core.model.FrozenCoinsStore) : io.github.rexstarbsv.simplysats.core.model.FrozenCoinsStore by inner {
        var broken = true
        override fun save(walletId: String, coins: List<BackupFrozenCoin>) { if (broken) throw IllegalStateException("no"); inner.save(walletId, coins) }
    }

    @Test
    fun a_listsOnlyThatFailedKeepsTheHalfwayNote() {
        val file = rich(3); val p = phone()
        val fz = FailingFrozen(p.frozen)
        val a = SetupViewModel(p.services, p.book, p.notes, fz)
        a.openFile(file); a.restoreChosen(); stopAt(p, a, 3)
        assertEquals(3, a.interrupted?.saved)
        a.openFile(file); a.restoreChosen()
        assertEquals(SetupStep.DONE, a.state.step); assertTrue(a.state.listsNotSaved)
        assertTrue(a.interrupted != null, "the lists were not saved, so the halfway note stays")
    }

    @Test
    fun b_skippedFailedAndListsTogetherThenDone() {
        val src = phone(); for (i in 0 until 3) src.add(i)
        val file = rich(3); val p = phone()
        val fz = FailingFrozen(p.frozen)
        val bad = object : WalletRepository by p.services.wallets {
            var n = 0
            override fun addWatch(xpub: String) = if (++n == 1) null else p.services.wallets.addWatch(xpub)
        }
        val s2 = Services(bad, p.rig.wallets, p.rig.wallets, p.services.addresses, p.fixtures, p.fixtures, p.rig.lock, Bip39WordList(), p.rig.seals) { p.rig.now }
        val a = SetupViewModel(s2, p.book, p.notes, fz)
        a.openFile(file); a.restoreChosen(); a.setPassword(pin); a.submitPassword()
        assertEquals(SetupStep.DONE, a.state.step)
        assertEquals(1, a.state.fileFailed); assertTrue(a.state.listsNotSaved)
        a.noShapeNoted()
        assertEquals(0, a.state.fileFailed, "Done clears the failed count, so the screen can close")
    }
}

class SetupLeavesTest {
    @Test
    fun setupDoesNotCloseByItselfWhileListsAreNotSavedSkippedOrFailed() {
        val done = io.github.rexstarbsv.simplysats.core.vm.SetupState(step = SetupStep.DONE)
        assertTrue(done.leavesSetup)
        assertFalse(done.copy(listsNotSaved = true).leavesSetup)
        assertFalse(done.copy(fileSkipped = 1).leavesSetup)
        assertFalse(done.copy(fileFailed = 1).leavesSetup)
        assertFalse(done.copy(fileNoWordShape = listOf("x")).leavesSetup)
        assertFalse(done.copy(step = SetupStep.FILE).leavesSetup)
    }
}
