// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.OpenedSecrets
import io.github.rexstarbsv.simplysats.core.data.splitWords
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.vault.Refusal
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Phase B of docs/seed-wipe-s5.md: the stored seed reaches the account key, the reveal and the print through char
 * arrays. The derivation must be byte for byte the String path's, and the arrays must be zero once the work is done.
 */
class SeedWipePhaseBTest {
    private val pin = "4829150731"
    private val passphrases = listOf("", "river", "café naïve", "日本語パス", "  spaced  ")

    private fun phrases(): List<String> = buildList {
        add(PHRASE_12); add(PHRASE_24); add(PHRASE_12_B)
        for (bits in listOf(128, 160, 192, 224, 256)) repeat(6) { add(Bip39.generateMnemonic(bits)) }
    }

    private fun digest(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())

    private fun same(a: Bip32, b: Bip32) {
        assertEquals(a.xpub(), b.xpub())
        assertEquals(a.xprv(), b.xprv())
        for (chain in listOf(Keygen.RECEIVE, Keygen.CHANGE)) for (i in 0L until 5L) {
            assertEquals(Keygen.address(a, chain, i), Keygen.address(b, chain, i))
        }
        val h = digest("sign this")
        val ka = Keygen.signingKey(a, Keygen.RECEIVE, 3).privKey!!
        val kb = Keygen.signingKey(b, Keygen.RECEIVE, 3).privKey!!
        assertEquals(ka, kb)
        val sa = Secp256k1.signDer(ka, h)
        val sb = Secp256k1.signDer(kb, h)
        assertContentEquals(sa, sb)
        assertTrue(Secp256k1.verifyDer(Keygen.signingKey(a, Keygen.RECEIVE, 3).pubKey, h, sb))
    }

    @Test
    fun theCharArrayAccountIsTheStringAccountForManyWallets() {
        var n = 0
        for (p in phrases()) for (pass in passphrases) {
            if (n++ % 3 != 0 && pass.isNotEmpty() && p !== PHRASE_24) continue
            val words = p.toCharArray()
            val pw = pass.toCharArray()
            val before = words.copyOf()
            same(Keygen.account(p, pass), Keygen.account(words, pw))
            assertContentEquals(before, words, "the phrase array is read, never changed")
            assertContentEquals(pass.toCharArray(), pw)
        }
    }

    @Test
    fun aPhraseNotInStoredFormStillGivesTheStringAccount() {
        val messy = "  " + PHRASE_12.uppercase().replace(" ", "   ") + " "
        same(Keygen.account(PHRASE_12, "river"), Keygen.account(messy.toCharArray(), "river".toCharArray()))
    }

    @Test
    fun aBadChecksumOrWordIsRefusedLikeTheStringPath() {
        val words = PHRASE_12.split(" ").toMutableList()
        words[11] = "abandon"
        val badSum = words.joinToString(" ")
        assertFailsWith<IllegalArgumentException> { Keygen.account(badSum) }
        assertFailsWith<IllegalArgumentException> { Keygen.account(badSum.toCharArray(), CharArray(0)) }
        val notAWord = PHRASE_12.replace("about", "abouu")
        assertFailsWith<IllegalArgumentException> { Keygen.account(notAWord.toCharArray(), CharArray(0)) }
        assertFailsWith<IllegalArgumentException> { Keygen.account("abandon abandon".toCharArray(), CharArray(0)) }
        assertFailsWith<IllegalArgumentException> { Keygen.account(CharArray(0), CharArray(0)) }
    }

    @Test
    fun theWordListIsFoundInPlaceAndOnlyTheWordsAreFound() {
        val list = Bip39Wordlist.words
        assertEquals(list.sorted(), list, "the in-place search needs the sorted list")
        for ((i, w) in list.withIndex()) {
            val padded = "x$w y".toCharArray()
            assertEquals(i, Bip39Wordlist.indexOfChars(padded, 1, 1 + w.length))
            assertEquals(-1, Bip39Wordlist.indexOfChars((w + "z").toCharArray(), 0, w.length + 1))
            val prefix = w.dropLast(1)
            if (prefix !in list) assertEquals(-1, Bip39Wordlist.indexOfChars(prefix.toCharArray(), 0, prefix.length))
        }
        assertEquals(-1, Bip39Wordlist.indexOfChars(CharArray(0), 0, 0))
    }

    @Test
    fun splitWordsIsTheStringSplit() {
        for (s in listOf(PHRASE_12, PHRASE_24, "a", "", "a  b", " a b ")) {
            assertEquals(s.split(" "), splitWords(s.toCharArray()))
        }
    }

    private fun rig(): VaultRig = VaultRig().also { assertIs<VaultOutcome.Done<Unit>>(it.vault.setLock(LockKind.PIN, pin)) }

    @Suppress("UNCHECKED_CAST")
    private fun <T> VaultOutcome<T>.done(): T {
        if (this !is VaultOutcome.Done<*>) kotlin.test.fail("expected Done, got $this")
        return value as T
    }

    private val wallets = listOf(
        Triple(PHRASE_12, "", "plain 12"),
        Triple(PHRASE_24, "", "plain 24"),
        Triple(PHRASE_12_B, "river", "12 with 25th"),
        Triple(PHRASE_24, "café naïve 日本", "24 with non-ASCII 25th"),
    )

    @Test
    fun theStoredSeedGivesTheSameAccountSignatureAndWordsAsTheStringPath() {
        val r = rig()
        for ((phrase, pass, name) in wallets) {
            val meta = r.vault.addWithSeed(r.vault.newId(), phrase, pass, name, pin).done()
            val expected = Keygen.account(phrase, pass)
            assertEquals(expected.xpub(), meta.xpub, name)
            val viaVault = r.vault.withAccount(meta.id, pin, pass) { it }.done()
            same(expected, viaVault)
            assertEquals(phrase.split(" "), r.vault.reveal(meta.id, pin).done(), name)
            val many = r.vault.revealMany(listOf(meta.id), pin).done()
            assertEquals(phrase, String(many.getValue(meta.id)), name)
            many.values.forEach { it.fill('\u0000') }
        }
    }

    @Test
    fun theDecryptedPhraseIsZeroedWhenTheBlockReturns() {
        val r = rig()
        for ((phrase, pass, name) in wallets) {
            val meta = r.vault.addWithSeed(r.vault.newId(), phrase, pass, name, pin).done()
            var held: CharArray? = null
            var seenInside = ""
            r.vault.withWordsAndAccount(meta.id, pin, pass) { words, account ->
                held = words
                seenInside = String(words)
                assertEquals(meta.xpub, account.xpub())
            }.done()
            assertEquals(phrase, seenInside, name)
            assertTrue(held!!.isNotEmpty() && held!!.all { it == '\u0000' }, "$name: the phrase array is zeroed after the block")
        }
    }

    @Test
    fun theDecryptedPhraseIsZeroedWhenTheBlockThrowsOrThe25thWordIsWrong() {
        val r = rig()
        val meta = r.vault.addWithSeed(r.vault.newId(), PHRASE_12, "river", "x", pin).done()
        var held: CharArray? = null
        assertFailsWith<IllegalStateException> {
            r.vault.withWordsAndAccount(meta.id, pin, "river") { words, _ -> held = words; error("boom") }
        }
        assertTrue(held!!.all { it == '\u0000' })
        held = null
        var ran = false
        val out = r.vault.withWordsAndAccount(meta.id, pin, "rivet") { words, _ -> ran = true; held = words }
        assertEquals(VaultOutcome.Refused(Refusal.WRONG_25TH_WORD), out)
        assertFalse(ran)
    }

    @Test
    fun openedSecretsAreWipedAndHideThemselves() {
        val s = OpenedSecrets(PHRASE_12.toCharArray(), "xprvsecret".toCharArray())
        val phrase = s.phrase
        val key = s.xprv!!
        assertEquals(PHRASE_12.split(" "), s.wordList())
        s.dropXprv()
        assertTrue(key.all { it == '\u0000' })
        assertEquals(null, s.xprv)
        s.wipe()
        assertTrue(phrase.all { it == '\u0000' })
        assertFalse("abandon" in s.toString())
    }

    @Test
    fun theFastPathRunsForAStoredPhraseAndOnlyForOne() {
        assertTrue(Keygen.isStoredForm(PHRASE_12.toCharArray()))
        assertTrue(Keygen.isStoredForm(PHRASE_24.toCharArray()))
        for (bad in listOf("", " " + PHRASE_12, PHRASE_12 + " ", PHRASE_12.replace(" ", "  "), PHRASE_12.uppercase(),
            PHRASE_12.split(" ").drop(1).joinToString(" "),
            PHRASE_12.replaceFirst("a", "\u00e4"))) {
            assertFalse(Keygen.isStoredForm(bad.toCharArray()), "'$bad' is not in stored form")
        }
    }
}
