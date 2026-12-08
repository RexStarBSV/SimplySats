// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.backup

import io.github.rexstarbsv.simplysats.core.Bip39Wordlist
import java.text.Normalizer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupPasswordTest {
    @Test
    fun twelveCharactersAreEnough() {
        assertNull(BackupPassword.check("t7#Hq9!vLm2x"))
        assertNull(BackupPassword.check("my cat likes tuna"))
        assertEquals(PasswordProblem.TOO_SHORT, BackupPassword.check("t7#Hq9!vLm2"))
        assertEquals(PasswordProblem.TOO_SHORT, BackupPassword.check(""))
    }

    @Test
    fun allTheSameCharacterIsRefused() {
        assertEquals(PasswordProblem.ALL_SAME, BackupPassword.check("aaaaaaaaaaaa"))
        assertEquals(PasswordProblem.ALL_SAME, BackupPassword.check("000000000000000000"))
        assertEquals(PasswordProblem.ALL_SAME, BackupPassword.check("錠錠錠錠錠錠錠錠錠錠錠錠"))
    }

    @Test
    fun simpleSequencesAreRefused() {
        for (s in listOf("abcdefghijkl", "123456789012", "987654321098", "zyxwvutsrqpo", "qwertyuiopas", "asdfghjklzxc", "abababababab", "123123123123", "ABCDEFGHIJKLMNOP", "01234567890123")) {
            assertEquals(PasswordProblem.SEQUENCE, BackupPassword.check(s), s)
        }
        assertNull(BackupPassword.check("abcdefghijkm1x"))
    }

    @Test
    fun theTwentyMostCommonPasswordsAreRefused() {
        assertEquals(20, BackupPassword.COMMON.size)
        for (p in BackupPassword.COMMON) {
            assertTrue(BackupPassword.isCommon(p), p)
            assertTrue(BackupPassword.isCommon(p.uppercase()), p)
            assertTrue(BackupPassword.check(p) != null, p)
        }
        assertEquals(PasswordProblem.COMMON, BackupPassword.check("password"))
        assertEquals(PasswordProblem.COMMON, BackupPassword.check("Password1"))
        // a common word followed only by digits or symbols is as weak as the word
        for (p in listOf("password12345", "password1234", "Bitcoin2024!", "iloveyou99", "Qwerty-2026")) {
            assertEquals(PasswordProblem.COMMON, BackupPassword.check(p), p)
        }
        assertFalse(BackupPassword.isCommon("password manager reads"))
        assertNull(BackupPassword.check("correct horse battery staple"))
    }

    @Test
    fun passwordsAreNormalisedToNfc() {
        val nfc = "pässwörd ÄÖÜ 錠"
        val nfd = Normalizer.normalize(nfc, Normalizer.Form.NFD)
        assertTrue(nfc != nfd)
        assertContentEquals(nfc.toByteArray(Charsets.UTF_8), BackupPassword.bytes(nfd))
        assertContentEquals(nfc.toByteArray(Charsets.UTF_8), BackupPassword.bytes(nfc))
    }

    @Test
    fun anAppPhraseIsSixWordsFromTheEnglishList() {
        val seen = HashSet<String>()
        repeat(50) {
            val phrase = BackupPassword.makePhrase()
            val w = phrase.split(" ")
            assertEquals(6, w.size)
            assertTrue(w.all { Bip39Wordlist.isWord(it) })
            assertNull(BackupPassword.check(phrase), phrase)
            seen.add(phrase)
        }
        assertTrue(seen.size > 45)
    }

    @Test
    fun theTypedBackPhraseMustBeTheExactFormTheFileIsLockedWith() {
        val p = "abandon ability able about above absent"
        assertTrue(BackupPassword.phraseMatches(p, "abandon ability able about above absent"))
        assertFalse(BackupPassword.phraseMatches(p, "  Abandon  ability able about above ABSENT "))
        assertFalse(BackupPassword.phraseMatches(p, "abandon ability able about above absent "))
        assertFalse(BackupPassword.phraseMatches(p, "abandon  ability able about above absent"))
        assertFalse(BackupPassword.phraseMatches(p, "abandon ability able about above"))
        assertFalse(BackupPassword.phraseMatches(p, "abandon ability able about above absurd"))
    }

    @Test
    fun aPhraseTypedInAnotherCaseOrSpacingHasItsCanonicalFormToTryOnOpening() {
        assertEquals("abandon ability able about above absent", BackupPassword.phraseForm("  Abandon  ability able about above ABSENT "))
        assertEquals("abandon ability able about above absent", BackupPassword.phraseForm("abandon ability able about above absent "))
        assertNull(BackupPassword.phraseForm("abandon ability able about above absent"), "nothing else to try")
        assertNull(BackupPassword.phraseForm("abandon ability able about above"), "5 words")
        assertNull(BackupPassword.phraseForm("abandon ability able about above zzzzzz"), "not on the list")
        assertNull(BackupPassword.phraseForm("a long password that is not a phrase at all"))
    }
}
