// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.backup

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.Keygen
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
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import java.security.SecureRandom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A level 2 wallet in the backup file: its word count and 25th-word answer come back with it, and nothing secret goes in. */
class LevelTwoRestoreTest {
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

    private fun phone(sdk: Int = 34) = Phone(VaultRig(sdk)).also { assertEquals(null, it.services.lock.setSecret(LockKind.PIN, pin, forKeys = true)) }

    private fun Phone.addLevelTwo(name: String, words: String, pass: String?): String {
        val w = services.wallets.commitRestore(words.split(" "), pass, ColdLevel.TWO)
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

    private fun plainOf(file: ByteArray) = String(Age.decrypt(file, BackupPassword.bytes(filePassword)), Charsets.UTF_8)

    private fun SetupViewModel.openFile(file: ByteArray) {
        chooseFile()
        opener.fileChosen(file)
        opener.open(filePassword)
        assertEquals(OpenPhase.SHOWN, opener.state.phase, opener.state.error.toString())
    }

    /** The plain record of the file with one wallet's text changed, written again under the same password. */
    private fun changed(file: ByteArray, name: String, old: String, new: String): ByteArray {
        val plain = plainOf(file)
        val start = plain.indexOf("\"name\": \"$name\"")
        val end = plain.indexOf("\"created\"", start)
        val seg = plain.substring(start, end)
        assertTrue(seg.contains(old), "$old is not in $seg")
        return fast((plain.substring(0, start) + seg.replace(old, new) + plain.substring(end)).toByteArray(), BackupPassword.bytes(filePassword))
    }

    private fun xpubOf(p: Phone, title: String): String {
        val id = p.services.wallets.wallets().single { it.title == title }.id
        return p.rig.vault.meta(id)!!.xpub
    }

    private val shapes = listOf(
        Triple(PHRASE_12, null, 12), Triple(PHRASE_12, "moon", 12), Triple(PHRASE_24, null, 24), Triple(PHRASE_24, "river", 24),
    )

    @Test
    fun aLevelTwoWalletComesBackAsLevelTwoWithItsShapeItsXpubAndItsAddresses() {
        for ((words, pass, count) in shapes) {
            val src = phone()
            src.addLevelTwo("Paper", words, pass)
            val file = export(src)

            val plain = plainOf(file)
            assertTrue(plain.contains("\"word_count\": $count"), "the count is in the record")
            assertTrue(plain.contains("\"has_passphrase\": ${pass != null}"))
            assertTrue(words.split(" ").take(4).none { plain.contains("\"$it\"") }, "no word of the phrase is in a level 2 record")
            if (pass != null) assertFalse(plain.contains(pass), "the 25th word is not in the file")

            val fresh = phone()
            val setup = SetupViewModel(fresh.services)
            setup.openFile(file)
            val view = setup.opener.state.views.single()
            assertEquals(PaperShape(count, pass != null), view.paper)
            assertTrue(view.restorable)
            setup.restoreChosen()
            setup.setPassword(pin); setup.submitPassword()
            assertEquals(SetupStep.DONE, setup.state.step, setup.state.error.toString())
            assertTrue(setup.state.fileNoWordShape.isEmpty())

            val w = fresh.services.wallets.wallets().single()
            assertEquals(ColdLevel.TWO, w.level)
            assertFalse(w.watchOnly)
            assertEquals(count, w.wordCount)
            assertEquals(pass != null, w.hasPassphrase)
            assertEquals(src.services.wallets.wallets().single().seal, w.seal)

            val xpub = xpubOf(fresh, "Paper")
            assertEquals(xpubOf(src, "Paper"), xpub)
            assertEquals(Keygen.account(words, pass.orEmpty()).xpub(), xpub)
            for (i in 0..4) {
                assertEquals(
                    WatchOnly.receiveAddress(xpubOf(src, "Paper"), i.toLong(), Address.P2PKH_MAINNET),
                    WatchOnly.receiveAddress(xpub, i.toLong(), Address.P2PKH_MAINNET),
                )
            }

            val send = SendViewModel(fresh.services, SettingsViewModel(fresh.services))
            assertEquals(count, send.paperWordCount, "the paper spend shows that many word fields")
            assertEquals(pass != null, send.paperNeedsPassphrase, "and the 25th word field only when it is used")
        }
    }

    @Test
    fun theLevelTwoRecordHoldsOnlyTheCountAndTheBooleanAndALevelThreeRecordHoldsNeither() {
        val src = phone()
        src.addLevelTwo("Paper", PHRASE_12, "moon")
        src.addWatch("Signer", PHRASE_24)
        val p = BackupFormat.decode(Age.decrypt(export(src), BackupPassword.bytes(filePassword)))
        val paper = p.wallets.single { it.name == "Paper" }
        val signer = p.wallets.single { it.name == "Signer" }
        assertEquals(PaperShape(12, true), paper.paper)
        assertNull(signer.paper)
        assertEquals(BackupKind.WATCH, paper.kind)
        assertNull(paper.words)
        val text = String(BackupFormat.encode(p), Charsets.UTF_8)
        assertEquals(1, Regex("\"word_count\"").findAll(text).count())
        assertEquals(1, Regex("\"has_passphrase\"").findAll(text).count())
        p.wipe()
    }

    @Test
    fun anOldFileWithoutTheFieldsRestoresWatchOnlyWithTheNoteAndTheExistingWayToSetThem() {
        val src = phone()
        src.addLevelTwo("Paper", PHRASE_12, "moon")
        val file = changed(export(src), "Paper", ",\n      \"word_count\": 12,\n      \"has_passphrase\": true", "")

        val fresh = phone()
        val setup = SetupViewModel(fresh.services)
        setup.openFile(file)
        val view = setup.opener.state.views.single()
        assertNull(view.paper)
        assertTrue(view.restorable)
        setup.restoreChosen()
        setup.setPassword(pin); setup.submitPassword()
        assertEquals(SetupStep.DONE, setup.state.step)
        assertEquals(listOf("Paper"), setup.state.fileNoWordShape)
        val w = fresh.services.wallets.wallets().single()
        assertEquals(ColdLevel.THREE, w.level)
        assertTrue(w.watchOnly)
        setup.noShapeNoted()
        assertTrue(setup.state.fileNoWordShape.isEmpty())

        val xpub = xpubOf(fresh, "Paper")
        val change = ChangeLevelViewModel(fresh.services)
        assertTrue(change.available())
        assertEquals(listOf(LevelTarget.TWO), change.options())
        change.choose(LevelTarget.TWO)
        change.confirmReview()
        assertEquals(LevelStep.WORDS, change.state.step, "no signer proved the words, so they are typed")
        change.setWordCount(12); change.setUsesPassphrase(true)
        PHRASE_12.split(" ").forEachIndexed { i, w -> change.setWord(i, w) }
        change.setTypedPassphrase("moon")
        change.submitWords()
        assertEquals(LevelStep.SECRET, change.state.step, change.state.error.toString())
        change.setSecret(pin); change.confirm()
        assertEquals(LevelStep.DONE, change.state.step, change.state.error.toString())
        assertFalse(change.cameFromSigner)
        val now = fresh.services.wallets.wallets().single()
        assertEquals(ColdLevel.TWO, now.level)
        assertFalse(now.watchOnly)
        assertEquals(12, now.wordCount)
        assertTrue(now.hasPassphrase)
        assertEquals(xpub, xpubOf(fresh, "Paper"))
        assertEquals(w.seal, now.seal)
    }

    @Test
    fun aRecordWithBadFieldsIsRefusedPlainlyForThatWalletAndTheOthersRestore() {
        val src = phone()
        src.addLevelTwo("Paper", PHRASE_12_B, null)
        src.addLevelTwo("Zed", PHRASE_12, "moon")
        src.addWatch("Signer", PHRASE_24)
        val good = export(src)
        val damage = listOf(
            "\"word_count\": 12" to "\"word_count\": 13",
            "\"word_count\": 12" to "\"word_count\": \"12\"",
            "\"word_count\": 12" to "\"word_count\": 12.0",
            "\"word_count\": 12" to "\"word_count\": null",
            "\"word_count\": 12" to "\"word_count\": 0",
            "\"has_passphrase\": false" to "\"has_passphrase\": \"false\"",
            "\"has_passphrase\": false" to "\"has_passphrase\": 0",
            "\"has_passphrase\": false" to "\"has_passphrase\": null",
            ",\n      \"word_count\": 12" to "",
            ",\n      \"has_passphrase\": false" to "",
        )
        for ((old, new) in damage) {
            val fresh = phone()
            val setup = SetupViewModel(fresh.services)
            setup.openFile(changed(good, "Paper", old, new))
            val views = setup.opener.state.views
            val paper = views.single { it.name == "Paper" }
            assertEquals(SealState.BAD_SHAPE, paper.sealState, "$old -> $new")
            assertFalse(paper.restorable)
            assertFalse(paper.index in setup.opener.state.selected, "a refused wallet is never chosen")
            setup.opener.toggle(paper.index)
            assertFalse(paper.index in setup.opener.state.selected)
            assertTrue(views.filter { it.name != "Paper" }.all { it.restorable })
            setup.restoreChosen()
            setup.setPassword(pin); setup.submitPassword()
            assertEquals(SetupStep.DONE, setup.state.step, setup.state.error.toString())
            val here = fresh.services.wallets.wallets().sortedBy { it.title }
            assertEquals(listOf("Signer", "Zed"), here.map { it.title }, "$old -> $new")
            assertEquals(listOf(ColdLevel.THREE, ColdLevel.TWO), here.map { it.level })
            assertEquals(12, here.last().wordCount)
            assertTrue(here.last().hasPassphrase)
        }
    }

    @Test
    fun theFieldsOfALevelThreeRecordAreUnknownToTheReaderAndIgnored() {
        val src = phone()
        src.addWatch("Signer", PHRASE_24)
        val file = changed(export(src), "Signer", "\"kind\": \"watch\",", "\"kind\": \"watch\",\n      \"word_count\": \"x\",\n      \"has_passphrase\": 5,")
        val fresh = phone()
        val setup = SetupViewModel(fresh.services)
        setup.openFile(file)
        val view = setup.opener.state.views.single()
        assertTrue(view.restorable)
        assertNull(view.paper)
        setup.restoreChosen()
        assertEquals(ColdLevel.THREE, fresh.services.wallets.wallets().single().level)
        assertTrue(setup.state.fileNoWordShape.isEmpty(), "a level 3 record needs no note")
    }

    @Test
    fun aPhoneBeforeAndroid11RestoresALevelTwoRecordWithItsShape() {
        val src = phone()
        src.addLevelTwo("Paper", PHRASE_24, "river")
        val file = export(src)
        val old = phone(sdk = 29)
        val setup = SetupViewModel(old.services)
        setup.openFile(file)
        setup.restoreChosen()
        setup.setPassword(pin); setup.submitPassword()
        assertEquals(SetupStep.DONE, setup.state.step, setup.state.error.toString())
        val w = old.services.wallets.wallets().single()
        assertEquals(ColdLevel.TWO, w.level)
        assertEquals(24, w.wordCount)
        assertTrue(w.hasPassphrase)
    }

    @Test
    fun theWriterRefusesAShapeOnAnythingButALevelTwoWatchRecord() {
        val xpub = Keygen.account(PHRASE_12, "").xpub()
        fun wallet(level: Int, shape: PaperShape?, bad: Boolean = false) =
            BackupWallet("W", level, BackupKind.WATCH, null, 0, false, xpub, null, "2026-12-02", shape, bad)
        for (w in listOf(wallet(3, PaperShape(12, false)), wallet(2, PaperShape(13, false)), wallet(2, null, bad = true))) {
            val failed = try { BackupFormat.encode(BackupPayload("2026-12-02", listOf(w))); false } catch (e: IllegalArgumentException) { true }
            assertTrue(failed)
        }
        BackupFormat.encode(BackupPayload("2026-12-02", listOf(wallet(2, PaperShape(18, true))))).fill(0)
    }
}
