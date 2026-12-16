// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * State from one setup attempt must never reach the next one.
 *
 * The worst case this guards is a 25th word: carried into a later restore it saves a CORRECT phrase as
 * a wallet that needs a word its owner does not know was ever set, which is a wallet they can never
 * open again. The same leak carried the cold level and the typed words.
 */
class RestoreStateLeakTest {

    private class Env(val rig: VaultRig = VaultRig(34)) {
        val fixtures = FakeBackend(rig.seals, SampleWordList(), { rig.now }, 0, null) { rig.wallets.wallets() }
        val services = Services(
            rig.wallets, rig.wallets, rig.wallets, rig.wallets.addressBook(fixtures), fixtures, fixtures,
            rig.lock, Bip39WordList(), rig.seals,
        ) { rig.now }
        val setup = SetupViewModel(services)
        /** The phrases here are 12 words; the screen opens at 24. */
        fun type(words: List<String>) {
            setup.setWordCount(words.size)
            words.indices.forEach { setup.setWord(it, words[it]) }
        }
    }

    /** BIP39 as published, so the phrase is valid independently of [Bip39]. */
    private fun phrase(salt: Int): List<String> {
        val entropy = ByteArray(16) { ((it * 37 + salt * 11 + 5) and 0xff).toByte() }
        val bits = StringBuilder()
        entropy.forEach { bits.append((it.toInt() and 0xff).toString(2).padStart(8, '0')) }
        val hash = MessageDigest.getInstance("SHA-256").digest(entropy)
        bits.append(hash.joinToString("") { (it.toInt() and 0xff).toString(2).padStart(8, '0') }.substring(0, 4))
        return (0 until bits.length step 11).map { Bip39Wordlist.wordAt(bits.substring(it, it + 11).toInt(2)) }
    }

    @Test
    fun `a 25th word typed for a new wallet never reaches a later restore`() {
        val words = phrase(7)
        val e = Env()

        // A new wallet is started and a 25th word typed, then abandoned before any wallet is made.
        e.setup.chooseNew()
        e.setup.nextFromOptions()
        assertEquals(SetupStep.PASSPHRASE, e.setup.state.step)
        e.setup.setUsePassphrase(true)
        e.setup.setPassphrase("hunter2")
        e.setup.setPassphraseConfirm("hunter2")
        e.setup.back()
        e.setup.back()
        assertEquals(SetupStep.CHOOSE, e.setup.state.step)

        // Now a restore of a phrase whose wallet has NO 25th word.
        e.setup.chooseRestore()
        assertFalse(e.setup.state.usePassphrase, "the switch must not still be on")
        assertEquals("", e.setup.state.passphrase, "the 25th word must not still be loaded")

        e.type(words)
        e.setup.submitRestoreWords()
        assertEquals(SetupStep.RESTORE_SEAL, e.setup.state.step)

        // The seal shown must be the one for the words alone. If the stale 25th word were applied this
        // is a different wallet entirely, and the owner would never be able to open it again.
        val wanted = e.rig.seals.wallet(Keygen.account(words.joinToString(" ")).pubKey)
        assertEquals(wanted, e.setup.state.seal)
    }

    @Test
    fun `the seal for a stale 25th word is a different wallet, which is why it matters`() {
        val words = phrase(7).joinToString(" ")
        assertNotEquals(
            Keygen.account(words).xpub(),
            Keygen.account(words, "hunter2").xpub(),
            "if these were equal the leak would be harmless",
        )
    }

    @Test
    fun `starting a restore resets the cold level`() {
        val e = Env()
        e.setup.chooseRestore()
        e.setup.setLevel(ColdLevel.TWO)
        assertEquals(ColdLevel.TWO, e.setup.state.level)
        e.setup.back()
        e.setup.chooseRestore()
        assertEquals(ColdLevel.ONE, e.setup.state.level, "a level from an earlier attempt must not carry")
    }

    @Test
    fun `stepping back from the seal keeps the attempt, so one word can be fixed`() {
        val words = phrase(11)
        val e = Env()
        e.setup.chooseRestore()
        e.type(words)
        e.setup.submitRestoreWords()
        assertEquals(SetupStep.RESTORE_SEAL, e.setup.state.step)
        e.setup.back()
        assertEquals(SetupStep.RESTORE_WORDS, e.setup.state.step)
        assertEquals(words, e.setup.state.typed, "the words belong to the same attempt and must survive")
    }

    @Test
    fun `a word changed after the seal was shown does not change what is committed`() {
        val words = phrase(13)
        val e = Env()
        e.setup.chooseRestore()
        e.type(words)
        e.setup.submitRestoreWords()
        assertEquals(SetupStep.RESTORE_SEAL, e.setup.state.step)
        val shown = e.setup.state.seal

        // A keystroke still in flight when Next was tapped arrives now. It used to be committed.
        e.setup.setWord(11, "zoo")
        e.setup.confirmRestoreSeal()

        assertEquals(SetupStep.RESTORE_SCAN, e.setup.state.step, "the confirm must not throw or stall")
        val id = e.setup.state.walletId
        assertTrue(id != null, "a wallet must have been committed")
        assertEquals(
            shown,
            e.rig.seals.wallet(Keygen.account(words.joinToString(" ")).pubKey),
            "the committed wallet must be the one whose seal was confirmed",
        )
    }

    @Test
    fun `confirming with nothing sealed does not throw`() {
        val e = Env()
        e.setup.chooseRestore()
        e.setup.confirmRestoreSeal()
        assertEquals(SetupStep.RESTORE_WORDS, e.setup.state.step, "no crash, no silent advance")
    }

    @Test
    fun `the typed phrase kept for the commit is dropped when the user steps back or discards`() {
        val e = Env()
        e.setup.chooseRestore()
        e.type(phrase(11))
        e.setup.submitRestoreWords()
        assertEquals(SetupStep.RESTORE_SEAL, e.setup.state.step)
        assertTrue(e.setup.state.sealedTyped.isNotEmpty())
        e.setup.back()
        assertEquals(SetupStep.RESTORE_WORDS, e.setup.state.step)
        assertTrue(e.setup.state.sealedTyped.isEmpty(), "the words were told to be cleared or fixed, not kept")
        assertEquals(null, e.setup.state.sealedPassphrase)
    }

    @Test
    fun `the not on the list marker does not outlive the words it pointed at`() {
        val e = Env()
        e.setup.chooseRestore()
        e.type(phrase(11).toMutableList().also { it[2] = "zzzzz" })
        e.setup.submitRestoreWords()
        assertTrue(e.setup.state.unknownWords.isNotEmpty())
        e.setup.back()
        e.setup.confirmDiscard()
        assertEquals(SetupStep.CHOOSE, e.setup.state.step)
        assertTrue(e.setup.state.unknownWords.isEmpty(), "leaving the words clears the marker")
        e.setup.chooseRestore()
        assertTrue(e.setup.state.unknownWords.isEmpty(), "empty fields must not show not on the list")
    }

    @Test
    fun `a new wallets 25th word is gone from the setup state once the gate is passed`() {
        val words = phrase(7).joinToString(" ")
        val e = Env()
        e.rig.nextWords = { _, _ -> words }
        e.setup.chooseNew(); e.setup.nextFromOptions()
        e.setup.setUsePassphrase(true); e.setup.setPassphrase("hunter2"); e.setup.setPassphraseConfirm("hunter2")
        e.setup.nextFromPassphrase(); e.setup.nextFromWords()
        e.setup.setWordCount(12)
        words.split(" ").forEachIndexed { i, w -> e.setup.setWord(i, w) }
        e.setup.setTypedPassphrase("hunter2")
        e.setup.submitGate()
        assertEquals(SetupStep.PASSWORD, e.setup.state.step, e.setup.state.error.toString())
        assertEquals("", e.setup.state.passphrase)
        assertEquals("", e.setup.state.passphraseConfirm)
        assertEquals("", e.setup.state.typedPassphrase)
    }
}
