// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.vm.Discard
import io.github.rexstarbsv.simplysats.core.vm.NEW_WORD_COUNTS
import io.github.rexstarbsv.simplysats.core.vm.SetupError
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Nothing typed is destroyed without being asked.
 *
 * Four controls used to do it silently, and not one of them looks destructive: re-selecting the level
 * already chosen, changing level, stepping back from the words, and the system Back gesture at a step
 * whose top bar shows no arrow. Each of them threw away a phrase somebody was reading off paper.
 */
class RestoreNotDestroyedTest {

    private class Env(val rig: VaultRig = VaultRig(34)) {
        val fixtures = FakeBackend(rig.seals, SampleWordList(), { rig.now }, 0, null) { rig.wallets.wallets() }
        val services = Services(
            rig.wallets, rig.wallets, rig.wallets, rig.wallets.addressBook(fixtures), fixtures, fixtures,
            rig.lock, Bip39WordList(), rig.seals,
        ) { rig.now }
        val setup = SetupViewModel(services)
        fun type(words: List<String>) {
            setup.setWordCount(words.size)
            words.indices.forEach { setup.setWord(it, words[it]) }
        }
    }

    private fun phrase(salt: Int): List<String> {
        val entropy = ByteArray(16) { ((it * 37 + salt * 11 + 5) and 0xff).toByte() }
        val bits = StringBuilder()
        entropy.forEach { bits.append((it.toInt() and 0xff).toString(2).padStart(8, '0')) }
        val hash = MessageDigest.getInstance("SHA-256").digest(entropy)
        bits.append(hash.joinToString("") { (it.toInt() and 0xff).toString(2).padStart(8, '0') }.substring(0, 4))
        return (0 until bits.length step 11).map { Bip39Wordlist.wordAt(bits.substring(it, it + 11).toInt(2)) }
    }

    // ---- B3 ---------------------------------------------------------------------------------

    @Test
    fun `re-selecting the level already chosen destroys nothing and asks nothing`() {
        // The whole row is the click target and Material3 fires onClick on an already-selected radio.
        val words = phrase(3)
        val e = Env()
        e.setup.chooseRestore()
        e.setup.setLevel(ColdLevel.TWO)
        e.type(words)
        assertEquals(words, e.setup.state.typed)

        e.setup.setLevel(ColdLevel.TWO)

        assertNull(e.setup.state.pendingDiscard, "a no-op re-tap must not even ask")
        assertEquals(words, e.setup.state.typed, "a no-op re-tap must not clear anything")
    }

    @Test
    fun `a real level change asks first and keeps the words until agreed`() {
        val words = phrase(4)
        val e = Env()
        e.setup.chooseRestore()
        e.type(words)

        e.setup.setLevel(ColdLevel.TWO)
        assertEquals(Discard.ChangeLevel(ColdLevel.TWO), e.setup.state.pendingDiscard)
        assertEquals(words, e.setup.state.typed, "nothing goes until the user agrees")

        e.setup.cancelDiscard()
        assertNull(e.setup.state.pendingDiscard)
        assertEquals(words, e.setup.state.typed, "saying no keeps every word")
        assertEquals(ColdLevel.ONE, e.setup.state.level, "and does not change the level either")

        e.setup.setLevel(ColdLevel.TWO)
        e.setup.confirmDiscard()
        assertEquals(ColdLevel.TWO, e.setup.state.level)
        assertTrue(e.setup.state.typed.all { it.isEmpty() }, "agreeing does clear them")
    }

    @Test
    fun `a level change with nothing typed just happens`() {
        val e = Env()
        e.setup.chooseRestore()
        e.setup.setLevel(ColdLevel.TWO)
        assertNull(e.setup.state.pendingDiscard, "there is nothing to lose, so nothing to ask")
        assertEquals(ColdLevel.TWO, e.setup.state.level)
    }

    // ---- B8 ---------------------------------------------------------------------------------

    @Test
    fun `back from the typed words asks first`() {
        val words = phrase(5)
        val e = Env()
        e.setup.chooseRestore()
        e.type(words)

        assertTrue(e.setup.back(), "back is handled, not passed up")
        assertEquals(Discard.BackFromWords, e.setup.state.pendingDiscard)
        assertEquals(SetupStep.RESTORE_WORDS, e.setup.state.step, "still on the words until agreed")
        assertEquals(words, e.setup.state.typed)

        e.setup.confirmDiscard()
        assertEquals(SetupStep.CHOOSE, e.setup.state.step)
    }

    @Test
    fun `back with nothing typed leaves at once`() {
        val e = Env()
        e.setup.chooseRestore()
        assertTrue(e.setup.back())
        assertNull(e.setup.state.pendingDiscard)
        assertEquals(SetupStep.CHOOSE, e.setup.state.step)
    }

    @Test
    fun `back while the question is up answers no`() {
        val words = phrase(6)
        val e = Env()
        e.setup.chooseRestore()
        e.type(words)
        e.setup.back()
        assertNotNull(e.setup.state.pendingDiscard)

        assertTrue(e.setup.back(), "the gesture dismisses the question")
        assertNull(e.setup.state.pendingDiscard)
        assertEquals(words, e.setup.state.typed, "and keeps the words")
    }

    // ---- B5 ---------------------------------------------------------------------------------

    @Test
    fun `back at the scan and lock steps asks instead of closing the app`() {
        // These three steps show no back arrow, so the gesture is the only way out and used to return
        // false, which the host reads as "leave setup" and on a first run closes the app outright.
        for (step in listOf(SetupStep.RESTORE_SCAN, SetupStep.PASSWORD, SetupStep.STRENGTHEN)) {
            val words = phrase(8)
            val e = Env()
            e.setup.chooseRestore()
            e.type(words)
            e.setup.submitRestoreWords()
            e.setup.confirmRestoreSeal()
            if (step != SetupStep.RESTORE_SCAN) {
                repeat(5) { e.setup.tickScan() }
                e.setup.finishScan()
            }
            if (e.setup.state.step != step) continue

            assertTrue(e.setup.back(), "$step: back must be handled, not passed up to close the app")
            assertEquals(Discard.LeaveSetup, e.setup.state.pendingDiscard, "$step")
            assertEquals(step, e.setup.state.step, "$step: nothing happens until the user agrees")

            e.setup.cancelDiscard()
            assertEquals(step, e.setup.state.step, "$step: saying no stays exactly where it was")
        }
    }

    // ---- B6 ---------------------------------------------------------------------------------

    @Test
    fun `a restore word count never reaches the new wallet screen`() {
        // 15, 18 and 21 are restore-only. Carried into the options screen, diceNeeded threw inside
        // composition with no uncaught handler anywhere, and the process died. Three taps from cold.
        for (n in listOf(15, 18, 21)) {
            val e = Env()
            e.setup.chooseRestore()
            e.setup.setWordCount(n)
            assertEquals(n, e.setup.state.wordCount)
            e.setup.back()
            e.setup.chooseNew()
            assertTrue(e.setup.state.wordCount in NEW_WORD_COUNTS, "$n words reached the new wallet screen")
            e.setup.state.diceNeeded  // the call that used to throw
        }
    }

    @Test
    fun `import from SimplyCash gets the same guard`() {
        val e = Env()
        e.setup.chooseRestore()
        e.setup.setWordCount(18)
        e.setup.back()
        e.setup.chooseImport()
        assertTrue(e.setup.state.wordCount in NEW_WORD_COUNTS)
        e.setup.state.diceNeeded
    }

    @Test
    fun `a new wallet count of 24 or 12 is left alone`() {
        for (n in NEW_WORD_COUNTS) {
            val e = Env()
            e.setup.chooseRestore()
            e.setup.setWordCount(n)
            e.setup.back()
            e.setup.chooseNew()
            assertEquals(n, e.setup.state.wordCount, "a count a new wallet can use must survive")
        }
    }

    // ---- B4 ---------------------------------------------------------------------------------

    @Test
    fun `a phone that cannot hold keys says so before a word is typed`() {
        val e = Env()
        e.setup.chooseRestore()
        assertEquals(!e.services.wallets.mayHoldKeys(), e.setup.state.keysRefusedHere)
        assertTrue(e.setup.state.typed.all { it.isEmpty() }, "and says it with nothing typed yet")
    }

    // ---- C6 ---------------------------------------------------------------------------------

    @Test
    fun `at the gate a wrong 25th word is not reported as wrong words`() {
        // verify() returns ONE false for a failing checksum, for another wallet's valid words, and for
        // a wrong 25th word. All three said "those words do not match this wallet", so somebody whose
        // 24 words were all correct re-checked 24 correct words. The test has to prove the SECOND
        // derivation is what separates them, not merely that something was refused.
        val e = Env()
        e.setup.chooseNew()
        e.setup.nextFromOptions()
        e.setup.setUsePassphrase(true)
        e.setup.setPassphrase("correct horse")
        e.setup.setPassphraseConfirm("correct horse")
        e.setup.nextFromPassphrase()
        e.setup.nextFromWords()
        val shown = e.setup.state.shownWords
        assertTrue(shown.isNotEmpty(), "the gate needs the wallet's own words")

        // right words, wrong 25th word
        shown.indices.forEach { e.setup.setWord(it, shown[it]) }
        e.setup.setTypedPassphrase("correct hose")
        e.setup.submitGate()
        assertEquals(SetupError.GATE_PASSPHRASE_WRONG, e.setup.state.error, "the words are right; say so")

        // wrong words: still the generic mismatch, because the words alone do not match either
        e.setup.setWord(0, if (shown[0] == "zoo") "zone" else "zoo")
        e.setup.setTypedPassphrase("correct horse")
        e.setup.submitGate()
        assertEquals(SetupError.MISMATCH, e.setup.state.error, "wrong words are still wrong words")
    }

    @Test
    fun `the refusal follows the level, since level 2 can restore where level 1 cannot`() {
        val e = Env()
        e.setup.chooseRestore()
        e.setup.setLevel(ColdLevel.TWO)
        assertFalse(e.setup.state.keysRefusedHere, "level 2 holds no keys, so it is never refused")
    }
}
