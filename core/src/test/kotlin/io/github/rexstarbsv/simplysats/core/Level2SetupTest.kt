// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.radio.FakeRadios
import io.github.rexstarbsv.simplysats.core.radio.Radio
import io.github.rexstarbsv.simplysats.core.radio.RadioReading
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vm.SetupError
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Level 2 setup and restore: every radio checked at every step that shows or takes words, and only the xpub stored. */
class Level2SetupTest {
    private val pin = "4829150731"

    private class Env(val rig: VaultRig, val radios: FakeRadios) {
        val fixtures = FakeBackend(rig.seals, SampleWordList(), { rig.now }, 0, null) { rig.wallets.wallets() }
        val services = Services(
            rig.wallets, rig.wallets, rig.wallets, rig.wallets.addressBook(fixtures), fixtures, fixtures,
            rig.lock, Bip39WordList(), rig.seals,
        ) { rig.now }.also { it.radios = radios }
        val setup = SetupViewModel(services)
    }

    private fun env(sdk: Int = 34) = Env(VaultRig(sdk), FakeRadios())

    private val radiosOn = mapOf<String, (FakeRadios) -> Unit>(
        "flight mode off" to { it.set(flightMode = false) },
        "wifi" to { it.set(wifi = true) },
        "bluetooth" to { it.set(bluetooth = true) },
        "nfc" to { it.set(nfcPresent = true, nfc = true) },
    )

    private fun FakeRadios.allOff() = set(flightMode = true, wifi = false, bluetooth = false, nfcPresent = true, nfc = false)

    private fun Env.type(words: String) = words.split(" ").forEachIndexed { i, w -> setup.setWord(i, w) }

    private fun Env.newToOptions(words: String) {
        rig.nextWords = { _, _ -> words }
        setup.chooseNew()
        setup.setLevel(ColdLevel.TWO)
    }

    private fun Env.finishLock() {
        assertEquals(SetupStep.PASSWORD, setup.state.step)
        setup.setPassword(pin); setup.setPasswordConfirm(pin)
        setup.submitPassword()
        assertTrue(setup.finished, "ended at ${setup.state.step} with ${setup.state.error}")
    }

    @Test
    fun `a radio on stops a new level 2 wallet at every step that shows or takes words`() {
        for ((name, turnOn) in radiosOn) {
            val e = env()
            e.radios.allOff()
            e.newToOptions(PHRASE_12)

            // options: Next refuses
            turnOn(e.radios)
            e.setup.nextFromOptions()
            assertEquals(SetupStep.NEW_OPTIONS, e.setup.state.step, name)
            assertEquals(SetupError.RADIOS_ON, e.setup.state.error, name)
            e.radios.allOff()
            e.setup.nextFromOptions()
            assertEquals(SetupStep.PASSPHRASE, e.setup.state.step, name)

            // the 25th word step
            turnOn(e.radios)
            e.setup.radioTick()
            assertTrue(e.setup.state.covered, "$name: covered at the passphrase step")
            e.setup.nextFromPassphrase()
            assertEquals(SetupStep.PASSPHRASE, e.setup.state.step, name)
            assertEquals(SetupError.RADIOS_ON, e.setup.state.error, name)
            e.radios.allOff()
            e.setup.radioTick()
            assertFalse(e.setup.state.covered)
            e.setup.nextFromPassphrase()
            assertEquals(SetupStep.WORDS, e.setup.state.step, name)
            assertEquals(12, e.setup.state.shownWords.size)

            // the words screen is covered and the flow pauses
            turnOn(e.radios)
            e.setup.radioTick()
            assertTrue(e.setup.state.covered, "$name: covered at the words")
            e.setup.nextFromWords()
            assertEquals(SetupStep.WORDS, e.setup.state.step, name)
            e.radios.allOff()
            e.setup.radioTick()
            assertFalse(e.setup.state.covered)
            e.setup.nextFromWords()
            assertEquals(SetupStep.GATE, e.setup.state.step, name)

            // the gate
            e.type(PHRASE_12)
            turnOn(e.radios)
            e.setup.radioTick()
            assertTrue(e.setup.state.covered, "$name: covered at the gate")
            e.setup.submitGate()
            assertEquals(SetupStep.GATE, e.setup.state.step, name)
            assertEquals(SetupError.RADIOS_ON, e.setup.state.error, name)
            assertTrue(e.rig.wallets.wallets().none { it.backupPassed }, "nothing passed the gate while a radio was on")
            e.radios.allOff()
            e.setup.submitGate()
            assertEquals(SetupStep.PASSWORD, e.setup.state.step, name)

            // after the words are wiped the radios may come back, and the wallet is saved
            turnOn(e.radios)
            e.setup.radioTick()
            assertFalse(e.setup.state.covered)
            assertTrue(e.setup.state.radiosMayComeBack)
            e.finishLock()
            val w = e.services.wallets.wallets().single()
            assertEquals(ColdLevel.TWO, w.level)
        }
    }

    @Test
    fun `a radio on stops a level 2 restore at the typed words and at the seal`() {
        for ((name, turnOn) in radiosOn) {
            val e = env()
            e.radios.allOff()
            e.setup.chooseRestore()
            e.setup.setLevel(ColdLevel.TWO)
            e.setup.setWordCount(12)
            e.type(PHRASE_12)
            turnOn(e.radios)
            e.setup.radioTick()
            assertTrue(e.setup.state.covered, "$name: covered while typing")
            e.setup.submitRestoreWords()
            assertEquals(SetupStep.RESTORE_WORDS, e.setup.state.step, name)
            assertEquals(SetupError.RADIOS_ON, e.setup.state.error, name)
            e.radios.allOff()
            e.setup.submitRestoreWords()
            assertEquals(SetupStep.RESTORE_SEAL, e.setup.state.step, name)

            turnOn(e.radios)
            e.setup.radioTick()
            assertTrue(e.setup.state.covered, "$name: covered at the seal")
            e.setup.confirmRestoreSeal()
            assertEquals(SetupStep.RESTORE_SEAL, e.setup.state.step, name)
            assertEquals(SetupError.RADIOS_ON, e.setup.state.error, name)
            e.radios.allOff()
            e.setup.confirmRestoreSeal()
            assertEquals(SetupStep.RESTORE_SCAN, e.setup.state.step, name)
            assertTrue(e.setup.state.typed.isEmpty(), "the typed words are gone from the state")
            // the scan needs the network: the radios may come back now
            turnOn(e.radios)
            e.setup.radioTick()
            assertTrue(e.setup.state.radiosMayComeBack)
            assertFalse(e.setup.state.covered)
        }
    }

    @Test
    fun `typing words at level 1 or choosing level 2 after typing with a radio on is not trusted`() {
        val e = env()
        e.radios.set(wifi = true)
        e.setup.chooseRestore()
        e.setup.setWordCount(12)
        e.type(PHRASE_12)
        e.setup.setLevel(ColdLevel.TWO)
        // The drop is now asked about first, because the same control fired it on a no-op re-tap and
        // blanked everything silently (sweep finding B3). Agreeing still drops them.
        assertTrue(e.setup.state.typed.any { it.isNotEmpty() }, "nothing goes before the user agrees")
        e.setup.confirmDiscard()
        assertTrue(e.setup.state.typed.all { it.isEmpty() }, "words typed before level 2 was chosen are dropped")
        // level 1 has no radio rule
        val e1 = env()
        e1.radios.set(wifi = true)
        e1.newToOptions(PHRASE_12)
        e1.setup.setLevel(ColdLevel.ONE)
        e1.setup.nextFromOptions()
        assertEquals(SetupStep.PASSPHRASE, e1.setup.state.step)
    }

    private fun readInner(e: Env, id: String): String {
        val env = JsonReader.parseObject(String(e.rig.files.read("wallets/$id/wallet.json")!!, Charsets.UTF_8), 100_000)
        val key = assertNotNull(e.rig.keys.get("${Vault.WALLET_ALIAS_PREFIX}$id"))
        val sealed = SealedFile.Sealed(Base64.getDecoder().decode(env["iv"] as String), Base64.getDecoder().decode(env["ct"] as String))
        return String(SealedFile.open(key, "wallet-$id.json", sealed), Charsets.UTF_8)
    }

    private fun secretsOf(phrase: String, pass: String): List<ByteArray> {
        val master = Bip32.fromSeed(Bip39.seed(phrase, pass))
        val account = Keygen.account(phrase, pass)
        val seed = Bip39.seed(phrase, pass)
        val entropy = Bip39.mnemonicToEntropy(phrase)
        val priv = account.privKey!!.toByteArray().let { b -> ByteArray(32).also { b.takeLast(32).toByteArray().copyInto(it, 32 - minOf(32, b.size)) } }
        val masterPriv = master.privKey!!.toByteArray().let { b -> ByteArray(32).also { b.takeLast(32).toByteArray().copyInto(it, 32 - minOf(32, b.size)) } }
        val all = mutableListOf(phrase.toByteArray(), seed, entropy, priv, masterPriv, account.xprv().toByteArray(), master.xprv().toByteArray())
        if (pass.isNotEmpty()) all += pass.toByteArray()
        for (b in listOf(seed, entropy, priv, masterPriv)) {
            all += Hex.encode(b).toByteArray()
            all += Base64.getEncoder().encode(b)
        }
        // every single word too, in a form that cannot be the word of a JSON key: a run of two words
        phrase.split(" ").windowed(2).forEach { all += it.joinToString(" ").toByteArray() }
        return all
    }

    private fun contains(hay: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty() || needle.size > hay.size) return false
        outer@ for (i in 0..hay.size - needle.size) {
            for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
            return true
        }
        return false
    }

    private fun assertOnlyTheXpub(e: Env, id: String, phrase: String, pass: String) {
        val dir = "wallets/$id"
        assertEquals(listOf("wallet.json"), e.rig.files.names(dir), "the wallet folder holds one file")
        assertFalse(SeedPresence.seedIsPresent(e.rig.files.names(dir), null), "no seed file")
        val inner = readInner(e, id)
        val fields = JsonReader.parseObject(inner, 100_000)
        assertEquals(setOf("v", "id", "name", "level", "watch", "xpub", "pub", "words", "bit25", "created"), fields.keys)
        assertEquals(2L, fields["level"])
        assertEquals(Keygen.account(phrase, pass).xpub(), fields["xpub"])
        // nothing secret in any file of the vault, in the decrypted wallet file, or in the key store's names
        val everything = e.rig.files.map.values.toList() + inner.toByteArray()
        for (needle in secretsOf(phrase, pass)) {
            assertTrue(everything.none { contains(it, needle) }, "a secret of ${needle.size} bytes is on disk")
        }
        assertEquals(setOf("${Vault.WALLET_ALIAS_PREFIX}$id"), e.rig.keys.keys.keys.filter { it.startsWith(Vault.WALLET_ALIAS_PREFIX) }.toSet())
    }

    @Test
    fun `a new level 2 wallet stores the xpub and nothing else, with and without a 25th word`() {
        for (pass in listOf("", "correct horse battery")) {
            val e = env()
            e.radios.allOff()
            e.newToOptions(PHRASE_24)
            if (pass.isNotEmpty()) { e.setup.setUsePassphrase(true); e.setup.setPassphrase(pass); e.setup.setPassphraseConfirm(pass) }
            e.setup.nextFromOptions(); e.setup.nextFromPassphrase(); e.setup.nextFromWords()
            e.type(PHRASE_24)
            if (pass.isNotEmpty()) e.setup.setTypedPassphrase(pass)
            e.setup.submitGate()
            e.finishLock()
            val w = e.services.wallets.wallets().single()
            assertEquals(ColdLevel.TWO, w.level)
            assertEquals(pass.isNotEmpty(), w.hasPassphrase)
            assertEquals(24, w.wordCount)
            assertEquals(e.rig.seals.wallet(Keygen.account(PHRASE_24, pass).pubKey), w.seal)
            assertOnlyTheXpub(e, w.id, PHRASE_24, pass)
            assertTrue(e.rig.wallets.words(w.id) == null, "the repository holds no words for it")
        }
    }

    @Test
    fun `the words are dropped from the pending wallet the moment the gate passes`() {
        val e = env()
        e.radios.allOff()
        e.newToOptions(PHRASE_12)
        e.setup.nextFromOptions(); e.setup.nextFromPassphrase(); e.setup.nextFromWords()
        val id = e.setup.state.walletId!!
        assertNotNull(e.rig.wallets.words(id))
        e.type(PHRASE_12)
        e.setup.submitGate()
        assertEquals(null, e.rig.wallets.words(id))
        assertEquals(emptyList(), e.setup.state.shownWords)
        assertEquals(emptyList(), e.setup.state.typed)
    }

    @Test
    fun `a level 2 restore from typed words keeps the xpub only`() {
        for (pass in listOf("", "an exact 25th word")) {
            val e = env()
            e.radios.allOff()
            e.setup.chooseRestore()
            e.setup.setLevel(ColdLevel.TWO)
            e.setup.setWordCount(24)
            e.type(PHRASE_24)
            if (pass.isNotEmpty()) { e.setup.setUsePassphrase(true); e.setup.setPassphrase(pass); e.setup.setPassphraseConfirm(pass) }
            e.setup.submitRestoreWords()
            assertEquals(SetupStep.RESTORE_SEAL, e.setup.state.step)
            e.setup.confirmRestoreSeal()
            assertEquals(SetupStep.RESTORE_SCAN, e.setup.state.step)
            assertEquals("", e.setup.state.passphrase)
            e.setup.finishScan()
            // no scan ran in this fake, so go on as "keep the wallet"
            e.setup.continueAnyway()
            if (!e.setup.finished) { e.setup.tickScan(); repeat(5) { e.setup.tickScan() }; e.setup.finishScan() }
            e.finishLock()
            val w = e.services.wallets.wallets().single()
            assertEquals(ColdLevel.TWO, w.level)
            assertOnlyTheXpub(e, w.id, PHRASE_24, pass)
        }
    }

    @Test
    fun `keeping a restored wallet whose scan did not finish schedules the two-operator check for the next online moment`() {
        val e = env()
        e.radios.allOff()
        val deferred = ArrayList<String>()
        val view = object : io.github.rexstarbsv.simplysats.core.data.LedgerView {
            override fun status(walletId: String) = io.github.rexstarbsv.simplysats.core.data.LedgerStatus(io.github.rexstarbsv.simplysats.core.ledger.Notice.INCOMPLETE, null, false)
            override fun refresh(walletId: String) {}
            override fun restore(walletId: String) {}
            override fun deferRestore(walletId: String) { deferred += walletId }
        }
        val setup = SetupViewModel(e.services.withLedger(view))
        setup.chooseRestore()
        setup.setLevel(ColdLevel.TWO)
        setup.setWordCount(24)
        PHRASE_24.split(" ").forEachIndexed { i, w -> setup.setWord(i, w) }
        setup.submitRestoreWords()
        setup.confirmRestoreSeal()
        val id = setup.state.walletId!!
        repeat(5) { setup.tickScan() }
        assertTrue(deferred.isEmpty())
        setup.continueAnyway()
        assertEquals(listOf(id), deferred)
    }

    @Test
    fun `an old phone is warned and level 2 still works there`() {
        val e = env(sdk = 28)
        e.radios.allOff()
        assertTrue(e.setup.oldPhoneWarning)
        e.newToOptions(PHRASE_12)
        e.setup.nextFromOptions(); e.setup.nextFromPassphrase(); e.setup.nextFromWords()
        e.type(PHRASE_12)
        e.setup.submitGate()
        e.finishLock()
        assertEquals(ColdLevel.TWO, e.services.wallets.wallets().single().level)
        // the reading itself: every kind of radio is named
        assertEquals(setOf(Radio.MOBILE, Radio.WIFI, Radio.BLUETOOTH, Radio.NFC), RadioReading(false, true, true, true, true).on().toSet())
        assertTrue(RadioReading(true, false, false, nfcPresent = true, nfcOn = false).quiet)
        assertTrue(RadioReading(true, false, false, nfcPresent = false, nfcOn = true).quiet, "a phone without NFC has no NFC to switch off")
    }
}
