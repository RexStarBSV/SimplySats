// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.security.SecureRandom
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The 25th word (BIP-39 passphrase) rules: the check at unlock, the saved answer, the word's short life in memory. */
class Bip39WordTest {
    private val phrase = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
    private fun pub(word: String) = Hex.encode(Keygen.account(phrase, word).pubKey)

    // ── the check at every unlock ───────────────────────────────────────────────────────────────

    @Test fun the_right_word_passes_and_no_word_passes_for_a_wallet_made_without_one() {
        // A wallet made with the word saved the key derived with it; a wallet without one saved the empty-word key.
        assertEquals(Bip39Word.Verdict.OK, Bip39Word.verify(true, pub("TREZOR"), pub("TREZOR"), wordGiven = true))
        assertEquals(Bip39Word.Verdict.OK, Bip39Word.verify(true, pub(""), pub(""), wordGiven = false))
        assertEquals(Bip39Word.Verdict.OK, Bip39Word.verify(true, pub("TREZOR").uppercase(), pub("TREZOR"), wordGiven = true))
    }

    @Test fun a_wrong_or_missing_word_is_refused_never_passed_silently() {
        // The wallet was made with TREZOR.
        assertEquals(Bip39Word.Verdict.NEEDS_WORD, Bip39Word.verify(true, pub("TREZOR"), pub(""), wordGiven = false))
        assertEquals(Bip39Word.Verdict.WRONG_WORD, Bip39Word.verify(true, pub("TREZOR"), pub("trezor"), wordGiven = true))
        assertEquals(Bip39Word.Verdict.WRONG_WORD, Bip39Word.verify(true, pub("TREZOR"), pub("TREZOR "), wordGiven = true))
        // The wallet was made with no word, and one is typed anyway: it would open another, empty wallet.
        assertEquals(Bip39Word.Verdict.WRONG_WORD, Bip39Word.verify(true, pub(""), pub("TREZOR"), wordGiven = true))
    }

    @Test fun an_older_wallet_is_not_checked_and_opens_exactly_as_before() {
        // No mark (a wallet made before this check): whatever the keys say, the unlock goes on, as it always did.
        assertEquals(Bip39Word.Verdict.OK, Bip39Word.verify(false, pub("TREZOR"), pub(""), wordGiven = false))
        assertEquals(Bip39Word.Verdict.OK, Bip39Word.verify(false, null, pub(""), wordGiven = false))
        // ... and a word offered to it is refused: such a wallet never had one, so it could only open another wallet.
        assertEquals(Bip39Word.Verdict.WRONG_WORD, Bip39Word.verify(false, pub(""), pub("TREZOR"), wordGiven = true))
        assertEquals(Bip39Word.Verdict.WRONG_WORD, Bip39Word.verify(false, null, pub("TREZOR"), wordGiven = true))
        // A marked wallet with no saved key has nothing to compare with either.
        assertEquals(Bip39Word.Verdict.OK, Bip39Word.verify(true, null, pub("TREZOR"), wordGiven = true))
        assertEquals(Bip39Word.Verdict.OK, Bip39Word.verify(true, "", pub("TREZOR"), wordGiven = true))
    }

    // ── what the screens ask ────────────────────────────────────────────────────────────────────

    @Test fun the_unlock_screen_asks_for_the_word_only_when_the_wallet_has_one() {
        assertTrue(Bip39Word.showsField(true, false))
        assertFalse(Bip39Word.showsField(false, false))
        assertFalse(Bip39Word.showsField(null, false))       // an older wallet, or an answer that cannot be read
        // ... but a lost or wrong answer never locks the wallet out of its word: the check showed it needs one.
        assertTrue(Bip39Word.showsField(false, true))
        assertTrue(Bip39Word.showsField(null, true))
    }

    @Test fun a_saved_yes_needs_the_word_typed_until_a_check_has_refused_it() {
        assertFalse(Bip39Word.mayUnlock(true, "", needWordSeen = false))
        assertTrue(Bip39Word.mayUnlock(true, "x", needWordSeen = false))
        assertTrue(Bip39Word.mayUnlock(false, "", needWordSeen = false))
        assertTrue(Bip39Word.mayUnlock(null, "", needWordSeen = false))
        // A saved Yes that is wrong (the wallet has no word) must not lock the user out: after a refusal an empty
        // word may be tried, and a check that passes corrects the answer.
        assertTrue(Bip39Word.mayUnlock(true, "", needWordSeen = true))
        assertEquals(false, Bip39Word.answerToRemember(saved = true, wordGiven = false))
    }

    @Test fun the_saved_answer_is_corrected_by_a_check_that_passed() {
        // Proof corrects the saved answer: nobody has to find a button.
        assertEquals(true, Bip39Word.answerToRemember(saved = null, wordGiven = true))
        assertEquals(true, Bip39Word.answerToRemember(saved = false, wordGiven = true))
        assertEquals(false, Bip39Word.answerToRemember(saved = true, wordGiven = false))
        assertEquals(false, Bip39Word.answerToRemember(saved = null, wordGiven = false))
        assertNull(Bip39Word.answerToRemember(saved = true, wordGiven = true))
        assertNull(Bip39Word.answerToRemember(saved = false, wordGiven = false))
    }

    @Test fun a_restore_word_is_typed_twice_the_same_and_a_space_is_flagged() {
        assertTrue(Bip39Word.restoreWordAccepted("TREZOR", "TREZOR"))
        assertFalse(Bip39Word.restoreWordAccepted("TREZOR", "trezor"))
        assertFalse(Bip39Word.restoreWordAccepted("", ""))
        assertFalse(Bip39Word.restoreWordAccepted("TREZOR", ""))
        assertTrue(Bip39Word.hasEdgeSpace("TREZOR "))
        assertTrue(Bip39Word.hasEdgeSpace(" TREZOR"))
        assertFalse(Bip39Word.hasEdgeSpace("TRE ZOR"))
        assertFalse(Bip39Word.hasEdgeSpace(""))
    }
}
