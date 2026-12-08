// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.fuzz

import io.github.rexstarbsv.simplysats.core.Bip39
import io.github.rexstarbsv.simplysats.core.Bip39Word
import io.github.rexstarbsv.simplysats.core.DiceOnly
import io.github.rexstarbsv.simplysats.core.Keygen
import io.github.rexstarbsv.simplysats.core.NewWords
import java.text.Normalizer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Target 13: recovery words and the 25th word. Word lists as typed, the typed-words check of a level 2 wallet, the passphrase
 * normalisation and the dice rule. A refusal or a correct value, never another crash, and a round trip wherever one is defined.
 */
class SeedWordsFuzzTest {
    private val entropy12 = ByteArray(16) { (it * 7 + 3).toByte() }
    private val entropy24 = ByteArray(32) { (it * 11 + 5).toByte() }
    private val phrase12 = Bip39.entropyToMnemonic(entropy12)
    private val phrase24 = Bip39.entropyToMnemonic(entropy24)
    private val abandon = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"

    private val corpus = listOf(
        phrase12, phrase24, abandon, phrase12.uppercase(), "  $phrase12  ", phrase12.replace(' ', '\n'), phrase12.replace(" ", "  \t "),
        phrase24.split(' ').take(23).joinToString(" "), phrase12 + " zoo", "", " ", "abandon", "zoo ".repeat(12), "zoo ".repeat(11) + "wrong",
        "ａｂａｎｄｏｎ ".repeat(11) + "ａｂｏｕｔ", "abandon ".repeat(11) + "about", "ábandon ".repeat(11) + "about", "ß", "İ ".repeat(12),
        phrase12.split(' ').reversed().joinToString(" "), phrase24.split(' ').take(15).joinToString(" "),
    ).map { it.toByteArray(Charsets.UTF_8) }

    private fun text(b: ByteArray) = String(b, Charsets.UTF_8)

    /** The pure words check: the phrase as typed is valid or not, and a valid one round-trips through its entropy. */
    @Test
    fun `typed words are refused or a valid phrase that round-trips through its entropy`() {
        val s = FuzzKit.campaign("seed-words", corpus, maxLen = 600) { input, stats ->
            val t = text(input)
            val words = Bip39.normalizeWords(t)
            assertTrue(words.all { it.isNotEmpty() && !Regex("\\s").containsMatchIn(it) }, "normalised words")
            assertEquals(words, Bip39.normalizeWords(words.joinToString(" ")), "normalisation is stable")
            val valid = Bip39.isValidMnemonic(t)
            val entropy = try {
                Bip39.mnemonicToEntropy(t)
            } catch (e: IllegalArgumentException) {
                null
            }
            assertEquals(valid, entropy != null, "isValidMnemonic and mnemonicToEntropy disagree")
            if (entropy != null) {
                stats.accepted++
                assertTrue(entropy.size in setOf(16, 20, 24, 28, 32))
                assertEquals(words.joinToString(" "), Bip39.entropyToMnemonic(entropy), "round trip")
                assertTrue(Bip39.isValidGeneralised(words), "a standard phrase is a generalised one")
            } else stats.refused++
            val general = Bip39.isValidGeneralised(words)
            if (words.size in setOf(12, 15, 18, 21, 24)) assertEquals(valid, general, "same rule at the standard lengths")
            if (words.size % 3 != 0 || words.size < 12) assertFalse(general, "a length that is not a multiple of three from 12")
        }
        assertTrue(s.accepted > 0 && s.refused > 0, s.toString())
    }

    /** What the vault does for a typed level 2 check, on the pure parts: the typed words give the wallet's key or are refused. */
    @Test
    fun `the typed words of a level 2 check match only the very same words`() {
        val known = mapOf(phrase12 to Keygen.account(phrase12, "").pubKey, phrase24 to Keygen.account(phrase24, "").pubKey)
        val s = FuzzKit.campaign("seed-level2-check", corpus, maxLen = 600, weight = 10) { input, stats ->
            val t = text(input)
            val normalized = Bip39.normalizeWords(t).joinToString(" ").takeIf { Bip39.isValidMnemonic(it) }
            if (normalized == null) {
                stats.refused++
                return@campaign
            }
            val pub = Keygen.account(normalized, "").pubKey
            stats.accepted++
            for ((phrase, key) in known) {
                assertEquals(phrase == normalized, key.contentEquals(pub), "typed words and a wallet's key: same words iff same key")
            }
            // another 25th word is another wallet, with no error
            assertFalse(Keygen.account(normalized, "x").pubKey.contentEquals(pub))
        }
        assertTrue(s.accepted > 0 && s.refused > 0, s.toString())
    }

    @Test
    fun `a passphrase is normalised the same whichever form it was typed in`() {
        val passCorpus = listOf("", " ", "x", "Å", "é", "ｅ", "ﬁ", "한국어", "pass word", " pass", "pass ", "\u0000", "😀", "ẛ̣", "①", "Ⅷ").map { it.toByteArray(Charsets.UTF_8) }
        val s = FuzzKit.campaign("seed-passphrase", passCorpus, maxLen = 200, weight = 20) { input, stats ->
            val p = text(input)
            val seed = Bip39.seed(abandon, p)
            assertEquals(64, seed.size)
            for (form in Normalizer.Form.values()) {
                // NFC and NFD of a passphrase are the same passphrase; NFKC and NFKD are what BIP 39 itself folds to
                val q = Normalizer.normalize(p, form)
                assertTrue(
                    Bip39.seed(abandon, q).contentEquals(seed) == (Normalizer.normalize(q, Normalizer.Form.NFKD) == Normalizer.normalize(p, Normalizer.Form.NFKD)),
                    "form $form of '$p'",
                )
                if (form == Normalizer.Form.NFC || form == Normalizer.Form.NFD || form == Normalizer.Form.NFKD || form == Normalizer.Form.NFKC)
                    assertTrue(Bip39.seed(abandon, q).contentEquals(seed), "$form of a passphrase is the same wallet")
            }
            // the passphrase is not trimmed: a space is part of the 25th word
            if (p.isNotEmpty()) assertFalse(Bip39.seed(abandon, "$p ").contentEquals(seed), "a trailing space is another word")
            assertEquals(Bip39Word.hasEdgeSpace(p), p.isNotEmpty() && (p.first().isWhitespace() || p.last().isWhitespace()))
            stats.accepted++
        }
        assertTrue(s.done > 0, s.toString())
    }

    @Test
    fun `the 25th word rules answer every combination without a crash or a wrong verdict`() {
        val s = FuzzKit.campaign("seed-word-verify", corpus, maxLen = 300) { input, stats ->
            val t = text(input)
            val half = t.length / 2
            val saved = listOf(null, "", t.take(half), t, t.uppercase()).let { it[input.size % it.size] }
            for (checked in listOf(true, false)) for (given in listOf(true, false)) {
                val v = Bip39Word.verify(checked, saved, t.drop(half), given)
                if (!checked) assertEquals(if (given) Bip39Word.Verdict.WRONG_WORD else Bip39Word.Verdict.OK, v)
                else if (saved.isNullOrEmpty() || saved.equals(t.drop(half), ignoreCase = true)) assertEquals(Bip39Word.Verdict.OK, v)
                else assertEquals(if (given) Bip39Word.Verdict.WRONG_WORD else Bip39Word.Verdict.NEEDS_WORD, v)
            }
            assertEquals(t.isNotEmpty() && t == t, Bip39Word.restoreWordAccepted(t, t))
            assertFalse(Bip39Word.restoreWordAccepted(t, t + "x"))
            assertFalse(Bip39Word.restoreWordAccepted("", t))
            for (saved in listOf(true, false, null)) {
                val may = Bip39Word.mayUnlock(saved, t, false)
                assertEquals(saved != true || t.isNotEmpty(), may)
                assertTrue(Bip39Word.mayUnlock(saved, "", true))
            }
            stats.accepted++
        }
        assertTrue(s.done > 0, s.toString())
    }

    @Test
    fun `dice and new words give valid phrases or a typed refusal, and the same rolls the same words`() {
        val rollCorpus = listOf("1".repeat(99), "123456".repeat(20), "1".repeat(50), "1".repeat(49), "", "7890", "1 2 3 4 5 6 ".repeat(20), "1２３".repeat(40), "654321".repeat(17))
            .map { it.toByteArray(Charsets.UTF_8) }
        val s = FuzzKit.campaign("seed-dice", rollCorpus, maxLen = 2000) { input, stats ->
            val rolls = text(input)
            val clean = rolls.filter { it in '1'..'6' }
            for (words in listOf(12, 24)) {
                if (clean.length < (if (words == 24) 99 else 50)) {
                    assertFailsWith<IllegalArgumentException> { DiceOnly.words(rolls, words) }
                    stats.refused++
                } else {
                    val w = DiceOnly.words(rolls, words)
                    stats.accepted++
                    assertEquals(words, w.split(' ').size)
                    assertTrue(Bip39.isValidMnemonic(w))
                    assertEquals(w, DiceOnly.words(clean, words), "spaces and slips do not change the words")
                }
                val fixed = { n: Int -> ByteArray(n) { (it + 1).toByte() } }
                val g = NewWords.generate(words, rolls, fixed)
                assertTrue(Bip39.isValidMnemonic(g))
                assertEquals(words, g.split(' ').size)
                assertEquals(g, NewWords.generate(words, clean, fixed), "same rolls, same random, same words")
                if (clean.isEmpty()) assertEquals(NewWords.generate(words, null, fixed), g)
            }
            assertFailsWith<IllegalArgumentException> { NewWords.generate(15, rolls) }
        }
        assertTrue(s.accepted > 0 && s.refused > 0, s.toString())
    }
}
