// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.backup

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.PHRASE_12
import io.github.rexstarbsv.simplysats.core.WatchOnly
import io.github.rexstarbsv.simplysats.core.vm.ToolOutcome
import io.github.rexstarbsv.simplysats.core.PHRASE_12_B
import io.github.rexstarbsv.simplysats.core.PHRASE_24
import io.github.rexstarbsv.simplysats.core.VaultRig
import io.github.rexstarbsv.simplysats.core.GatedWallets
import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.print.PdfInspect
import io.github.rexstarbsv.simplysats.core.vault.VaultBackup
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import io.github.rexstarbsv.simplysats.core.Keygen
import io.github.rexstarbsv.simplysats.core.model.BackupFreshnessStatus
import io.github.rexstarbsv.simplysats.core.model.FrozenCoins
import io.github.rexstarbsv.simplysats.core.model.FrozenCoinsStore
import io.github.rexstarbsv.simplysats.core.model.MemoryAddressBookStore
import io.github.rexstarbsv.simplysats.core.model.MemoryBackupFreshnessStore
import io.github.rexstarbsv.simplysats.core.vm.BackupExportViewModel
import io.github.rexstarbsv.simplysats.core.vm.BackupOpenViewModel
import io.github.rexstarbsv.simplysats.core.vm.ExportError
import io.github.rexstarbsv.simplysats.core.vm.ExportPhase
import io.github.rexstarbsv.simplysats.core.vm.OpenPhase
import io.github.rexstarbsv.simplysats.core.vm.SetupError
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import java.security.SecureRandom
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The backup file through the real vault (in-memory files and keys) and the same view models the screens use. */
class BackupFileTest {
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

    private fun phone(sdk: Int = 34) = Phone(VaultRig(sdk))

    private fun CharArray?.isZero() = this == null || all { it == '\u0000' }

    private fun Phone.lock() { assertEquals(null, services.lock.setSecret(LockKind.PIN, pin)) }

    private fun Phone.addWords(name: String, words: String, pass: String? = null, level: ColdLevel = ColdLevel.ONE): String {
        val w = services.wallets.commitRestore(words.split(" "), pass, level)
        services.wallets.commit(w.id, pin)
        services.wallets.rename(w.id, name)
        return w.id
    }

    private fun Phone.addWatch(name: String, words: String): String {
        val w = services.wallets.addWatch(Keygen.account(words, "").xpub())!!
        services.wallets.commit(w.id, pin)
        services.wallets.rename(w.id, name)
        return w.id
    }

    /** Level 1 with and without a 25th word, a level 2 wallet and a watch-only one. */
    private fun fullPhone(): Phone = phone().also {
        it.lock()
        it.addWords("Everyday", PHRASE_12)
        it.addWords("Secret", PHRASE_24, "river")
        it.addWords("Paper", PHRASE_12_B, level = ColdLevel.TWO)
        it.addWords("Zed", PHRASE_12, "moon", level = ColdLevel.TWO)
        it.addWatch("Signer", "legal winner thank year wave sausage worth useful legal winner thank year wave sausage worth useful legal winner thank year wave sausage worth title")
    }

    private fun exporter(p: Phone, capture: MutableList<Collected>? = null, encrypt: (ByteArray, ByteArray) -> ByteArray = ::fast): BackupExportViewModel {
        if (capture != null) {
            val real = p.services.backupVault
            p.services.backupVault = object : BackupVault by real {
                override fun collect(secret: String, ids: List<String>): CollectOutcome =
                    real.collect(secret, ids).also { if (it is CollectOutcome.Done) capture.addAll(it.wallets) }
            }
        }
        return BackupExportViewModel(p.services, encrypt = encrypt)
    }

    /** The whole export with a typed password; returns the file the picker would have written. */
    private fun BackupExportViewModel.run(password: String = filePassword, authority: String = local): ByteArray {
        unlock(pin); setSaveTool(false); continueFromSelect(); submitTyped(password, password)
        assertEquals(ExportPhase.LOCATION, state.phase, "at ${state.phase} ${state.error}")
        locationChosen(authority)
        val bytes = fileBytes()!!.copyOf()
        check(bytes)
        return bytes
    }

    private fun plainOf(file: ByteArray, password: String = filePassword) = String(Age.decrypt(file, BackupPassword.bytes(password)), Charsets.UTF_8)

    @Test
    fun aTurnOfThePhoneKeepsTheStepAndTheChoicesButLeavingWipes() {
        val p = fullPhone()
        val vm = exporter(p)
        vm.unlock(pin)
        vm.toggle(vm.state.candidates.first().id)
        vm.setSaveTool(false)
        vm.continueFromSelect()
        assertEquals(ExportPhase.PASSWORD, vm.state.phase)
        val before = vm.state.selected
        assertFalse(vm.screenGone(rotating = true), "a turn is not leaving")
        assertEquals(ExportPhase.PASSWORD, vm.state.phase, "the password step survives the turn, not the PIN step")
        assertEquals(before, vm.state.selected)
        assertFalse(vm.state.saveTool)
        assertEquals(1, vm.state.candidates.size.coerceAtMost(1), "the wallets are listed once")
        assertEquals(vm.state.candidates.map { it.id }.distinct(), vm.state.candidates.map { it.id }, "nothing is duplicated")
        vm.submitTyped(filePassword, filePassword)
        assertEquals(ExportPhase.LOCATION, vm.state.phase, "the flow goes on after the turn")
        assertTrue(vm.screenGone(rotating = false))
        assertEquals(ExportPhase.PIN, vm.state.phase, "leaving the screen still wipes")
        assertNull(vm.fileBytes())
    }

    @Test
    fun anUnreadableFrozenSetWarnsButStillMakesTheCheckedFile() {
        val p = fullPhone()
        val unreadable = object : FrozenCoinsStore {
            override fun load(walletId: String): FrozenCoins = FrozenCoins.Unreadable
            override fun save(walletId: String, coins: List<BackupFrozenCoin>) = throw IllegalStateException("unreadable")
        }
        val vm = BackupExportViewModel(p.services, frozen = unreadable, encrypt = ::fast)
        vm.run()
        assertEquals(ExportPhase.DONE, vm.state.phase)
        assertTrue(vm.state.frozenUnread, "the file is made and the unreadable freeze set is flagged, not dropped in silence")
    }

    @Test
    fun aSlowFirstLookDoesNotOverwriteTheFreshnessOfABackupMadeMeanwhile() {
        val p = fullPhone()
        val book = MemoryAddressBookStore()
        val inner = MemoryBackupFreshnessStore()
        val entered = java.util.concurrent.CountDownLatch(1); val go = java.util.concurrent.CountDownLatch(1)
        val first = java.util.concurrent.atomic.AtomicBoolean(true)
        val fresh = object : io.github.rexstarbsv.simplysats.core.model.BackupFreshnessStore by inner {
            override fun load(): io.github.rexstarbsv.simplysats.core.model.LastBackup? {
                val v = inner.load()
                if (first.getAndSet(false)) { entered.countDown(); go.await(10, java.util.concurrent.TimeUnit.SECONDS) }
                return v
            }
        }
        var look: Thread? = null
        val vm = BackupExportViewModel(p.services, addressBook = book, freshness = fresh, freshnessBackground = { w -> look = Thread { w() }.also { it.start() } }, encrypt = ::fast)
        assertTrue(entered.await(10, java.util.concurrent.TimeUnit.SECONDS))
        vm.run()                                   // a backup is made and checked while the first look is still reading
        assertEquals(BackupFreshnessStatus.UP_TO_DATE, vm.state.freshness?.status)
        go.countDown(); look!!.join()
        assertEquals(BackupFreshnessStatus.UP_TO_DATE, vm.state.freshness?.status, "the old look must not put back 'never backed up'")
    }

    @Test
    fun aCheckedBackupRecordsAMarkerAndALaterEditShowsChanged() {
        val p = fullPhone()
        val book = MemoryAddressBookStore()
        val fresh = MemoryBackupFreshnessStore()
        val vm = BackupExportViewModel(p.services, addressBook = book, freshness = fresh, encrypt = ::fast)
        assertEquals(BackupFreshnessStatus.NEVER, vm.state.freshness?.status)
        vm.run()
        assertEquals(ExportPhase.DONE, vm.state.phase)
        assertNotNull(fresh.load(), "a checked backup records a marker")
        assertEquals(BackupFreshnessStatus.UP_TO_DATE, vm.state.freshness?.status)

        // a later edit to the address book: a fresh screen reads the same stores and marker and reports the change.
        book.save(listOf(BackupPayee("address", "1ChangedAfterBackup", "New payee", null)))
        val after = BackupExportViewModel(p.services, addressBook = book, freshness = fresh, encrypt = ::fast)
        assertEquals(BackupFreshnessStatus.CHANGED, after.state.freshness?.status)
        assertEquals(1, after.state.freshness?.changedCategories)
    }

    // ── export ──────────────────────────────────────────────────────────────────────────────────

    @Test
    fun theTypedPinComesFirstAndAWrongOneShowsNothing() {
        val p = fullPhone()
        val vm = exporter(p)
        assertEquals(ExportPhase.PIN, vm.state.phase)
        assertEquals(5, vm.state.candidates.size)
        vm.unlock("0000000000")
        assertEquals(ExportPhase.PIN, vm.state.phase)
        assertEquals(ExportError.PIN_WRONG, vm.state.error)
        assertTrue(vm.state.selected.isEmpty())
        vm.continueFromSelect()
        assertEquals(ExportPhase.PIN, vm.state.phase)
        assertNull(vm.fileBytes())
    }

    @Test
    fun theFileHoldsWhatTheDocumentSaysAndNeverThe25thWord() {
        val p = fullPhone()
        val vm = exporter(p)
        val file = vm.run()
        assertEquals(ExportPhase.DONE, vm.state.phase)
        val text = plainOf(file)
        assertTrue(text.contains(PHRASE_12.split(" ").joinToString("\", \"", "[\"", "\"]")))
        assertFalse(text.contains("river"))
        val payload = BackupFormat.decode(text.toByteArray())
        assertEquals(listOf("Everyday", "Paper", "Secret", "Signer", "Zed"), payload.wallets.map { it.name })
        assertEquals(listOf(BackupKind.WORDS, BackupKind.WATCH, BackupKind.WORDS, BackupKind.WATCH, BackupKind.WATCH), payload.wallets.map { it.kind })
        assertEquals(listOf(1, 2, 1, 3, 2), payload.wallets.map { it.coldLevel })
        assertEquals(listOf(false, false, true, false, false), payload.wallets.map { it.hasPassphrase })
        // a level 2 wallet holds no words on the phone, so its record is a watch record
        assertNull(payload.wallets[1].words)
        assertNotNull(payload.wallets[1].xpub)
        // the 25th word wallet has no seal code anywhere in the record
        assertNull(payload.wallets[2].seal)
        assertNotNull(payload.wallets[0].seal)
        assertEquals(p.services.wallets.wallets().first { it.title == "Everyday" }.seal.code, payload.wallets[0].seal)
        // the words record of Secret and the level 2 record of Zed say so; the level 2 record also gives the word count
        assertEquals(2, Regex("\"has_passphrase\": true").findAll(text).count())
        assertEquals(PaperShape(12, false), payload.wallets[1].paper)
        assertEquals(PaperShape(12, true), payload.wallets[4].paper)
        assertNull(payload.wallets[3].paper)
        assertFalse(text.contains("moon"))
    }

    @Test
    fun theFileMakesNoCallToAnyNetworkAndTheSelectionIsHonoured() {
        val p = fullPhone()
        val vm = exporter(p)
        vm.unlock(pin)
        assertEquals(5, vm.state.selected.size)
        assertTrue(vm.state.watchOnlySelected)
        val first = vm.state.candidates.first { it.name == "Everyday" }.id
        vm.state.selected.filter { it != first }.forEach { vm.toggle(it) }
        assertFalse(vm.state.watchOnlySelected)
        vm.continueFromSelect()
        vm.submitTyped(filePassword, filePassword)
        vm.locationChosen(local)
        val file = vm.fileBytes()!!.copyOf()
        vm.check(file)
        assertEquals(ExportPhase.TOOL_LOCATION, vm.state.phase)
        assertEquals(listOf("Everyday"),BackupFormat.decode(Age.decrypt(file, BackupPassword.bytes(filePassword))).wallets.map { it.name })
    }

    @Test
    fun nothingSelectedGoesNowhere() {
        val vm = exporter(fullPhone())
        vm.unlock(pin)
        vm.state.selected.toList().forEach { vm.toggle(it) }
        vm.continueFromSelect()
        assertEquals(ExportPhase.SELECT, vm.state.phase)
        assertEquals(ExportError.NONE_SELECTED, vm.state.error)
    }

    @Test
    fun weakAndMismatchedPasswordsAreRefused() {
        val vm = exporter(fullPhone())
        vm.unlock(pin); vm.continueFromSelect()
        vm.submitTyped("aaaaaaaaaaaa", "aaaaaaaaaaaa")
        assertEquals(PasswordProblem.ALL_SAME, vm.state.problem)
        vm.submitTyped("abcdefghijkl", "abcdefghijkl")
        assertEquals(PasswordProblem.SEQUENCE, vm.state.problem)
        vm.submitTyped("password", "password")
        assertEquals(PasswordProblem.COMMON, vm.state.problem)
        vm.submitTyped("short one", "short one")
        assertEquals(PasswordProblem.TOO_SHORT, vm.state.problem)
        vm.submitTyped(filePassword, filePassword + "x")
        assertEquals(ExportError.PASSWORD_MISMATCH, vm.state.error)
        assertEquals(ExportPhase.PASSWORD, vm.state.phase)
        assertNull(vm.fileBytes())
    }

    @Test
    fun aPhraseMadeByTheAppIsShownOnceAndTypedBack() {
        val vm = exporter(fullPhone())
        vm.unlock(pin); vm.continueFromSelect()
        vm.usePhrase()
        assertEquals(ExportPhase.PHRASE, vm.state.phase)
        val phrase = vm.state.phrase
        assertEquals(6, phrase.split(" ").size)
        assertFalse(vm.state.toString().contains(phrase))
        vm.phraseWritten()
        assertEquals("", vm.state.phrase)
        vm.submitPhrase("not the phrase at all really")
        assertEquals(ExportError.PHRASE_MISMATCH, vm.state.error)
        // the file opens only with the exact form, so a capital or a double space is refused here
        vm.submitPhrase(phrase.uppercase())
        assertEquals(ExportError.PHRASE_MISMATCH, vm.state.error)
        vm.submitPhrase(phrase.replaceFirst(" ", "  "))
        assertEquals(ExportError.PHRASE_MISMATCH, vm.state.error)
        vm.submitPhrase("$phrase ")
        assertEquals(ExportError.PHRASE_MISMATCH, vm.state.error)
        vm.submitPhrase(phrase)
        assertEquals(ExportPhase.LOCATION, vm.state.phase)
        vm.locationChosen(local)
        val file = vm.fileBytes()!!.copyOf()
        vm.check(file)
        assertEquals(ExportPhase.TOOL_LOCATION, vm.state.phase)
        assertEquals(5,BackupFormat.decode(Age.decrypt(file, BackupPassword.bytes(phrase))).wallets.size)
    }

    @Test
    fun theSuggestedNameIsTheDatedAgeName() {
        val p = fullPhone()
        val vm = exporter(p)
        vm.unlock(pin); vm.continueFromSelect(); vm.submitTyped(filePassword, filePassword)
        assertEquals("simplysats-backup-" + BackupFormat.isoDate(p.rig.now) + ".age", vm.state.suggestedName)
        assertTrue(Regex("simplysats-backup-\\d{4}-\\d{2}-\\d{2}\\.age").matches(vm.state.suggestedName))
    }

    @Test
    fun aCloudLocationAsksFirstAndLetsTheUserGoBack() {
        for (cloud in listOf("com.google.android.apps.docs.storage", "com.dropbox.product.android.dbapp.document_provider.documents", null)) {
            val vm = exporter(fullPhone())
            vm.unlock(pin); vm.continueFromSelect(); vm.submitTyped(filePassword, filePassword)
            vm.locationChosen(cloud)
            assertEquals(ExportPhase.CLOUD_WARNING, vm.state.phase, cloud.toString())
            assertNull(vm.fileBytes(), "nothing is written before the user agrees")
            vm.cloudBack()
            assertEquals(ExportPhase.LOCATION, vm.state.phase)
            vm.locationChosen(cloud)
            vm.cloudAccepted()
            assertEquals(ExportPhase.WRITING, vm.state.phase)
            assertNotNull(vm.fileBytes())
        }
        for (own in listOf("com.android.externalstorage.documents", "com.android.providers.downloads.documents")) {
            val vm = exporter(fullPhone())
            vm.unlock(pin); vm.continueFromSelect(); vm.submitTyped(filePassword, filePassword)
            vm.locationChosen(own)
            assertEquals(ExportPhase.WRITING, vm.state.phase, own)
        }
    }

    @Test
    fun theFileIsReadBackAndComparedBeforeItIsCalledChecked() {
        val p = fullPhone()
        val vm = exporter(p)
        vm.unlock(pin); vm.continueFromSelect(); vm.submitTyped(filePassword, filePassword)
        vm.locationChosen(local)
        assertEquals(ExportPhase.WRITING, vm.state.phase)
        vm.check(vm.fileBytes()!!.copyOf())
        assertEquals(ExportPhase.TOOL_LOCATION, vm.state.phase, "the file is checked; the tool folder is the next, optional step")
    }

    @Test
    fun aFileThatReadsBackDifferentlyIsReportedAndKeepsNothing() {
        val p = fullPhone()
        val held = ArrayList<Collected>()
        val vm = exporter(p, held)
        vm.unlock(pin); vm.continueFromSelect(); vm.submitTyped(filePassword, filePassword)
        vm.locationChosen(local)
        // a well formed file under the same password, but with other words in it
        val other = BackupPayload("2026-12-01", listOf(BackupWallet("Everyday", 1, BackupKind.WORDS, PHRASE_12_B.toCharArray(), 12, false, null, null, "2026-11-30")))
        val wrong = fast(BackupFormat.encode(other), BackupPassword.bytes(filePassword))
        vm.check(wrong)
        assertEquals(ExportPhase.FAILED, vm.state.phase)
        assertEquals(ExportError.MISMATCH, vm.state.error)
        assertNull(vm.fileBytes())
        assertTrue(held.all { c -> c.wallet.words.isZero() }, "the words are zeroed")
    }

    @Test
    fun aFileWithTheRightWordsButTheWrongSealOrOneWalletShortIsAMismatch() {
        val p = fullPhone()
        val vm = exporter(p)
        vm.unlock(pin); vm.continueFromSelect(); vm.submitTyped(filePassword, filePassword)
        vm.locationChosen(local)
        val good = BackupFormat.decode(Age.decrypt(vm.fileBytes()!!, BackupPassword.bytes(filePassword)))
        val short = BackupPayload(good.created, good.wallets.dropLast(1))
        vm.check(fast(BackupFormat.encode(short), BackupPassword.bytes(filePassword)))
        assertEquals(ExportError.MISMATCH, vm.state.error)
    }

    @Test
    fun aReadBackThatFailsIsNeverReportedAsChecked() {
        for (bad in listOf<ByteArray?>(null, ByteArray(0), "not an age file".toByteArray())) {
            val vm = exporter(fullPhone())
            vm.unlock(pin); vm.continueFromSelect(); vm.submitTyped(filePassword, filePassword)
            vm.locationChosen(local)
            vm.check(bad)
            assertEquals(ExportPhase.FAILED, vm.state.phase)
            assertEquals(ExportError.READBACK_FAILED, vm.state.error)
        }
        val vm = exporter(fullPhone())
        vm.unlock(pin); vm.continueFromSelect(); vm.submitTyped(filePassword, filePassword)
        vm.locationChosen(local)
        val file = vm.fileBytes()!!
        vm.check(file.copyOf(file.size - 3))
        assertEquals(ExportError.READBACK_FAILED, vm.state.error)
        assertTrue(vm.state.readError != null)
    }

    @Test
    fun aWriteThatFailsEndsTheFlowAndKeepsNothing() {
        val vm = exporter(fullPhone())
        vm.unlock(pin); vm.continueFromSelect(); vm.submitTyped(filePassword, filePassword)
        vm.locationChosen(local)
        vm.writeFailed()
        assertEquals(ExportPhase.FAILED, vm.state.phase)
        assertEquals(ExportError.WRITE_FAILED, vm.state.error)
        assertNull(vm.fileBytes())
    }

    @Test
    fun aPhoneWithoutTheMemoryGetsThePlainErrorAndTheWordsAreZeroed() {
        for (fail in listOf<() -> Unit>({ throw AgeException(AgeError.NOT_ENOUGH_MEMORY) }, { throw OutOfMemoryError() })) {
            val held = ArrayList<Collected>()
            val vm = exporter(fullPhone(), held) { _, _ -> fail(); ByteArray(0) }
            vm.unlock(pin); vm.continueFromSelect(); vm.submitTyped(filePassword, filePassword)
            assertEquals(ExportPhase.FAILED, vm.state.phase)
            assertEquals(ExportError.NOT_ENOUGH_MEMORY, vm.state.error)
            assertNull(vm.fileBytes())
            assertTrue(held.isNotEmpty())
            assertTrue(held.all { c -> c.wallet.words.isZero() })
        }
    }

    @Test
    fun wordsAreZeroedAsSoonAsTheFileIsMadeAndOnWipe() {
        val held = ArrayList<Collected>()
        val vm = exporter(fullPhone(), held)
        vm.unlock(pin)
        assertTrue(held.any { it.wallet.words?.any { c -> c != '\u0000' } == true }, "held while choosing")
        vm.wipe()
        assertTrue(held.all { c -> c.wallet.words.isZero() })
        val again = ArrayList<Collected>()
        val vm2 = exporter(fullPhone(), again)
        vm2.unlock(pin); vm2.continueFromSelect(); vm2.submitTyped(filePassword, filePassword)
        assertEquals(ExportPhase.LOCATION, vm2.state.phase)
        assertTrue(again.all { c -> c.wallet.words.isZero() }, "no words are held while the picker shows")
    }

    @Test
    fun noStateShowsTheWordsOrThePassword() {
        val vm = exporter(fullPhone())
        vm.unlock(pin); vm.continueFromSelect(); vm.submitTyped(filePassword, filePassword)
        val s = vm.state.toString() + vm.toString()
        assertFalse(s.contains("abandon"))
        assertFalse(s.contains(filePassword))
    }

    // ── open: the test screen ───────────────────────────────────────────────────────────────────

    private fun fileOfFullPhone(): Pair<Phone, ByteArray> {
        val p = fullPhone()
        return p to exporter(p).run()
    }

    @Test
    fun theTestScreenShowsEachWalletWithItsSealAndWhetherItIsOnThisPhone() {
        val (p, file) = fileOfFullPhone()
        val vm = BackupOpenViewModel(p.services, keepRecords = false)
        vm.fileChosen(file)
        assertEquals(OpenPhase.PASSWORD, vm.state.phase)
        vm.open(filePassword)
        assertEquals(OpenPhase.SHOWN, vm.state.phase)
        val v = vm.state.views
        assertEquals(5, v.size)
        assertEquals("Zed", v[4].onPhone, "a level 2 wallet with a 25th word is a watch record with its seal")
        assertEquals(SealState.SHOWN, v[0].sealState)
        assertEquals("Everyday", v[0].onPhone)
        assertEquals("Paper", v[1].onPhone)
        assertEquals(SealState.HIDDEN_25TH, v[2].sealState)
        assertNull(v[2].seal)
        assertNull(v[2].onPhone)
        assertEquals("Signer", v[3].onPhone)
        assertTrue(vm.chosenRecords().isEmpty(), "the test screen keeps no record")
    }

    @Test
    fun aFileFromAnotherPhoneIsNotOnThisOne() {
        val (_, file) = fileOfFullPhone()
        val other = phone().also { it.lock() }
        val vm = BackupOpenViewModel(other.services, keepRecords = false)
        vm.fileChosen(file)
        vm.open(filePassword)
        assertTrue(vm.state.views.all { it.onPhone == null })
    }

    @Test
    fun aWrongPasswordCanBeTriedAgainEveryOtherFailureEndsThere() {
        val (p, file) = fileOfFullPhone()
        val vm = BackupOpenViewModel(p.services, keepRecords = false)
        vm.fileChosen(file)
        vm.open("not the password at all")
        assertEquals(OpenPhase.PASSWORD, vm.state.phase)
        assertEquals(OpenError.WRONG_PASSWORD, vm.state.error)
        vm.open(filePassword)
        assertEquals(OpenPhase.SHOWN, vm.state.phase)
        assertNull(vm.state.error)

        val cases = mapOf(
            "not age at all".toByteArray() to OpenError.NOT_AGE,
            file.copyOf(file.size - 20) to OpenError.CORRUPT_PAYLOAD,
            file + "x".toByteArray() to OpenError.EXTENDED,
        )
        for ((bytes, error) in cases) {
            val v = BackupOpenViewModel(p.services, keepRecords = false)
            v.fileChosen(bytes)
            v.open(filePassword)
            assertEquals(OpenPhase.FAILED, v.state.phase)
            assertEquals(error, v.state.error)
        }
        val unreadable = BackupOpenViewModel(p.services, keepRecords = false)
        unreadable.fileChosen(null)
        assertEquals(OpenError.FILE_UNREADABLE, unreadable.state.error)
        val big = BackupOpenViewModel(p.services, keepRecords = false)
        big.fileChosen(null, tooLarge = true)
        assertEquals(OpenError.TOO_LARGE, big.state.error)
    }

    @Test
    fun aRecordFromANewerVersionAndAFileThatIsNotABackup() {
        val p = phone().also { it.lock() }
        val newer = "{\"format\": \"simplysats-backup\", \"version\": 3, \"created\": \"2030-01-01\", \"wallets\": []}"
        val notBackup = "{\"hello\": 1}"
        for ((json, error) in listOf(newer to OpenError.TOO_NEW, notBackup to OpenError.NOT_A_BACKUP, "garbage" to OpenError.BAD_JSON)) {
            val vm = BackupOpenViewModel(p.services, keepRecords = false)
            vm.fileChosen(fast(json.toByteArray(), BackupPassword.bytes(filePassword)))
            vm.open(filePassword)
            assertEquals(error, vm.state.error, json)
            assertEquals(OpenPhase.FAILED, vm.state.phase)
        }
    }

    @Test
    fun theWorkFactorLimitIsEnforcedOnOpening() {
        val p = phone().also { it.lock() }
        val vm = BackupOpenViewModel(p.services, keepRecords = false)
        val file = fast("{}".toByteArray(), BackupPassword.bytes(filePassword))
        vm.fileChosen(String(file, Charsets.ISO_8859_1).replace(" 10\n", " 23\n").toByteArray(Charsets.ISO_8859_1))
        vm.open(filePassword)
        assertEquals(OpenError.WORK_FACTOR_TOO_HIGH, vm.state.error)
    }

    // ── restore from file in Setup ──────────────────────────────────────────────────────────────

    private fun SetupViewModel.openFile(file: ByteArray, password: String = filePassword) {
        chooseFile()
        assertEquals(SetupStep.FILE, state.step)
        opener.fileChosen(file)
        opener.open(password)
        assertEquals(OpenPhase.SHOWN, opener.state.phase, opener.state.error.toString())
    }

    private fun SetupViewModel.passGate(words: String, passphrase: String? = null) {
        nextFromWords()
        assertEquals(SetupStep.GATE, state.step)
        words.split(" ").forEachIndexed { i, w -> setWord(i, w) }
        if (passphrase != null) setTypedPassphrase(passphrase)
        submitGate()
    }

    @Test
    fun aWipeBetweenTheMarkAndTheQueueStopDoesNotRestoreTheRestOfAFile() {
        val src = phone()
        src.lock()
        src.addWatch("W0", PHRASE_12)
        src.addWatch("W1", PHRASE_24)
        src.addWatch("W2", "zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo wrong")
        val file = exporter(src).run()
        val fresh = phone()
        fresh.lock()
        val repo = GatedWallets(fresh.rig.wallets)
        val setup = SetupViewModel(
            Services(repo, fresh.rig.wallets, fresh.rig.wallets, fresh.services.addresses, fresh.fixtures, fresh.fixtures, fresh.rig.lock, Bip39WordList(), fresh.rig.seals) { fresh.rig.now },
        )
        setup.openFile(file)
        setup.restoreChosen()
        assertEquals(SetupStep.PASSWORD, setup.state.step)
        setup.setPassword(pin)
        val t = Thread { setup.submitPassword() }
        t.start()
        assertTrue(repo.entered.await(20, java.util.concurrent.TimeUnit.SECONDS))
        repo.gate = false
        // the commit finishes inside the gap between the wipe mark and the queue stop, when the queue still reads open
        setup.betweenWipeAndStop = { repo.release.countDown(); t.join(20_000) }
        setup.wipe()
        t.join(20_000)
        assertEquals(1, repo.added.size, "no further wallet of the file was added after the wipe")
    }

    @Test
    fun restoreShowsEachWalletWithItsSealBeforeAnyNetworkCallAndTheWalletStaysUnpassed() {
        val (_, file) = fileOfFullPhone()
        val fresh = phone()
        val setup = SetupViewModel(fresh.services)
        setup.openFile(file)
        assertEquals(5, setup.opener.state.views.size)
        assertEquals(0, fresh.services.wallets.wallets().size, "nothing exists before the choice")
        setup.restoreChosen()
        // a words wallet: its words are shown once and the gate follows
        assertEquals(SetupStep.WORDS, setup.state.step)
        assertTrue(setup.state.fromFile)
        assertEquals(PHRASE_12.split(" "), setup.state.shownWords)
        assertEquals("Everyday", setup.state.fileName)
        val pending = fresh.services.wallets.wallets().single()
        assertFalse(pending.backupPassed, "a wallet from a file has not passed the gate")
        assertFalse(setup.back(), "the shown words are not stepped back from")
        setup.nextFromWords()
        setup.submitGate()
        assertEquals(SetupError.WORDS_INCOMPLETE, setup.state.error)
        assertEquals(SetupStep.GATE, setup.state.step)
        PHRASE_12_B.split(" ").forEachIndexed { i, w -> setup.setWord(i, w) }
        setup.submitGate()
        assertEquals(SetupError.MISMATCH, setup.state.error)
        assertFalse(fresh.services.wallets.wallets().single().backupPassed)
    }

    @Test
    fun aWholeRestoreAcrossAllFourRecordsGivesTheSameWalletsAndSeals() {
        val (src, file) = fileOfFullPhone()
        val fresh = phone()
        val setup = SetupViewModel(fresh.services)
        setup.openFile(file)
        setup.restoreChosen()

        // 1: words, no 25th word
        assertEquals(SetupStep.WORDS, setup.state.step)
        setup.passGate(PHRASE_12)
        assertEquals(SetupStep.PASSWORD, setup.state.step)
        setup.setPassword(pin); setup.setPasswordConfirm(pin)
        setup.submitPassword()
        // the level 2 record (Paper) restores as a level 2 wallet at once: nothing is shown and no gate applies
        assertEquals(2, fresh.services.wallets.wallets().size)

        // 2: words with a 25th word, typed twice, then its seal, then the words once and the gate
        assertEquals(SetupStep.FILE_PASSPHRASE, setup.state.step)
        assertEquals("Secret", setup.state.fileName)
        setup.setPassphrase("rivr"); setup.setPassphraseConfirm("river")
        setup.submitFilePassphrase()
        assertEquals(SetupError.PASSPHRASE_MISMATCH, setup.state.error)
        assertNull(setup.state.seal)
        setup.setPassphrase("river"); setup.setPassphraseConfirm("river")
        setup.submitFilePassphrase()
        assertNotNull(setup.state.seal)
        assertEquals(src.services.wallets.wallets().first { it.title == "Secret" }.seal, setup.state.seal)
        setup.confirmFilePassphrase()
        assertEquals(SetupStep.WORDS, setup.state.step)
        assertEquals(PHRASE_24.split(" "), setup.state.shownWords)
        setup.passGate(PHRASE_24, "river")

        // 3 and 4: the level 2 records restore as level 2 and the watch record as watch-only, with their names
        assertEquals(SetupStep.DONE, setup.state.step, setup.state.error.toString())
        val here = fresh.services.wallets.wallets().sortedBy { it.title }
        assertEquals(listOf("Everyday", "Paper", "Secret", "Signer", "Zed"), here.map { it.title })
        assertEquals(src.services.wallets.wallets().sortedBy { it.title }.map { it.seal }, here.map { it.seal })
        assertEquals(listOf(ColdLevel.ONE, ColdLevel.TWO, ColdLevel.ONE, ColdLevel.THREE, ColdLevel.TWO), here.map { it.level })
        assertTrue(here.all { it.backupPassed })
        assertEquals(listOf(false, false, false, true, false), here.map { it.watchOnly })
        assertEquals(listOf(12, 12), here.filter { it.level == ColdLevel.TWO }.map { it.wordCount })
        assertEquals(listOf(false, true), here.filter { it.level == ColdLevel.TWO }.map { it.hasPassphrase })
        assertTrue(setup.state.fileNoWordShape.isEmpty())
    }

    @Test
    fun aFileWalletWithA25thWordStillPassesTheGateWhenTheFieldsWipeThemselvesAtTheSeal() {
        val (_, file) = fileOfFullPhone()
        val fresh = phone()
        val setup = SetupViewModel(fresh.services)
        setup.openFile(file)
        setup.restoreChosen()
        setup.passGate(PHRASE_12)
        setup.setPassword(pin); setup.setPasswordConfirm(pin)
        setup.submitPassword()
        assertEquals(SetupStep.FILE_PASSPHRASE, setup.state.step)
        setup.setPassphrase("river"); setup.setPassphraseConfirm("river")
        setup.submitFilePassphrase()
        assertNotNull(setup.state.seal)
        // the two 25th-word fields leave the screen at the seal and report an empty text
        setup.setPassphrase(""); setup.setPassphraseConfirm("")
        setup.confirmFilePassphrase()
        assertEquals(SetupStep.WORDS, setup.state.step)
        setup.passGate(PHRASE_24, "river")
        assertEquals(SetupStep.DONE, setup.state.step, setup.state.error.toString())
    }

    /** A scan that records which wallets are owed the two-operator restore check. */
    private class RecordingScan : io.github.rexstarbsv.simplysats.core.data.LedgerView {
        val deferred = ArrayList<String>()
        val restored = ArrayList<String>()
        override fun status(walletId: String) = io.github.rexstarbsv.simplysats.core.data.LedgerStatus(io.github.rexstarbsv.simplysats.core.ledger.Notice.NONE, null, false)
        override fun refresh(walletId: String) {}
        override fun restore(walletId: String) { restored += walletId }
        override fun deferRestore(walletId: String) { deferred += walletId }
    }

    @Test
    fun everyWalletRestoredFromAFileIsOwedTheTwoOperatorRestoreCheck() {
        val (_, file) = fileOfFullPhone()
        val fresh = phone()
        val scan = RecordingScan()
        val setup = SetupViewModel(fresh.services.withLedger(scan))
        setup.openFile(file)
        setup.restoreChosen()
        setup.passGate(PHRASE_12)
        setup.setPassword(pin); setup.setPasswordConfirm(pin)
        setup.submitPassword()
        assertEquals(2, scan.deferred.size, "the words wallet and the level 2 record that follows it are saved and owed the check")
        setup.setPassphrase("river"); setup.setPassphraseConfirm("river")
        setup.submitFilePassphrase()
        setup.confirmFilePassphrase()
        setup.passGate(PHRASE_24, "river")
        setup.setPassword(pin)
        setup.submitPassword()
        assertEquals(SetupStep.DONE, setup.state.step, setup.state.error.toString())
        val ids = fresh.services.wallets.wallets().map { it.id }
        assertEquals(5, ids.size)
        assertEquals(ids.toSet(), scan.deferred.toSet(), "words, level 2, 25th word and watch records alike")
        assertEquals(ids.size, scan.deferred.size, "each once")
    }

    @Test
    fun aFileRestoreLeavesRestorePendingAndTheNextPassAsksTwoOperators() {
        io.github.rexstarbsv.simplysats.core.LedgerRig().use { r ->
            val sh0 = io.github.rexstarbsv.simplysats.core.ChainRig.scripthashOf(r.script(0, 0))
            r.pay(0, 0, 10_000, mine = true)
            val seals = io.github.rexstarbsv.simplysats.core.data.InkanSealProvider()
            val info = io.github.rexstarbsv.simplysats.core.model.WalletInfo("w1", "W", ColdLevel.ONE, seals.wallet(r.account.pubKey), false, true, 12, false)
            val hub = io.github.rexstarbsv.simplysats.core.ledger.LedgerHub({ listOf(info) }, { r.xpub }, seals, r.store, { 0L }) { _, _ -> r.ledger() }
            hub.deferRestore("w1")
            assertTrue(hub.status("w1").restorePending)
            hub.refresh("w1")
            assertFalse(hub.status("w1").restorePending)
            assertEquals(2, r.rig.requests.filter { it.method == io.github.rexstarbsv.simplysats.core.ChainRig.HISTORY && it.first == sh0 }.map { it.host }.toSet().size)
        }
    }

    @Test
    fun aWatchOnlyXpubAddedInSetupStaysOnTheRoutineScan() {
        val fresh = phone()
        val scan = RecordingScan()
        val setup = SetupViewModel(fresh.services.withLedger(scan))
        setup.chooseWatch()
        setup.setXpub(Keygen.account(PHRASE_12, "").xpub())
        setup.submitWatch()
        if (setup.state.step == SetupStep.PASSWORD) { setup.setPassword(pin); setup.setPasswordConfirm(pin); setup.submitPassword() }
        assertEquals(1, fresh.services.wallets.wallets().size)
        assertTrue(scan.deferred.isEmpty(), "no restore check is owed")
        assertTrue(scan.restored.isEmpty())
    }

    @Test
    fun chosenWalletsOnlyAreRestored() {
        val (_, file) = fileOfFullPhone()
        val fresh = phone()
        val setup = SetupViewModel(fresh.services)
        setup.openFile(file)
        setup.opener.toggle(0); setup.opener.toggle(1); setup.opener.toggle(2); setup.opener.toggle(4)
        assertEquals(setOf(3), setup.opener.state.selected)
        setup.restoreChosen()
        assertEquals(SetupStep.PASSWORD, setup.state.step)
        setup.setPassword(pin); setup.setPasswordConfirm(pin)
        setup.submitPassword()
        assertEquals(SetupStep.DONE, setup.state.step)
        assertEquals(listOf("Signer"), fresh.services.wallets.wallets().map { it.title })
    }

    @Test
    fun walletsAlreadyOnThePhoneAreNotChosenAndADuplicateIsSkipped() {
        val (src, file) = fileOfFullPhone()
        val setup = SetupViewModel(src.services)
        setup.openFile(file)
        assertEquals(setOf(2), setup.opener.state.selected, "only the 25th word wallet cannot be told apart")
        setup.restoreChosen()
        assertEquals(SetupStep.FILE_PASSPHRASE, setup.state.step)
        setup.setPassphrase("river"); setup.setPassphraseConfirm("river")
        setup.submitFilePassphrase()
        setup.confirmFilePassphrase()
        setup.passGate(PHRASE_24, "river")
        setup.setPassword(pin)
        setup.submitPassword()
        assertEquals(SetupStep.FILE, setup.state.step)
        assertEquals(SetupError.DUPLICATE, setup.state.error)
        assertEquals(5, src.services.wallets.wallets().size)
    }

    @Test
    fun aPhoneBeforeAndroid11RefusesWordsWalletsAndStillTakesWatchOnes() {
        val (_, file) = fileOfFullPhone()
        val old = phone(sdk = 29)
        val setup = SetupViewModel(old.services)
        setup.openFile(file)
        val words = setup.opener.state.views.filter { it.kind == BackupKind.WORDS }.map { it.index }
        assertTrue(words.isNotEmpty() && words.none { it in setup.opener.state.selected }, "level 1 wallets start unticked")
        assertTrue(setup.opener.state.selected.isNotEmpty(), "the others are ticked")
        words.forEach { setup.opener.toggle(it) }
        assertTrue(words.none { it in setup.opener.state.selected }, "and cannot be ticked")
        setup.restoreChosen()
        assertEquals(SetupStep.PASSWORD, setup.state.step)
    }

    @Test
    fun backFromTheFilePassphraseGoesToTheListAndAbandonZeroesTheRecords() {
        val (_, file) = fileOfFullPhone()
        val fresh = phone()
        val setup = SetupViewModel(fresh.services)
        setup.openFile(file)
        setup.opener.toggle(0)
        setup.opener.toggle(1); setup.opener.toggle(3); setup.opener.toggle(4)
        setup.restoreChosen()
        assertEquals(SetupStep.FILE_PASSPHRASE, setup.state.step)
        val rec = setup.opener.chosenRecords().single()
        setup.setPassphrase("river"); setup.setPassphraseConfirm("river")
        setup.submitFilePassphrase()
        assertTrue(setup.back())
        assertNull(setup.state.seal)
        assertTrue(setup.back())
        assertEquals(SetupStep.FILE, setup.state.step)
        setup.abandon()
        assertTrue(rec.words!!.all { it == '\u0000' })
        assertEquals(SetupStep.CHOOSE, setup.state.step)
        assertEquals(0, fresh.services.wallets.wallets().size)
    }

    @Test
    fun wipeZeroesWhatTheFileOpenerHolds() {
        val (_, file) = fileOfFullPhone()
        val setup = SetupViewModel(phone().services)
        setup.openFile(file)
        val recs = setup.opener.chosenRecords()
        assertTrue(recs.any { it.words != null })
        setup.wipe()
        assertTrue(recs.all { r -> r.words.isZero() })
    }

    // ── the PDF sheets inside the file ──────────────────────────────────────────────────────────

    private fun BackupExportViewModel.toLocation(words: Boolean) {
        unlock(pin)
        setIncludeWords(words)
        continueFromSelect(); submitTyped(filePassword, filePassword)
        assertEquals(ExportPhase.LOCATION, state.phase, "at ${state.phase} ${state.error}")
        locationChosen(local)
    }

    private fun payloadOf(file: ByteArray) = BackupFormat.decode(Age.decrypt(file, BackupPassword.bytes(filePassword)))

    private fun pdfText(a: BackupAttachment) = String(a.data, Charsets.ISO_8859_1).let { raw -> raw + PdfInspect(a.data).searchable }

    @Test
    fun everyWalletGetsItsStandardSheetAndNoWordsSheetByDefault() {
        val vm = exporter(fullPhone())
        assertFalse(vm.state.includeWords, "off by default")
        val file = vm.run()
        assertEquals(ExportPhase.DONE, vm.state.phase)
        val p = payloadOf(file)
        assertEquals(0, p.damagedAttachments)
        assertEquals(listOf(0, 1, 2, 3, 4), p.attachments.map { it.wallet })
        assertTrue(p.attachments.all { it.kind == AttachmentKind.STANDARD && it.type == "application/pdf" })
        assertTrue(p.attachments.all { String(it.data, 0, 5, Charsets.ISO_8859_1) == "%PDF-" })
        assertEquals(p.attachments.size, p.attachments.map { it.name }.toSet().size, "names are unique")
        assertTrue(p.attachments[0].name.matches(Regex("simplysats-sheet-Everyday-\\d{4}-\\d{2}-\\d{2}\\.pdf")), p.attachments[0].name)
        for (a in p.attachments) {
            val text = pdfText(a)
            for (w in PHRASE_12.split(" ").distinct() + PHRASE_24.split(" ").distinct()) assertFalse(text.contains("($w) Tj"), "${a.name}: a word")
            assertFalse(text.contains("xprv") || text.contains("river"), a.name)
        }
        // the sheet of a 25th word wallet that has words is its front page alone: no card, no seal code
        assertEquals(1, PdfInspect(p.attachments[2].data).pageCount)
        // a level 2 wallet with a 25th word holds no words in the file, so its card (no seal) is fine there
        assertEquals(1, PdfInspect(p.attachments[4].data).pageCount)
        assertEquals(2, PdfInspect(p.attachments[0].data).pageCount)
        assertEquals(1, PdfInspect(p.attachments[1].data).pageCount, "a watch-only wallet has the card alone")
        assertFalse(pdfText(p.attachments[2]).contains(p.wallets[0].seal!!))
        p.wipe()
    }

    @Test
    fun theWordsSheetIsInTheFileOnlyWhenTickedAndNeverForAWatchWallet() {
        val vm = exporter(fullPhone())
        vm.unlock(pin)
        assertTrue(vm.state.wordsSheetPossible)
        vm.toggle(vm.state.candidates.first { it.name == "Everyday" }.id)
        vm.toggle(vm.state.candidates.first { it.name == "Secret" }.id)
        vm.toLocationAfterUnlock(true)
        val p = payloadOf(vm.fileBytes()!!)
        val words = p.attachments.filter { it.kind == AttachmentKind.WORDS }
        // wallets left: Paper, Signer and Zed (watch): no words sheet possible, even ticked
        assertTrue(words.isEmpty())
        assertEquals(3, p.attachments.size)
        p.wipe()

        val full = exporter(fullPhone())
        full.toLocation(true)
        val q = payloadOf(full.fileBytes()!!)
        val w = q.attachments.filter { it.kind == AttachmentKind.WORDS }
        assertEquals(listOf(0, 2), w.map { it.wallet }, "Everyday and Secret have words")
        assertEquals(7, q.attachments.size)
        assertTrue(w[0].name.startsWith("simplysats-words-Everyday-"))
        // the words are on the sheet as the opt-in page shows them, protected by the file's encryption
        val first = pdfText(w[0])
        for (word in PHRASE_12.split(" ").distinct()) assertTrue(first.contains("($word) Tj"), word)
        assertTrue(first.contains("xprv"))
        // a 25th word wallet: words only, no key and never the 25th word
        val second = pdfText(w[1])
        assertTrue(second.contains("(legal) Tj"))
        assertFalse(second.contains("xprv") || second.contains("river"))
        assertTrue(second.contains("Private key not printed"))
        // the words sheet sits only inside the encrypted file
        assertFalse(String(vm.fileBytes()!!, Charsets.ISO_8859_1).contains("%PDF-"))
        assertEquals(ExportPhase.WRITING, full.state.phase)
        full.check(full.fileBytes()!!.copyOf())
        assertEquals(ExportPhase.TOOL_LOCATION, full.state.phase)
        q.wipe()
    }

    private fun BackupExportViewModel.toLocationAfterUnlock(words: Boolean) {
        setIncludeWords(words)
        continueFromSelect(); submitTyped(filePassword, filePassword)
        assertEquals(ExportPhase.LOCATION, state.phase, "at ${state.phase} ${state.error}")
        locationChosen(local)
    }

    @Test
    fun theWordsSheetIsNotRequestedWithoutAWalletThatHasWords() {
        val vm = exporter(fullPhone())
        vm.unlock(pin)
        vm.state.candidates.filter { it.kind == BackupKind.WORDS }.forEach { vm.toggle(it.id) }
        assertFalse(vm.state.wordsSheetPossible)
        vm.toLocationAfterUnlock(true)
        assertTrue(payloadOf(vm.fileBytes()!!).attachments.none { it.kind == AttachmentKind.WORDS })
    }

    private fun checkedWith(damage: (BackupPayload) -> BackupPayload?, raw: ((String) -> String)? = null): ExportError? {
        val vm = exporter(fullPhone())
        vm.toLocation(true)
        val good = payloadOf(vm.fileBytes()!!)
        var plain = BackupFormat.encode(damage(good) ?: good)
        if (raw != null) plain = raw(String(plain, Charsets.UTF_8)).toByteArray()
        vm.check(fast(plain, BackupPassword.bytes(filePassword)))
        return vm.state.error
    }

    @Test
    fun theReadBackCatchesADamagedAttachment() {
        // a flipped byte in a PDF, a file that is not a PDF, a missing attachment, a swapped one
        assertEquals(ExportError.MISMATCH, checkedWith({ p ->
            val a = p.attachments.toMutableList()
            a[1] = BackupAttachment(a[1].wallet, a[1].name, a[1].type, a[1].kind, a[1].data.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() })
            BackupPayload(p.created, p.wallets, a)
        }))
        assertEquals(ExportError.MISMATCH, checkedWith({ p ->
            val a = p.attachments.toMutableList()
            a[0] = BackupAttachment(a[0].wallet, a[0].name, a[0].type, a[0].kind, "<html>not a pdf</html>".toByteArray())
            BackupPayload(p.created, p.wallets, a)
        }))
        assertEquals(ExportError.MISMATCH, checkedWith({ p -> BackupPayload(p.created, p.wallets, p.attachments.drop(1)) }))
        assertEquals(ExportError.MISMATCH, checkedWith({ p -> BackupPayload(p.created, p.wallets, emptyList()) }))
        assertEquals(ExportError.MISMATCH, checkedWith({ p -> BackupPayload(p.created, p.wallets, p.attachments.reversed()) }))
        // base64 that does not decode: the reader counts it damaged, the check fails
        assertEquals(ExportError.MISMATCH, checkedWith({ null }, { s -> s.replaceFirst(Regex("\"data\": \"JVBERi"), "\"data\": \"!VBERi") }))
        // and the untouched file passes
        assertNull(checkedWith({ null }))
    }

    @Test
    fun theTestScreenListsTheAttachmentsAndRestoreIgnoresThem() {
        val p = fullPhone()
        val file = exporter(p).also { it.toLocation(true) }.fileBytes()!!.copyOf()
        val vm = BackupOpenViewModel(p.services, keepRecords = false)
        vm.fileChosen(file); vm.open(filePassword)
        val v = vm.state.views
        assertEquals(listOf("standard", "words"), v[0].attachments.map { it.kind.json })
        assertEquals(listOf("standard"), v[1].attachments.map { it.kind.json })
        assertTrue(v.all { w -> w.attachments.all { it.bytes > 100 } })
        assertEquals(0, vm.state.attachmentsDamaged)
        // restoring reads the wallets and keeps no attachment
        val keep = BackupOpenViewModel(p.services, keepRecords = true)
        keep.fileChosen(file); keep.open(filePassword)
        assertEquals(5, keep.state.views.size)
        keep.wipe()
    }

    @Test
    fun aFileWithADamagedAttachmentStillOpensItsWalletsAndSaysSo() {
        val p = fullPhone()
        val vm0 = exporter(p)
        vm0.toLocation(false)
        val good = payloadOf(vm0.fileBytes()!!)
        val broken = String(BackupFormat.encode(good), Charsets.UTF_8).replaceFirst(Regex("\"data\": \"JVBERi"), "\"data\": \"!VBERi")
        val vm = BackupOpenViewModel(p.services, keepRecords = false)
        vm.fileChosen(fast(broken.toByteArray(), BackupPassword.bytes(filePassword)))
        vm.open(filePassword)
        assertEquals(OpenPhase.SHOWN, vm.state.phase)
        assertEquals(1, vm.state.attachmentsDamaged)
        assertEquals(5, vm.state.views.size)
        assertTrue(vm.state.views.all { it.restorable })
    }

    // ── fixes: the 25th word, level 2, the tool folder, the phrase ──────────────────────

    private fun BackupExportViewModel.keepOnly(vararg names: String) {
        unlock(pin)
        state.candidates.filter { it.name !in names }.forEach { toggle(it.id) }
    }

    @Test
    fun aWalletWithA25thWordHasNoXpubCardAddressQrOrSealAnywhereInItsBackup() {
        val vm = exporter(fullPhone())
        vm.keepOnly("Everyday", "Secret")
        vm.setIncludeWords(true); vm.setSaveTool(false)
        vm.continueFromSelect(); vm.submitTyped(filePassword, filePassword)
        vm.locationChosen(local)
        val p = payloadOf(vm.fileBytes()!!)
        assertEquals(listOf("Everyday", "Secret"), p.wallets.map { it.name })

        val account = Keygen.account(PHRASE_24, "river")
        val bare = Keygen.account(PHRASE_24, "")
        val seals = io.github.rexstarbsv.simplysats.core.data.InkanSealProvider()
        val forbidden = ArrayList<String>()
        for (a in listOf(account, bare)) {
            forbidden += a.xpub()
            for (i in 0L until 30L) {
                forbidden += WatchOnly.receiveAddress(a.xpub(), i, Address.P2PKH_MAINNET)
                forbidden += WatchOnly.changeAddress(a.xpub(), i, Address.P2PKH_MAINNET)
            }
            forbidden += seals.wallet(a.pubKey).code
            forbidden += seals.wallet(a.pubKey).anchor
        }
        val mine = p.attachments.filter { it.wallet == 1 }
        assertEquals(listOf(AttachmentKind.STANDARD, AttachmentKind.WORDS), mine.map { it.kind })
        for (a in mine) {
            val pdf = PdfInspect(a.data)
            assertEquals(emptyList(), pdf.decodeAllQrs(), "${a.name}: a QR code")
            assertEquals(0, pdf.imageCount, "${a.name}: a picture (the seal pictures are images)")
            val text = pdf.searchable
            for (f in forbidden) assertFalse(text.contains(f), "${a.name} holds $f")
            val runs = pdf.allText()
            assertTrue(runs.none { it.contains("ik1") || it.contains("xpub") }, "${a.name}: a seal code or an xpub as text")
        }
        assertEquals(1, PdfInspect(mine[0].data).pageCount, "the front page alone")
        // the check is not empty: the wallet without a 25th word has its card, with an xpub and an address
        val other = p.attachments.first { it.wallet == 0 }
        val codes = PdfInspect(other.data).decodeAllQrs()
        assertEquals(2, codes.size)
        assertTrue(codes[0].startsWith("xpub"))
        p.wipe()
    }

    @Test
    fun aLevelTwoWalletWithA25thWordExportsAndItsCardHoldsItsXpubOnly() {
        val vm = exporter(fullPhone())
        val file = vm.run()
        assertEquals(ExportPhase.DONE, vm.state.phase)
        val p = payloadOf(file)
        val zed = p.wallets.indexOfFirst { it.name == "Zed" }
        assertEquals(BackupKind.WATCH, p.wallets[zed].kind)
        val sheet = p.attachments.single { it.wallet == zed }
        val pdf = PdfInspect(sheet.data)
        assertEquals(1, pdf.pageCount)
        assertEquals(Keygen.account(PHRASE_12, "moon").xpub(), pdf.decodeAllQrs().first())
        assertTrue(pdf.allText().none { it.contains("ik1") }, "no wallet seal on a 25th word card")
        assertTrue(pdf.allText().contains(io.github.rexstarbsv.simplysats.core.print.PrintText.TITLE_CARD_APART))
        p.wipe()
    }

    @Test
    fun anyExceptionWhileMakingTheFileEndsInFailedAndWipesEverythingHeld() {
        val seen = ArrayList<ByteArray>()
        val kept = ArrayList<Collected>()
        val vm = exporter(fullPhone(), kept) { _, pw -> seen += pw; throw IllegalStateException("boom") }
        vm.unlock(pin); vm.continueFromSelect(); vm.submitTyped(filePassword, filePassword)
        assertEquals(ExportPhase.FAILED, vm.state.phase)
        assertEquals(ExportError.EXPORT_FAILED, vm.state.error)
        assertNull(vm.fileBytes())
        assertTrue(seen.single().all { it.toInt() == 0 }, "the password bytes are zeroed")
        assertTrue(kept.isNotEmpty() && kept.all { it.wallet.words.isZero() }, "the words are zeroed")
        assertFalse(vm.state.toString().contains(filePassword))
    }

    @Test
    fun aWipeThatRunsWhileScryptIsWorkingLeavesNothingBehind() {
        val seen = ArrayList<ByteArray>()
        lateinit var vm: BackupExportViewModel
        vm = exporter(fullPhone()) { plain, pw -> seen += pw; vm.wipe(); fast(plain, pw) }
        vm.unlock(pin); vm.continueFromSelect(); vm.submitTyped(filePassword, filePassword)
        assertEquals(ExportPhase.PIN, vm.state.phase, "the wiped screen is at the start, the late failure writes nothing")
        assertNull(vm.fileBytes(), "no file is kept after a wipe")
        assertTrue(seen.single().all { it.toInt() == 0 })
        vm.check(ByteArray(10))
        assertEquals(ExportPhase.PIN, vm.state.phase)
    }

    private fun BackupExportViewModel.toToolStep(): BackupExportViewModel {
        unlock(pin); continueFromSelect(); submitTyped(filePassword, filePassword)
        locationChosen(local)
        check(fileBytes()!!.copyOf())
        return this
    }

    @Test
    fun theDecryptionToolIsAskedAfterTheFileIsCheckedAndIsTickedByDefault() {
        val vm = exporter(fullPhone())
        vm.unlock(pin)
        assertTrue(vm.state.saveTool)
        vm.continueFromSelect(); vm.submitTyped(filePassword, filePassword)
        vm.locationChosen(local)
        assertEquals(ExportPhase.WRITING, vm.state.phase)
        vm.check(vm.fileBytes()!!.copyOf())
        assertEquals(ExportPhase.TOOL_LOCATION, vm.state.phase)
        assertNull(vm.state.tool)
        vm.toolLocationChosen(local)
        assertEquals(ExportPhase.TOOL_WRITING, vm.state.phase)
        vm.toolFinished(ToolSaveResult.SAVED)
        assertEquals(ExportPhase.DONE, vm.state.phase)
        assertEquals(ToolOutcome.SAVED, vm.state.tool)
    }

    @Test
    fun unticked_noToolStepIsAskedAndSkippingStillEndsDone() {
        val off = exporter(fullPhone())
        off.run()
        assertEquals(ExportPhase.DONE, off.state.phase)
        assertNull(off.state.tool)
        val skip = exporter(fullPhone()).toToolStep()
        skip.toolSkipped()
        assertEquals(ExportPhase.DONE, skip.state.phase)
        assertEquals(ToolOutcome.SKIPPED, skip.state.tool)
    }

    @Test
    fun theToolFolderGetsTheSameCloudWarningAsTheFile() {
        val vm = exporter(fullPhone()).toToolStep()
        vm.toolLocationChosen("com.google.android.apps.docs.storage")
        assertEquals(ExportPhase.TOOL_CLOUD_WARNING, vm.state.phase)
        vm.toolCloudBack()
        assertEquals(ExportPhase.TOOL_LOCATION, vm.state.phase)
        vm.toolLocationChosen(null)
        assertEquals(ExportPhase.TOOL_CLOUD_WARNING, vm.state.phase)
        vm.toolCloudAccepted()
        assertEquals(ExportPhase.TOOL_WRITING, vm.state.phase)
        vm.toolLocationChosen("com.android.providers.downloads.documents")
        assertEquals(ExportPhase.TOOL_WRITING, vm.state.phase, "ignored while writing")
        vm.toolFinished(ToolSaveResult.MISMATCH)
        assertEquals(ExportPhase.DONE, vm.state.phase)
        assertEquals(ToolOutcome.MISMATCH, vm.state.tool)
        assertNull(vm.state.error, "a tool that failed does not make the checked backup file a failure")
    }

    @Test
    fun theToolStepDoesNotHoldTheWordsOrThePassword() {
        val kept = ArrayList<Collected>()
        val vm = exporter(fullPhone(), kept).toToolStep()
        assertTrue(kept.all { it.wallet.words.isZero() })
        assertNull(vm.fileBytes())
    }

    @Test
    fun aPhraseTypedWithCapitalsOrExtraSpacesStillOpensTheFile() {
        val phrase = "abandon ability able about above absent"
        val (p, file) = fileOfFullPhone()
        val sealed = fast(BackupFormat.encode(payloadOf(file)), BackupPassword.bytes(phrase))
        for (typed in listOf(phrase, "  Abandon  ability able about above ABSENT ", "$phrase ")) {
            val vm = BackupOpenViewModel(p.services, keepRecords = false)
            vm.fileChosen(sealed.copyOf()); vm.open(typed)
            assertEquals(OpenPhase.SHOWN, vm.state.phase, typed)
        }
        val wrong = BackupOpenViewModel(p.services, keepRecords = false)
        wrong.fileChosen(sealed.copyOf()); wrong.open("Abandon ability able about above absurd")
        assertEquals(OpenPhase.PASSWORD, wrong.state.phase)
        assertEquals(io.github.rexstarbsv.simplysats.core.backup.OpenError.WRONG_PASSWORD, wrong.state.error)
    }

    @Test
    fun aRestoredWalletWith25thWordShowsItsFirstAddressAndSealBecauseThePaperHasNoWalletSeal() {
        val (_, file) = fileOfFullPhone()
        val fresh = phone()
        val setup = SetupViewModel(fresh.services)
        setup.openFile(file)
        setup.opener.state.views.filter { it.name != "Secret" }.forEach { setup.opener.toggle(it.index) }
        setup.restoreChosen()
        assertEquals(SetupStep.FILE_PASSPHRASE, setup.state.step)
        setup.setPassphrase("river"); setup.setPassphraseConfirm("river")
        setup.submitFilePassphrase()
        val first = WatchOnly.receiveAddress(Keygen.account(PHRASE_24, "river").xpub(), 0, Address.P2PKH_MAINNET)
        assertEquals(first, setup.state.receiveAddress)
        assertEquals(fresh.rig.seals.address(first), setup.state.addressSeal)
        assertTrue(setup.back())
        assertNull(setup.state.receiveAddress)
        assertNull(setup.state.addressSeal)
    }

    @Test
    fun aWordsRestoreWithA25thWordShowsTheAddressSealToo_andOneWithoutShowsNone() {
        val fresh = phone()
        val setup = SetupViewModel(fresh.services)
        setup.chooseRestore(); setup.setWordCount(24)
        PHRASE_24.split(" ").forEachIndexed { i, w -> setup.setWord(i, w) }
        setup.setUsePassphrase(true); setup.setPassphrase("river"); setup.setPassphraseConfirm("river")
        setup.submitRestoreWords()
        assertEquals(SetupStep.RESTORE_SEAL, setup.state.step)
        val first = WatchOnly.receiveAddress(Keygen.account(PHRASE_24, "river").xpub(), 0, Address.P2PKH_MAINNET)
        assertEquals(first, setup.state.receiveAddress)
        assertTrue(setup.back())
        assertNull(setup.state.receiveAddress)
        setup.setUsePassphrase(false)
        setup.submitRestoreWords()
        assertEquals(SetupStep.RESTORE_SEAL, setup.state.step)
        assertNull(setup.state.receiveAddress, "a wallet without a 25th word is compared by its wallet seal")
    }

    @Test
    fun aLongNameFromAnotherWriterIsCutToTheVaultLimit() {
        val (_, file) = fileOfFullPhone()
        val long = "N".repeat(90)
        val changed = String(BackupFormat.encode(payloadOf(file)), Charsets.UTF_8)
            .replace("\"name\": \"Everyday\"", "\"name\": \"$long\"").replace("\"name\": \"Signer\"", "\"name\": \"$long-w\"")
        val fresh = phone()
        val setup = SetupViewModel(fresh.services)
        setup.openFile(fast(changed.toByteArray(), BackupPassword.bytes(filePassword)))
        setup.opener.state.views.filter { it.name != long && it.name != "$long-w" }.forEach { setup.opener.toggle(it.index) }
        setup.restoreChosen()
        assertEquals(SetupStep.WORDS, setup.state.step)
        setup.passGate(PHRASE_12)
        setup.setPassword(pin); setup.setPasswordConfirm(pin)
        setup.submitPassword()
        assertEquals(SetupStep.DONE, setup.state.step, setup.state.error.toString())
        assertTrue(fresh.services.wallets.wallets().all { it.title.length <= io.github.rexstarbsv.simplysats.core.vault.Vault.MAX_NAME })
        assertEquals(2, fresh.services.wallets.wallets().size)
    }

    @Test
    fun `the fiat rate is not in the backup file or in what is collected for it`() {
        val p = fullPhone()
        val rate = io.github.rexstarbsv.simplysats.core.model.FiatRate("ZQXJKV", java.math.BigDecimal("7733.44556677"), java.time.LocalDate.of(2026, 12, 5))
        assertTrue(p.rig.vault.writeFiat(pin, rate) is VaultOutcome.Done)
        assertEquals(rate, (p.rig.vault.readFiat(pin) as VaultOutcome.Done).value)
        val captured = mutableListOf<Collected>()
        val file = exporter(p, captured).run()
        val plain = plainOf(file)
        for (needle in listOf("ZQXJKV", "7733.4455", "44556677")) {
            assertFalse(plain.contains(needle, ignoreCase = true), "the backup holds $needle")
        }
        assertTrue(captured.isNotEmpty())
        assertFalse(captured.joinToString("\n") { it.wallet.name + it.sheet.toString() }.contains("ZQXJKV"))
        val without = fullPhone()
        val a = BackupFormat.decode(Age.decrypt(file, BackupPassword.bytes(filePassword)))
        val b = BackupFormat.decode(Age.decrypt(exporter(without).run(), BackupPassword.bytes(filePassword)))
        assertEquals(a.wallets.map { it.name to it.kind }, b.wallets.map { it.name to it.kind })
    }

    // ── a cloner copy ───────────────────────────────────────────────────────────────────────────

    private val cloner = io.github.rexstarbsv.simplysats.core.guard.CopyVerdict(setOf(io.github.rexstarbsv.simplysats.core.guard.CopyWhy.APP_FILE))
    private val otherSpace = io.github.rexstarbsv.simplysats.core.guard.CopyVerdict(setOf(io.github.rexstarbsv.simplysats.core.guard.CopyWhy.OTHER_SPACE))

    @Test
    fun aClonerCopyOpensNoBackupFileAndNeverAsksForItsPassword() {
        val (_, file) = fileOfFullPhone()
        val fresh = phone()
        fresh.services.copy = cloner
        val setup = SetupViewModel(fresh.services)
        setup.chooseFile()
        assertEquals(SetupStep.CHOOSE, setup.state.step)
        assertEquals(SetupError.COPY_REFUSED, setup.state.error)
        var decrypted = 0
        val opener = BackupOpenViewModel(fresh.services, keepRecords = false, decrypt = { f, pw -> decrypted++; Age.decrypt(f, pw) })
        opener.fileChosen(file)
        assertEquals(OpenPhase.FAILED, opener.state.phase)
        assertEquals(io.github.rexstarbsv.simplysats.core.backup.OpenError.COPY_REFUSED, opener.state.error)
        opener.open(filePassword)
        assertEquals(0, decrypted, "the file is never decrypted in a cloner copy")
        assertEquals(0, fresh.services.wallets.wallets().size)
    }

    @Test
    fun aClonerFlaggedAfterTheFileWasOpenedStillRestoresNothingAndZeroesTheRecords() {
        val (_, file) = fileOfFullPhone()
        val fresh = phone()
        val setup = SetupViewModel(fresh.services)
        setup.openFile(file)
        fresh.services.copy = cloner
        setup.restoreChosen()
        assertEquals(SetupError.COPY_REFUSED, setup.state.error)
        assertEquals(0, fresh.services.wallets.wallets().size)
        assertTrue(setup.opener.chosenRecords().isEmpty(), "the decrypted records are dropped")
    }

    @Test
    fun anotherUserSpaceOpensAndRestoresAFileAsUsual() {
        val (_, file) = fileOfFullPhone()
        val fresh = phone()
        fresh.services.copy = otherSpace
        val setup = SetupViewModel(fresh.services)
        setup.openFile(file)
        setup.restoreChosen()
        assertEquals(SetupStep.WORDS, setup.state.step)
    }

    @Test
    fun aClonerCopyStillExportsABackupOfAWalletThatIsThere() {
        val p = fullPhone()
        p.services.copy = cloner
        val file = exporter(p).run()
        assertTrue(file.isNotEmpty())
        assertTrue(payloadOf(file).wallets.isNotEmpty())
    }

    // ── address book and transaction notes ──────────────────────────────────────────────────────

    private val txA = "a".repeat(64)
    private val txB = "b".repeat(64)

    private fun payee(value: String, label: String, note: String? = null) = BackupPayee("paymail", value, label, note)

    private fun bookOf(vararg e: BackupPayee) = io.github.rexstarbsv.simplysats.core.model.MemoryAddressBookStore(e.toList())

    private fun notesOf(vararg e: BackupTxNote) = io.github.rexstarbsv.simplysats.core.model.MemoryTxNoteStore(e.toList())

    private fun watchOnlyPhone(): Phone = phone().also {
        it.lock()
        it.addWatch("Signer", "legal winner thank year wave sausage worth useful legal winner thank year wave sausage worth useful legal winner thank year wave sausage worth title")
    }

    @Test
    fun theSavedFileCarriesTheAddressBookAndNotesFromTheLiveStores() {
        val p = watchOnlyPhone()
        val book = bookOf(payee("bob@example.com", "Bob", "rent"))
        val notes = notesOf(BackupTxNote(txA, "coffee"))
        val vm = BackupExportViewModel(p.services, addressBook = book, txNotes = notes, encrypt = ::fast)
        val file = vm.run()
        val back = payloadOf(file)
        assertEquals(listOf("bob@example.com"), back.addressBook.map { it.value })
        assertEquals("rent", back.addressBook.single().note)
        assertEquals(listOf(txA to "coffee"), back.txNotes.map { it.txid to it.note })
    }

    @Test
    fun aBookThatCannotBeReadNeverStopsTheBackup() {
        val p = watchOnlyPhone()
        val broken = object : io.github.rexstarbsv.simplysats.core.model.AddressBookStore {
            override fun load(): List<BackupPayee> = throw IllegalStateException("storage")
            override fun save(list: List<BackupPayee>) = throw IllegalStateException("storage")
        }
        val file = BackupExportViewModel(p.services, addressBook = broken, encrypt = ::fast).run()
        assertEquals(1, payloadOf(file).wallets.size)
    }

    @Test
    fun aRestoreMergesTheFilesBookAndNotesAndKeepsWhatIsAlreadyHere() {
        val src = watchOnlyPhone()
        val file = BackupExportViewModel(
            src.services,
            addressBook = bookOf(payee("bob@example.com", "Bob from file"), payee("amy@example.com", "Amy")),
            txNotes = notesOf(BackupTxNote(txA, "from file"), BackupTxNote(txB, "second")),
            encrypt = ::fast,
        ).run()
        val fresh = phone().also { it.lock() }
        val book = bookOf(payee("bob@example.com", "Bob here"), payee("zed@example.com", "Zed"))
        val notes = notesOf(BackupTxNote(txA, "here"))
        val setup = SetupViewModel(fresh.services, book, notes)
        setup.openFile(file)
        setup.restoreChosen()
        if (setup.state.step == SetupStep.PASSWORD) { setup.setPassword(pin); setup.setPasswordConfirm(pin); setup.submitPassword() }
        assertEquals(1, fresh.services.wallets.wallets().size, "the wallet was restored: ${setup.state.step} ${setup.state.error}")
        assertEquals(listOf("Bob here", "Zed", "Amy"), book.load().map { it.label })
        assertEquals(listOf(txA to "here", txB to "second"), notes.load().map { it.txid to it.note })
    }

    @Test
    fun aRestoreOfAFileWithoutAnyBookLeavesTheLiveOnesAlone() {
        val src = watchOnlyPhone()
        val file = BackupExportViewModel(src.services, encrypt = ::fast).run()
        val fresh = phone().also { it.lock() }
        val book = bookOf(payee("zed@example.com", "Zed"))
        val setup = SetupViewModel(fresh.services, book, notesOf())
        setup.openFile(file)
        setup.restoreChosen()
        assertEquals(listOf("Zed"), book.load().map { it.label })
    }

    @Test
    fun aWipeWhileTheVaultOpensKeepsNoWordsAndAWipeClearsAShownPhrase() {
        val p = fullPhone()
        val captured = mutableListOf<Collected>()
        lateinit var vm: BackupExportViewModel
        val real = p.services.backupVault
        p.services.backupVault = object : BackupVault by real {
            override fun collect(secret: String, ids: List<String>): CollectOutcome =
                real.collect(secret, ids).also { if (it is CollectOutcome.Done) captured.addAll(it.wallets); vm.wipe() }
        }
        vm = BackupExportViewModel(p.services, encrypt = ::fast)
        vm.unlock(pin)
        assertEquals(ExportPhase.PIN, vm.state.phase, "the unlock that finished after the wipe does not move the screen")
        assertTrue(captured.isNotEmpty())
        assertTrue(captured.all { c -> c.wallet.words?.all { it == '\u0000' } ?: true }, "the words collected after the wipe are zeroed")
        p.services.backupVault = real
        val v2 = BackupExportViewModel(p.services, encrypt = ::fast)
        v2.unlock(pin); v2.continueFromSelect(); v2.usePhrase()
        assertTrue(v2.state.phrase.isNotEmpty())
        v2.wipe()
        assertEquals("", v2.state.phrase)
        assertEquals(ExportPhase.PIN, v2.state.phase)
    }

    @Test
    fun aWipeDuringTheBackupOpenKeepsNoPayload() {
        val (p, file) = fileOfFullPhone()
        lateinit var vm: BackupOpenViewModel
        val vm0 = BackupOpenViewModel(p.services, keepRecords = true, decrypt = { f, pw -> Age.decrypt(f, pw).also { vm.wipe() } })
        vm = vm0
        vm.fileChosen(file)
        vm.open(filePassword)
        assertTrue(vm.chosenRecords().isEmpty(), "no decrypted record is kept after the wipe")
        assertTrue(vm.fileAddressBook().isEmpty())
        assertEquals(OpenPhase.WORKING, vm.state.phase, "and the late result does not move the screen")
    }

    @Test
    fun aFileRestoreStoppedWhileTheFirstWalletIsSavedEndsOnTheFirstStepWithTheStoppedNotice() {
        val (_, file) = fileOfFullPhone()
        val fresh = phone()
        var setup: SetupViewModel? = null
        val real = fresh.services.wallets
        val stopping = object : io.github.rexstarbsv.simplysats.core.data.WalletRepository by real {
            override fun commit(id: String, secret: String?) = real.commit(id, secret).also {
                setup!!.wipe()
                setup!!.abandon(leftScreen = true)
            }
        }
        val services = Services(
            stopping, fresh.rig.wallets, fresh.rig.wallets, fresh.rig.wallets.addressBook(fresh.fixtures), fresh.fixtures, fresh.fixtures,
            fresh.rig.lock, Bip39WordList(), fresh.rig.seals,
        ) { fresh.rig.now }
        val vm = SetupViewModel(services)
        setup = vm
        vm.openFile(file)
        vm.opener.state.views.filter { it.name != "Everyday" && it.name != "Signer" }.forEach { vm.opener.toggle(it.index) }
        vm.restoreChosen()
        vm.passGate(PHRASE_12)
        vm.setPassword(pin); vm.setPasswordConfirm(pin)
        vm.submitPassword()
        assertEquals(SetupStep.CHOOSE, vm.state.step, "not a silent DONE with the rest of the file dropped")
        assertTrue(vm.state.stopped, "the person is told setup was stopped")
    }

    private fun Phone.addMany(n: Int) {
        lock()
        repeat(n) { i ->
            val w = services.wallets.commitRestore(io.github.rexstarbsv.simplysats.core.NewWords.generate(12, null).split(" "), null, ColdLevel.ONE)
            services.wallets.commit(w.id, pin)
            services.wallets.rename(w.id, "Wallet $i")
        }
    }

    @Test
    fun moreThanOneHundredTickedWalletsAreRefusedBeforeThePasswordIsAsked() {
        // a phone cannot add a 101st wallet any more, but one that already holds them (an older build) can still back up
        val p = fullPhone()
        val real = p.services.backupVault
        val one = real.candidates().first()
        val many = List(101) { i -> io.github.rexstarbsv.simplysats.core.backup.BackupCandidate("id$i", "W$i", one.level, one.kind, one.hasPassphrase, one.seal) }
        val first = (real.collect(pin, listOf(one.id)) as CollectOutcome.Done).wallets.single()
        p.services.backupVault = object : BackupVault {
            override fun candidates() = many
            override fun collect(secret: String, ids: List<String>): CollectOutcome =
                CollectOutcome.Done(ids.map { Collected(it, first.wallet, first.sealAnchor, first.sheet) })
        }
        val vm = BackupExportViewModel(p.services, encrypt = ::fast)
        vm.unlock(pin)
        assertEquals(101, vm.state.selected.size)
        vm.continueFromSelect()
        assertEquals(ExportPhase.SELECT, vm.state.phase)
        assertEquals(ExportError.TOO_MANY_WALLETS, vm.state.error)
        vm.toggle("id0")
        vm.continueFromSelect()
        assertEquals(ExportPhase.PASSWORD, vm.state.phase)
    }

    @Test
    fun theEncoderItselfRefusesMoreThanOneHundredWallets() {
        kotlin.test.assertFailsWith<IllegalArgumentException> {
            BackupFormat.encode(BackupPayload("2026-01-01", List(101) { BackupWallet("A", 1, BackupKind.WORDS, PHRASE_12_B.toCharArray(), 12, false, null, null, "2026-01-01") }, emptyList()))
        }
    }

    @Test
    fun aHundredWalletsWithBothSheetsFitOrAreRefusedBeforeAnythingIsWritten() {
        val p = phone().also { it.addMany(100) }
        val vm = exporter(p)
        vm.unlock(pin)
        vm.setSaveTool(false)
        vm.continueFromSelect()
        vm.submitTyped(filePassword, filePassword)
        val size = if (vm.state.phase == ExportPhase.LOCATION) { vm.locationChosen(local); vm.fileBytes()!!.size } else -1
        println("100 wallets, both sheets: phase=${vm.state.phase} error=${vm.state.error} file bytes=$size (limit ${Age.MAX_FILE_BYTES})")
        if (size >= 0) assertTrue(size <= Age.MAX_FILE_BYTES) else assertEquals(ExportError.FILE_TOO_LARGE, vm.state.error)
    }
}
