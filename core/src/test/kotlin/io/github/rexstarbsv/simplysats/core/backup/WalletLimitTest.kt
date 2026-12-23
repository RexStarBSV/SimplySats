// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.backup

import io.github.rexstarbsv.simplysats.core.Keygen
import io.github.rexstarbsv.simplysats.core.NewWords
import io.github.rexstarbsv.simplysats.core.VaultRig
import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.CommitResult
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.vault.Refusal
import io.github.rexstarbsv.simplysats.core.vault.VaultBackup
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import io.github.rexstarbsv.simplysats.core.vault.WalletLimit
import io.github.rexstarbsv.simplysats.core.vm.BackupExportViewModel
import io.github.rexstarbsv.simplysats.core.vm.ExportPhase
import io.github.rexstarbsv.simplysats.core.vm.OpenPhase
import io.github.rexstarbsv.simplysats.core.vm.SetupError
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The most wallets a phone takes: only adding is stopped, on every way in, and a phone over the number keeps working. */
class WalletLimitTest {
    private val pin = "4829150731"
    private val filePassword = "t7#Hq9!vLm2x purple"
    private val rnd = SecureRandom()

    private fun xpub() = Keygen.account(NewWords.generate(12, null), "").xpub()

    private fun fast(plain: ByteArray, pw: ByteArray): ByteArray =
        Age.encryptFixed(plain, pw, 10, Age.Fixed(ByteArray(16).also { rnd.nextBytes(it) }, ByteArray(16).also { rnd.nextBytes(it) }, ByteArray(16).also { rnd.nextBytes(it) }))

    private fun rigWith(n: Int): VaultRig {
        val r = VaultRig(34)
        assertIs<VaultOutcome.Done<Unit>>(r.vault.setLock(LockKind.PIN, pin))
        repeat(n) { assertIs<VaultOutcome.Done<*>>(r.vault.addWatch(r.vault.newId(), xpub(), "W$it")) }
        return r
    }

    @Test
    fun theNumberIsOneConstantTheBackupFileUsesToo() {
        assertEquals(100, WalletLimit.MAX)
        assertEquals(WalletLimit.MAX, BackupFormat.MAX_WALLETS)
    }

    @Test
    fun theHundredthIsAllowedAndEveryWayOfAddingRefusesTheNext() {
        val r = rigWith(99)
        assertEquals(1, r.vault.walletRoom())
        assertIs<VaultOutcome.Done<*>>(r.vault.addWatch(r.vault.newId(), xpub(), "last"))
        assertEquals(0, r.vault.walletRoom())
        val refused = VaultOutcome.Refused(Refusal.WALLET_LIMIT)
        assertEquals(refused, r.vault.addWatch(r.vault.newId(), xpub(), "x"))
        assertEquals(refused, r.vault.addLevelTwo(r.vault.newId(), xpub(), 12, false, "x"))
        assertEquals(refused, r.vault.addWithSeed(r.vault.newId(), NewWords.generate(12, null), "", "x", pin))
        assertEquals(refused, r.vault.addWithSeed(r.vault.newId(), NewWords.generate(12, null), "hidden", "x", pin))
        assertEquals(100, r.vault.list().wallets.size)
    }

    @Test
    fun aWalletThatIsAlreadyHereIsAMatchNotAnAddition() {
        val r = rigWith(0)
        val shared = xpub()
        assertIs<VaultOutcome.Done<*>>(r.vault.addWatch(r.vault.newId(), shared, "a"))
        repeat(99) { assertIs<VaultOutcome.Done<*>>(r.vault.addWatch(r.vault.newId(), xpub(), "W$it")) }
        assertEquals(VaultOutcome.Refused(Refusal.DUPLICATE), r.vault.addWatch(r.vault.newId(), shared, "again"))
    }

    @Test
    fun unreadableWalletsCountAndAPhoneOverTheNumberStaysFullyUsable() {
        val r = rigWith(100)
        // five folders that cannot be read (a damaged record) still take a place
        repeat(5) { r.files.map["wallets/junk$it/wallet.json"] = "not a record".toByteArray() }
        assertEquals(105, r.vault.walletCount())
        assertEquals(0, r.vault.walletRoom())
        assertEquals(VaultOutcome.Refused(Refusal.WALLET_LIMIT), r.vault.addWatch(r.vault.newId(), xpub(), "x"))
        val id = r.vault.list().wallets.first().id
        // opening, renaming, changing the level, listing and deleting are never blocked by the number
        assertEquals(100, r.vault.list().wallets.size)
        assertIs<VaultOutcome.Done<*>>(r.vault.rename(id, "Renamed"))
        assertEquals("Renamed", r.vault.meta(id, fresh = true)?.name)
        assertIs<VaultOutcome.Done<Unit>>(r.vault.erase(id, pin))
        assertEquals(104, r.vault.walletCount())
        assertEquals(99, r.vault.list().wallets.size)
    }

    @Test
    fun aLevelChangeOfAFullPhoneIsNotAnAdd() {
        val r = VaultRig(34)
        assertIs<VaultOutcome.Done<Unit>>(r.vault.setLock(LockKind.PIN, pin))
        val words = NewWords.generate(12, null)
        val id = r.vault.newId()
        assertIs<VaultOutcome.Done<*>>(r.vault.addWithSeed(id, words, "", "main", pin))
        repeat(99) { assertIs<VaultOutcome.Done<*>>(r.vault.addWatch(r.vault.newId(), xpub(), "W$it")) }
        assertEquals(0, r.vault.walletRoom())
        assertIs<VaultOutcome.Done<*>>(r.vault.lowerToLevelTwo(id, words, "", pin))
        assertIs<VaultOutcome.Done<*>>(r.vault.raiseToLevelOne(id, words, "", pin))
        assertEquals(ColdLevel.ONE, r.vault.meta(id, fresh = true)!!.level)
    }

    @Test
    fun twoAddsAtOnceTakeTheLastPlaceOnlyOnce() {
        repeat(5) {
            val r = rigWith(99)
            val go = CountDownLatch(1)
            val results = java.util.Collections.synchronizedList(ArrayList<VaultOutcome<*>>())
            val x = listOf(xpub(), xpub())
            val ts = x.mapIndexed { i, xp -> Thread { go.await(); results += r.vault.addWatch(r.vault.newId(), xp, "c$i") }.also { it.start() } }
            go.countDown(); ts.forEach { it.join() }
            assertEquals(1, results.count { it is VaultOutcome.Done<*> })
            assertEquals(1, results.count { it == VaultOutcome.Refused(Refusal.WALLET_LIMIT) })
            assertEquals(100, r.vault.walletCount())
        }
    }

    @Test
    fun theCommitAnswersWithTheLimit() {
        val r = rigWith(100)
        val phone = Services(r.wallets, r.wallets, r.wallets, r.wallets.addressBook(FakeBackend(r.seals, SampleWordList(), { r.now }, 0, null) { r.wallets.wallets() }), FakeBackend(r.seals, SampleWordList(), { r.now }, 0, null), FakeBackend(r.seals, SampleWordList(), { r.now }, 0, null), r.lock, Bip39WordList(), r.seals) { r.now }
        val w = phone.wallets.addWatch(xpub())!!
        assertEquals(CommitResult.WalletLimit, phone.wallets.commit(w.id, pin))
        assertEquals(0, phone.wallets.walletRoom())
    }

    private class Phone(val rig: VaultRig) {
        val fixtures = FakeBackend(rig.seals, SampleWordList(), { rig.now }, 0, null) { rig.wallets.wallets() }
        val services = Services(rig.wallets, rig.wallets, rig.wallets, rig.wallets.addressBook(fixtures), fixtures, fixtures, rig.lock, Bip39WordList(), rig.seals) { rig.now }
            .also { it.backupVault = VaultBackup(rig.vault, rig.seals) }
    }

    @Test
    fun aFileOfThirtyWithRoomForTenSaysSoBeforeWritingAndTheChosenTenAreRestored() {
        val src = Phone(VaultRig(34)).also { assertEquals(null, it.services.lock.setSecret(LockKind.PIN, pin)) }
        repeat(30) {
            val w = src.services.wallets.addWatch(xpub())!!
            assertTrue(src.services.wallets.commit(w.id, pin) is CommitResult.Saved)
        }
        val ex = BackupExportViewModel(src.services, encrypt = ::fast)
        ex.unlock(pin); ex.setSaveTool(false); ex.continueFromSelect(); ex.submitTyped(filePassword, filePassword)
        assertEquals(ExportPhase.LOCATION, ex.state.phase, "at ${ex.state.phase} ${ex.state.error}")
        ex.locationChosen("com.android.externalstorage.documents")
        val file = ex.fileBytes()!!.copyOf()
        ex.check(file)

        val dst = Phone(rigWith(90).also { })
        val setup = SetupViewModel(dst.services)
        setup.chooseFile(); setup.opener.fileChosen(file); setup.opener.open(filePassword)
        assertEquals(OpenPhase.SHOWN, setup.opener.state.phase)
        assertEquals(30, setup.fileAdditions())
        assertEquals(10, setup.walletRoom())
        setup.restoreChosen()
        assertEquals(SetupError.FILE_TOO_MANY, setup.state.error)
        assertEquals(90, dst.rig.vault.walletCount(), "nothing was written")
        // the person unticks twenty
        setup.opener.state.views.map { it.index }.drop(10).forEach { setup.opener.toggle(it) }
        assertEquals(10, setup.fileAdditions())
        setup.restoreChosen()
        setup.setPassword(pin)
        setup.submitPassword()
        assertEquals(SetupStep.DONE, setup.state.step, setup.state.error.toString())
        assertEquals(100, dst.rig.vault.walletCount())
        assertEquals(10, setup.state.fileSaved)
    }

    private fun fileOf(count: Int): ByteArray {
        val src = Phone(VaultRig(34)).also { assertEquals(null, it.services.lock.setSecret(LockKind.PIN, pin)) }
        repeat(count) {
            val w = src.services.wallets.addWatch(xpub())!!
            assertTrue(src.services.wallets.commit(w.id, pin) is CommitResult.Saved)
        }
        val ex = BackupExportViewModel(src.services, encrypt = ::fast)
        ex.unlock(pin); ex.setSaveTool(false); ex.continueFromSelect(); ex.submitTyped(filePassword, filePassword)
        ex.locationChosen("com.android.externalstorage.documents")
        val file = ex.fileBytes()!!.copyOf()
        ex.check(file)
        return file
    }

    @Test
    fun aLimitHitInTheMiddleOfAFileKeepsWhatWasSavedAndLetsTheFileGo() {
        val file = fileOf(5)
        val dst = Phone(rigWith(95))
        val setup = SetupViewModel(dst.services)
        setup.chooseFile(); setup.opener.fileChosen(file); setup.opener.open(filePassword)
        setup.restoreChosen()
        assertEquals(SetupStep.PASSWORD, setup.state.step)
        // three more arrive while the PIN is typed: only two places are left
        repeat(3) { assertIs<VaultOutcome.Done<*>>(dst.rig.vault.addWatch(dst.rig.vault.newId(), xpub(), "late$it")) }
        setup.setPassword(pin)
        setup.submitPassword()
        assertEquals(null, setup.state.error, "the limit is said once, by the screen it lands on")
        assertEquals(SetupStep.CHOOSE, setup.state.step)
        assertEquals(0, setup.walletRoom())
        assertEquals(2, setup.state.fileSaved)
        assertEquals(100, dst.rig.vault.walletCount())
    }

    @Test
    fun aFileOfWalletsAlreadyHereCanBeOpenedAtTheLimit() {
        val file = fileOf(3)
        val dst = Phone(rigWith(97))
        val setup = SetupViewModel(dst.services)
        setup.chooseFile(); setup.opener.fileChosen(file); setup.opener.open(filePassword)
        // bring the file's three wallets in first (room 3), then the phone is full and the same file still opens
        setup.restoreChosen(); setup.setPassword(pin); setup.submitPassword()
        assertEquals(100, dst.rig.vault.walletCount())
        val again = SetupViewModel(dst.services)
        assertEquals(0, again.walletRoom())
        again.chooseFile(); again.opener.fileChosen(file); again.opener.open(filePassword)
        assertEquals(OpenPhase.SHOWN, again.opener.state.phase)
        assertEquals(0, again.fileAdditions(), "wallets already here are not additions")
    }

    private val txA = "a".repeat(64)

    /** A source phone of [n] watch wallets (their xpubs returned) and a file of them that also carries a book, a note and a frozen coin each. */
    private fun fileWithLists(n: Int): Pair<List<String>, ByteArray> {
        val src = Phone(VaultRig(34)).also { assertEquals(null, it.services.lock.setSecret(LockKind.PIN, pin)) }
        val xpubs = List(n) { xpub() }
        xpubs.forEach {
            val w = src.services.wallets.addWatch(it)!!
            assertTrue(src.services.wallets.commit(w.id, pin) is CommitResult.Saved)
        }
        val book = io.github.rexstarbsv.simplysats.core.model.MemoryAddressBookStore().also { it.save(listOf(BackupPayee("paymail", "bob@example.com", "Bob", "rent"))) }
        val notes = io.github.rexstarbsv.simplysats.core.model.MemoryTxNoteStore().also { it.save(listOf(BackupTxNote(txA, "coffee"))) }
        val frozen = io.github.rexstarbsv.simplysats.core.model.MemoryFrozenCoinsStore().also { f -> src.services.wallets.wallets().forEach { f.save(it.id, listOf(BackupFrozenCoin(txA, 1))) } }
        val ex = BackupExportViewModel(src.services, addressBook = book, txNotes = notes, frozen = frozen, encrypt = ::fast)
        ex.unlock(pin); ex.setSaveTool(false); ex.continueFromSelect(); ex.submitTyped(filePassword, filePassword)
        assertEquals(ExportPhase.LOCATION, ex.state.phase, "at ${ex.state.phase} ${ex.state.error}")
        ex.locationChosen("com.android.externalstorage.documents")
        val file = ex.fileBytes()!!.copyOf()
        ex.check(file)
        return xpubs to file
    }

    private class Stores {
        val book = io.github.rexstarbsv.simplysats.core.model.MemoryAddressBookStore()
        val notes = io.github.rexstarbsv.simplysats.core.model.MemoryTxNoteStore()
        val frozen = io.github.rexstarbsv.simplysats.core.model.MemoryFrozenCoinsStore()
    }

    @Test
    fun aHundredWalletsHereAndAFileOfTheSameHundredRestoredWithNoTickBringsBackTheLists() {
        val (xpubs, file) = fileWithLists(100)
        val dst = Phone(VaultRig(34).also { r ->
            assertIs<VaultOutcome.Done<Unit>>(r.vault.setLock(LockKind.PIN, pin))
            xpubs.forEachIndexed { i, x -> assertIs<VaultOutcome.Done<*>>(r.vault.addWatch(r.vault.newId(), x, "W$i")) }
        })
        dst.rig.wallets.start()
        val st = Stores()
        val setup = SetupViewModel(dst.services, st.book, st.notes, st.frozen)
        assertEquals(0, setup.walletRoom())
        setup.chooseFile(); setup.opener.fileChosen(file); setup.opener.open(filePassword)
        assertEquals(OpenPhase.SHOWN, setup.opener.state.phase)
        assertTrue(setup.opener.state.selected.isEmpty(), "every wallet is here: none is ticked")
        assertTrue(setup.listsOnlyRestore)
        setup.restoreChosen()
        assertEquals(SetupStep.DONE, setup.state.step, setup.state.error.toString())
        assertEquals(100, dst.rig.vault.walletCount())
        assertEquals(1, st.book.load().size)
        assertEquals(1, st.notes.load().size)
        for (w in dst.services.wallets.wallets()) assertEquals(1, (st.frozen.load(w.id) as io.github.rexstarbsv.simplysats.core.model.FrozenCoins.Known).coins.size)
    }

    @Test
    fun aFileThatIsPartlyHereAtTheLimitBringsBackOnlyTheListsWhenNothingIsTicked() {
        val (xpubs, file) = fileWithLists(30)
        val dst = Phone(VaultRig(34).also { r ->
            assertIs<VaultOutcome.Done<Unit>>(r.vault.setLock(LockKind.PIN, pin))
            xpubs.take(10).forEachIndexed { i, x -> assertIs<VaultOutcome.Done<*>>(r.vault.addWatch(r.vault.newId(), x, "W$i")) }
            repeat(90) { assertIs<VaultOutcome.Done<*>>(r.vault.addWatch(r.vault.newId(), xpub(), "O$it")) }
        })
        dst.rig.wallets.start()
        val st = Stores()
        val setup = SetupViewModel(dst.services, st.book, st.notes, st.frozen)
        setup.chooseFile(); setup.opener.fileChosen(file); setup.opener.open(filePassword)
        assertEquals(20, setup.fileAdditions(), "twenty are new and there is no room for any")
        assertFalse(setup.listsOnlyRestore, "while the new ones are ticked the button waits")
        setup.opener.state.views.map { it.index }.forEach { if (it in setup.opener.state.selected) setup.opener.toggle(it) }
        assertTrue(setup.listsOnlyRestore)
        assertTrue(setup.listsOnlyPartly)
        setup.restoreChosen()
        assertEquals(SetupStep.DONE, setup.state.step, setup.state.error.toString())
        assertEquals(100, dst.rig.vault.walletCount(), "no wallet was added")
        assertEquals(1, st.book.load().size)
        assertEquals(1, st.notes.load().size)
    }
}
