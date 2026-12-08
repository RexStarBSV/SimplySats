// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.vm.NEW_WORD_COUNTS
import io.github.rexstarbsv.simplysats.core.vm.RESTORE_WORD_COUNTS
import io.github.rexstarbsv.simplysats.core.vm.SetupError
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Restore from words takes 12, 15, 18, 21 and 24 words with the checksum checked for each. */
class RestoreWordCountsTest {
    private val pin = "4829150731"

    private class Env(val rig: VaultRig) {
        val fixtures = FakeBackend(rig.seals, SampleWordList(), { rig.now }, 0, null) { rig.wallets.wallets() }
        val services = Services(
            rig.wallets, rig.wallets, rig.wallets, rig.wallets.addressBook(fixtures), fixtures, fixtures,
            rig.lock, Bip39WordList(), rig.seals,
        ) { rig.now }
        val setup = SetupViewModel(services)
    }

    /** BIP 39 as published: entropy, then its first ENT/32 SHA-256 bits, cut into 11-bit indices. Independent of [Bip39]. */
    private fun mnemonicByTheRules(entropy: ByteArray): List<String> {
        val bits = StringBuilder()
        entropy.forEach { bits.append((it.toInt() and 0xff).toString(2).padStart(8, '0')) }
        val hash = MessageDigest.getInstance("SHA-256").digest(entropy)
        val cs = entropy.size * 8 / 32
        val hb = hash.joinToString("") { (it.toInt() and 0xff).toString(2).padStart(8, '0') }
        bits.append(hb.substring(0, cs))
        return (0 until bits.length step 11).map { Bip39Wordlist.wordAt(bits.substring(it, it + 11).toInt(2)) }
    }

    private fun entropyFor(words: Int, salt: Int): ByteArray = ByteArray(words * 11 * 32 / 33 / 8) { ((it * 37 + salt * 11 + 5) and 0xff).toByte() }

    private fun Env.typeWords(words: List<String>) = words.indices.forEach { setup.setWord(it, words[it]) }

    @Test
    fun theRulesGiveTheFiveLengthsAndTheOfficial18WordVector() {
        val official = mnemonicByTheRules(ByteArray(24))
        assertEquals(18, official.size)
        assertEquals("abandon ".repeat(17) + "agent", official.joinToString(" "))
        assertEquals(listOf(12, 15, 18, 21, 24), RESTORE_WORD_COUNTS.sorted())
        assertEquals(listOf(12, 24), NEW_WORD_COUNTS.sorted())
    }

    @Test
    fun everyLengthRestoresWithItsChecksumChecked() {
        for (n in RESTORE_WORD_COUNTS) {
            val words = mnemonicByTheRules(entropyFor(n, n))
            assertEquals(n, words.size)
            assertTrue(Bip39.isValidMnemonic(words.joinToString(" ")), "$n words")

            val e = Env(VaultRig(34))
            e.setup.chooseRestore()
            e.setup.setWordCount(n)
            assertEquals(n, e.setup.state.wordCount)
            assertEquals(n, e.setup.state.typed.size)

            // a wrong last word: the same words with another final word that breaks the checksum
            val broken = words.toMutableList()
            broken[n - 1] = (0 until 2048).map { Bip39Wordlist.wordAt(it) }
                .first { w -> w != words[n - 1] && !Bip39.isValidMnemonic((words.dropLast(1) + w).joinToString(" ")) }
            e.typeWords(broken)
            e.setup.submitRestoreWords()
            assertEquals(SetupError.WORDS_INVALID, e.setup.state.error, "$n words, bad checksum")
            assertEquals(SetupStep.RESTORE_WORDS, e.setup.state.step)

            e.typeWords(words)
            e.setup.submitRestoreWords()
            assertEquals(SetupStep.RESTORE_SEAL, e.setup.state.step, "$n words")
            assertEquals(e.rig.seals.wallet(Keygen.account(words.joinToString(" ")).pubKey), e.setup.state.seal)
            e.setup.confirmRestoreSeal(); repeat(5) { e.setup.tickScan() }; e.setup.finishScan()
            e.setup.setPassword(pin); e.setup.setPasswordConfirm(pin); e.setup.submitPassword()
            assertTrue(e.setup.finished, "$n words")
            assertEquals(n, e.rig.vault.meta(e.setup.state.walletId!!)!!.wordCount)
        }
    }

    @Test
    fun aShortOrOddCountIsNotAccepted() {
        val e = Env(VaultRig(34))
        e.setup.chooseRestore()
        for (n in listOf(0, 9, 13, 14, 16, 22, 25, 27)) {
            e.setup.setWordCount(n)
            assertEquals(24, e.setup.state.wordCount, "$n")
        }
        val twelve = mnemonicByTheRules(entropyFor(12, 1))
        assertFalse(Bip39.isValidMnemonic(twelve.dropLast(1).joinToString(" ")))
    }

    @Test
    fun newWalletsStayAt24Or12() {
        val e = Env(VaultRig(34))
        e.setup.chooseNew()
        assertEquals(24, e.setup.state.wordCount)
        for (n in listOf(15, 18, 21)) {
            e.setup.setWordCount(n)
            assertEquals(24, e.setup.state.wordCount, "$n")
        }
        e.setup.setWordCount(12)
        assertEquals(12, e.setup.state.wordCount)
    }
}
