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
import io.github.rexstarbsv.simplysats.core.model.MemoryFrozenCoinsStore
import io.github.rexstarbsv.simplysats.core.model.MemoryTxNoteStore
import io.github.rexstarbsv.simplysats.core.model.MemoryAddressBookStore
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Restoring a file of many wallets: the screen shows the work and its progress, the typed PIN is used once, and the end counts what was skipped. */
class FileRestoreProgressTest {
    private val pin = "4829150731"
    private val filePassword = "t7#Hq9!vLm2x purple"
    private val local = "com.android.externalstorage.documents"
    private val rnd = SecureRandom()

    private fun fast(plain: ByteArray, pw: ByteArray): ByteArray =
        Age.encryptFixed(plain, pw, 10, Age.Fixed(ByteArray(16).also { rnd.nextBytes(it) }, ByteArray(16).also { rnd.nextBytes(it) }, ByteArray(16).also { rnd.nextBytes(it) }))

    private class Phone(val rig: VaultRig) {
        val fixtures = FakeBackend(rig.seals, SampleWordList(), { rig.now }, 0, null) { rig.wallets.wallets() }
        val services = Services(
            rig.wallets, rig.wallets, rig.wallets, rig.wallets.addressBook(fixtures), fixtures, fixtures,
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
        val vm = BackupExportViewModel(p.services, encrypt = ::fast)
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

    /** Every state the model went through, in order, from the moment this is called. */
    private class Trace(vm: SetupViewModel) {
        val seen = mutableListOf<io.github.rexstarbsv.simplysats.core.vm.SetupState>()
        init { vm.subscribe { seen += vm.state } }
    }

    private fun twentyWallets(firstRun: Boolean) {
        val file = source()
        val fresh = if (firstRun) Phone(VaultRig(34)) else phone()
        val setup = SetupViewModel(fresh.services)
        setup.openFile(file)
        setup.restoreChosen()
        assertEquals(SetupStep.PASSWORD, setup.state.step)
        assertEquals(20, setup.state.fileTotal)
        assertFalse(setup.state.saving, "before the button is pressed there is a PIN field and no working screen")
        if (firstRun) { setup.setLockKind(LockKind.PIN); setup.setPasswordConfirm(pin) }
        setup.setPassword(pin)
        val trace = Trace(setup)
        setup.submitPassword()
        assertEquals(SetupStep.DONE, setup.state.step, setup.state.error.toString())
        assertEquals(20, fresh.services.wallets.wallets().size)
        assertEquals(20, setup.state.fileSaved)
        assertFalse(setup.state.saving)
        val during = trace.seen.dropLast(1).filter { it.step == SetupStep.PASSWORD }
        assertTrue(during.isNotEmpty())
        assertTrue(during.all { it.saving }, "from the press until the end the screen is the working one, never the empty PIN field")
        val indexes = trace.seen.map { it.fileIndex }
        assertEquals(indexes.sorted(), indexes, "the progress only moves forward")
        assertEquals((1..20).toList(), indexes.distinct().filter { it > 0 })
        assertTrue(trace.seen.any { it.fileIndex == 7 && it.fileName == "T07 Gifts" && it.saving }, "the name of the wallet being saved is in the state")
    }

    @Test
    fun twentyWalletsAreSavedUnderOneWorkingScreenWithProgressAndOneTypedPin() = twentyWallets(firstRun = false)

    @Test
    fun theFirstRunLockStepOfAFileRestoreShowsTheSameWorkingScreen() = twentyWallets(firstRun = true)

    @Test
    fun aWrongPinOnTheFirstWalletSavesNothingAndGoesBackToTheField() {
        val file = source(6)
        val fresh = phone()
        val setup = SetupViewModel(fresh.services)
        setup.openFile(file)
        setup.restoreChosen()
        assertEquals(SetupStep.PASSWORD, setup.state.step)
        setup.setPassword("0000000000"); setup.submitPassword()
        assertEquals(SetupStep.PASSWORD, setup.state.step)
        assertEquals(SetupError.LOCK_WRONG, setup.state.error)
        assertFalse(setup.state.saving)
        assertEquals(0, setup.state.fileSaved)
        setup.setPassword(pin); setup.submitPassword()
        assertEquals(SetupStep.DONE, setup.state.step, setup.state.error.toString())
        assertEquals(6, fresh.services.wallets.wallets().size)
    }

    @Test
    fun walletsAlreadyOnThePhoneAreSkippedCountedAndTheTypedPinIsUsedOnce() {
        val file = source(10)
        val fresh = phone()
        for (i in 0 until 3) fresh.add(i)
        val setup = SetupViewModel(fresh.services)
        setup.openFile(file)
        setup.restoreChosen()
        assertEquals(SetupStep.PASSWORD, setup.state.step)
        setup.setPassword(pin)
        val trace = Trace(setup)
        setup.submitPassword()
        assertEquals(SetupStep.DONE, setup.state.step, setup.state.error.toString())
        assertEquals(10, fresh.services.wallets.wallets().size)
        assertEquals(7, setup.state.fileSaved)
        assertEquals(3, setup.state.fileSkipped)
        assertTrue(trace.seen.none { it.step == SetupStep.PASSWORD && !it.saving }, "the PIN is not asked again")
    }

    /** The person ticked wallets that are already here: each is refused after the lock was checked, so the typed PIN counts as verified. */
    private fun tickedDuplicates(count: Int): Pair<Phone, SetupViewModel> {
        val file = source(count)
        val fresh = phone()
        for (i in 0 until count) fresh.add(i)
        val setup = SetupViewModel(fresh.services)
        setup.openFile(file)
        for (v in setup.opener.state.views) if (v.index !in setup.opener.state.selected) setup.opener.toggle(v.index)
        assertEquals(count, setup.opener.state.selected.size)
        setup.restoreChosen()
        return fresh to setup
    }

    @Test
    fun aFileOfTickedDuplicatesIsSkippedOneByOneAndTheLockIsAskedOnce() {
        val (fresh, setup) = tickedDuplicates(4)
        assertEquals(SetupStep.PASSWORD, setup.state.step)
        setup.setPassword(pin)
        val trace = Trace(setup)
        setup.submitPassword()
        assertEquals(4, setup.state.fileSkipped)
        assertEquals(0, setup.state.fileSaved)
        assertEquals(SetupStep.FILE, setup.state.step)
        assertEquals(SetupError.DUPLICATE, setup.state.error)
        assertEquals(4, fresh.services.wallets.wallets().size)
        assertTrue(trace.seen.none { it.step == SetupStep.PASSWORD && !it.saving }, "the PIN is not asked again after a duplicate")
    }

    @Test
    fun aWrongPinOnADuplicateWatchWalletIsStillRefused() {
        val (_, setup) = tickedDuplicates(3)
        setup.setPassword("0000000000"); setup.submitPassword()
        assertEquals(SetupStep.PASSWORD, setup.state.step)
        assertEquals(SetupError.LOCK_WRONG, setup.state.error)
        assertEquals(0, setup.state.fileSkipped, "a wrong PIN never turns a wallet into a skipped duplicate")
    }

    @Test
    fun aLevelOneDuplicateIsRefusedBeforeTheLockIsCheckedSoItNeverVerifiesAPin() {
        val rig = VaultRig(34)
        assertEquals(null, rig.lock.setSecret(LockKind.PIN, pin))
        val first = rig.wallets.commitRestore(PHRASE_12.split(" "), null, ColdLevel.ONE)
        assertTrue(rig.wallets.commit(first.id, pin) is io.github.rexstarbsv.simplysats.core.data.CommitResult.Saved)
        val again = rig.wallets.commitRestore(PHRASE_12.split(" "), null, ColdLevel.ONE)
        assertEquals(io.github.rexstarbsv.simplysats.core.data.CommitResult.Duplicate, rig.wallets.commit(again.id, "0000000000"), "this is why the model keeps such a PIN as unverified")
    }

    @Test
    fun aRestoreStoppedHalfwayRemembersHowManyWalletsWereSavedAndSaysSoOnce() {
        val file = source(10)
        val fresh = phone()
        val setup = SetupViewModel(fresh.services)
        setup.openFile(file)
        setup.restoreChosen()
        setup.setPassword(pin)
        var stopped = false
        setup.subscribe {
            if (!stopped && setup.state.fileIndex == 4) {
                stopped = true
                setup.abandon(leftScreen = true)
            }
        }
        setup.submitPassword()
        assertTrue(stopped)
        val here = fresh.services.wallets.wallets().size
        val report = setup.interrupted
        assertEquals(10, report?.total)
        assertEquals(3, report?.saved, "three wallets were saved when the fourth was reached")
        assertTrue(here >= 3 && here < 10, "some but not all: $here")
        assertNotNull(setup.interrupted, "it stays until the person closes it")
        setup.clearInterrupted()
        assertNull(setup.interrupted)
    }

    @Test
    fun aRestoreThatEndsNormallyLeavesNoHalfwayNote() {
        val file = source(3)
        val fresh = phone()
        val setup = SetupViewModel(fresh.services)
        setup.openFile(file)
        setup.restoreChosen()
        setup.setPassword(pin); setup.submitPassword()
        assertEquals(SetupStep.DONE, setup.state.step)
        setup.abandon()
        assertNull(setup.interrupted)
    }

    private val txA = "a".repeat(64)
    private val sampleBook = listOf(BackupPayee("paymail", "bob@example.com", "Bob", "rent"))

    /** A file of [n] wallets that also carries an address book, a note and a frozen coin (or nothing of that when [lists] is false). */
    private fun fileWithLists(n: Int, lists: Boolean): ByteArray {
        val src = phone()
        for (i in 0 until n) src.add(i)
        val book = MemoryAddressBookStore().also { if (lists) it.save(sampleBook) }
        val notes = MemoryTxNoteStore().also { if (lists) it.save(listOf(BackupTxNote(txA, "coffee"))) }
        val frozen = MemoryFrozenCoinsStore().also { f -> if (lists) src.services.wallets.wallets().forEach { f.save(it.id, listOf(BackupFrozenCoin(txA, 1))) } }
        val vm = BackupExportViewModel(src.services, addressBook = book, txNotes = notes, frozen = frozen, encrypt = ::fast)
        vm.unlock(pin); vm.setSaveTool(false); vm.continueFromSelect(); vm.submitTyped(filePassword, filePassword)
        vm.locationChosen(local)
        val bytes = vm.fileBytes()!!.copyOf()
        vm.check(bytes)
        return bytes
    }

    private class Stores {
        val book = MemoryAddressBookStore()
        val notes = MemoryTxNoteStore()
        val frozen = MemoryFrozenCoinsStore()
    }

    /** The wallet store of a phone, with the app being left while the [nth] wallet is being committed (as a lock or a home press would do). */
    private class StopDuringCommit(
        private val inner: io.github.rexstarbsv.simplysats.core.data.WalletRepository,
        private val nth: Int,
        var hook: () -> Unit = {},
    ) : io.github.rexstarbsv.simplysats.core.data.WalletRepository by inner {
        private var n = 0
        @Volatile private var inCommit = false
        override fun commit(id: String, secret: String?): io.github.rexstarbsv.simplysats.core.data.CommitResult {
            n++
            inCommit = true
            if (n == nth) hook()
            val r = inner.commit(id, secret)
            inCommit = false
            return r
        }
        /** A record whose commit is running is not discarded (the real repository marks it committing). */
        override fun discardUnpassed() { if (!inCommit) inner.discardUnpassed() }
    }

    private fun stopAtTheLastWallet(n: Int, lists: Boolean): Triple<Phone, SetupViewModel, Stores> {
        val file = fileWithLists(n, lists)
        val fresh = phone()
        val st = Stores()
        val repo = StopDuringCommit(fresh.rig.wallets, n)
        val setup = SetupViewModel(
            Services(repo, fresh.rig.wallets, fresh.rig.wallets, fresh.services.addresses, fresh.fixtures, fresh.fixtures, fresh.rig.lock, Bip39WordList(), fresh.rig.seals) { fresh.rig.now },
            st.book, st.notes, st.frozen,
        )
        repo.hook = { setup.abandon(leftScreen = true) }
        setup.openFile(file)
        setup.restoreChosen()
        setup.setPassword(pin)
        setup.submitPassword()
        return Triple(fresh, setup, st)
    }

    private fun checkListsHereOnce(fresh: Phone, st: Stores) {
        assertEquals(1, st.book.load().size)
        assertEquals(1, st.notes.load().size)
        for (w in fresh.services.wallets.wallets()) assertEquals(1, (st.frozen.load(w.id) as io.github.rexstarbsv.simplysats.core.model.FrozenCoins.Known).coins.size, "frozen coin of ${w.title}")
    }

    @Test
    fun stoppedDuringTheLastWalletOfOneOrThreeTheListsComeWithANoTickSecondRunOnce() {
        for (n in listOf(1, 3)) {
            val (fresh, setup, st) = stopAtTheLastWallet(n, lists = true)
            val note = setup.interrupted
            assertEquals(n, note?.saved, "every wallet is back")
            assertEquals(n, note?.total)
            assertTrue(note?.lists == true, "and the person is told the lists are still to come")
            assertTrue(st.book.load().isEmpty() && st.notes.load().isEmpty(), "nothing of the lists was merged yet")
            setup.clearInterrupted()
            // the second run: every wallet is already here, nothing is ticked, Restore still works
            val file = fileWithLists(n, lists = true)
            setup.openFile(file)
            assertTrue(setup.opener.state.selected.isEmpty())
            assertTrue(setup.listsOnlyRestore)
            setup.restoreChosen()
            assertEquals(SetupStep.DONE, setup.state.step)
            checkListsHereOnce(fresh, st)
            // a third run merges nothing twice
            setup.abandon()
            setup.openFile(file)
            assertTrue(setup.listsOnlyRestore)
            setup.restoreChosen()
            checkListsHereOnce(fresh, st)
        }
    }

    @Test
    fun aFileWithoutListsSaysNothingWhenAllWalletsAreBackAndOffersNoNoTickRestore() {
        val (fresh, setup, _) = stopAtTheLastWallet(2, lists = false)
        assertNull(setup.interrupted, "all wallets are back and there is nothing more to bring")
        val file = fileWithLists(2, lists = false)
        setup.openFile(file)
        assertFalse(setup.listsOnlyRestore)
        assertTrue(fresh.services.wallets.wallets().size >= 2)
    }

    @Test
    fun aCancelAtThePinPageLeavesNoNote() {
        val file = source(3)
        val fresh = phone()
        val setup = SetupViewModel(fresh.services)
        setup.openFile(file)
        setup.restoreChosen()
        assertEquals(SetupStep.PASSWORD, setup.state.step)
        setup.abandon()
        assertNull(setup.interrupted)
    }
}
