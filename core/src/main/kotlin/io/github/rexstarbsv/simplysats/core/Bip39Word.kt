// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

/**
 * The BIP-39 passphrase of a recovery phrase (the "25th word"): the rules around it, all pure.
 *
 * It is a DIFFERENT thing from the app password ([SeedEnvelope]), which only unlocks this phone's
 * sealed copy of the seed. The 25th word is part of the seed itself: the same words with another 25th
 * word are another wallet, with no error anywhere, because every word is a valid answer.
 *
 * What protects a phone from the silent wrong wallet is the wallet's public key it saves in the clear
 * ([vault.Vault]): it was derived WITH the right word, so deriving it again at every unlock
 * proves the word right or wrong ([verify]).
 */
object Bip39Word {

    enum class Verdict {
        /** The derived key is the saved one (or the wallet is an older one, which never had a word). */
        OK,
        /** Nothing was entered and the key does not match: this wallet was made with a 25th word. */
        NEEDS_WORD,
        /** A word was entered and the key does not match: that is not this wallet's 25th word. */
        WRONG_WORD,
    }

    /**
     * The check at every unseal.
     *
     * [checked] is true for a wallet this build made or restored (it records the key under the
     * right word, so a mismatch is conclusive). An older wallet never had a word, so it is not compared
     * and opens exactly as before with none; a word offered to it is refused (it would only open another wallet). [savedDevicePubHex] is the key on file, [derivedDevicePubHex]
     * the one the unsealed phrase gives with the word the user entered ([wordGiven]).
     */
    fun verify(checked: Boolean, savedDevicePubHex: String?, derivedDevicePubHex: String, wordGiven: Boolean): Verdict {
        if (!checked) return if (wordGiven) Verdict.WRONG_WORD else Verdict.OK
        if (savedDevicePubHex.isNullOrEmpty()) return Verdict.OK
        if (savedDevicePubHex.equals(derivedDevicePubHex, ignoreCase = true)) return Verdict.OK
        return if (wordGiven) Verdict.WRONG_WORD else Verdict.NEEDS_WORD
    }

    /**
     * Whether the unlock screen shows the 25th-word field: the saved answer is Yes, or an earlier attempt
     * in this run showed the wallet needs a word although the saved answer said otherwise (a lost or
     * wrong answer must never lock the wallet out of its own word).
     */
    fun showsField(savedAnswer: Boolean?, needWordSeen: Boolean): Boolean = savedAnswer == true || needWordSeen

    /**
     * Whether the Unlock button may be pressed: a saved Yes needs the word typed, and nothing else does. Once a
     * check has shown the wallet refuses the word typed ([needWordSeen]), an empty one is allowed too, so a
     * saved Yes that is wrong can still be corrected by a check that passes ([answerToRemember]).
     */
    fun mayUnlock(savedAnswer: Boolean?, word: String, needWordSeen: Boolean): Boolean =
        savedAnswer != true || word.isNotEmpty() || needWordSeen

    /**
     * What to remember after a check that PASSED, or null to leave the saved answer alone. A passed check
     * is proof, so it corrects a saved answer that was lost or wrong, without the user having to know:
     * a word that opened the wallet means Yes, an empty one means No.
     */
    fun answerToRemember(saved: Boolean?, wordGiven: Boolean): Boolean? =
        if (saved == wordGiven) null else wordGiven

    /** The restore screen may go on with a word only when it is typed twice the same, and is not empty. */
    fun restoreWordAccepted(word: String, again: String): Boolean = word.isNotEmpty() && word == again

    /**
     * Whether the word starts or ends with a space. It counts as part of the word (BIP-39 keeps it), and
     * a keyboard adding one after a suggestion is the commonest way to type a different word by accident.
     */
    fun hasEdgeSpace(word: String): Boolean = word.isNotEmpty() && (word.first().isWhitespace() || word.last().isWhitespace())
}
