// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.backup

import io.github.rexstarbsv.simplysats.core.Bip39Wordlist
import java.security.SecureRandom
import java.text.Normalizer

enum class PasswordProblem { TOO_SHORT, ALL_SAME, SEQUENCE, COMMON }

/**
 * The backup password: its own secret, never the app PIN or password. Either 12 or more characters, or a phrase of
 * 6 words from the BIP 39 English list made by the app (66 bits). It is normalised to Unicode NFC and used as UTF-8.
 */
object BackupPassword {
    const val MIN_CHARS = 12
    const val PHRASE_WORDS = 6

    val COMMON = listOf(
        "123456", "password", "123456789", "12345678", "12345", "qwerty", "1234567", "111111", "1234567890", "123123",
        "abc123", "password1", "iloveyou", "000000", "admin", "welcome", "monkey", "dragon", "letmein", "qwerty123",
    )

    private val RUNS = listOf(
        "abcdefghijklmnopqrstuvwxyz", "0123456789012345678901234567890", "qwertyuiopasdfghjklzxcvbnm",
        "qwertyuiop", "asdfghjkl", "zxcvbnm", "1234567890", "azertyuiopqsdfghjklmwxcvbn",
    )

    fun nfc(typed: String): String = Normalizer.normalize(typed, Normalizer.Form.NFC)

    /** The bytes that go to scrypt: NFC, then UTF-8. The caller wipes them. */
    fun bytes(typed: String): ByteArray = nfc(typed).toByteArray(Charsets.UTF_8)

    fun makePhrase(random: SecureRandom = SecureRandom()): String =
        (1..PHRASE_WORDS).joinToString(" ") { Bip39Wordlist.wordAt(random.nextInt(2048)) }

    /** What the user typed back must be the phrase exactly as shown, because the file opens with that exact form. */
    fun phraseMatches(phrase: String, typed: String): Boolean = phrase == typed

    /**
     * The canonical form (lower case, one space between words) of a typed text that is 6 BIP 39 words, when it differs from
     * the text as typed. Opening a file tries it after the raw text fails; null when there is nothing else to try.
     */
    fun phraseForm(typed: String): String? {
        val words = nfc(typed).trim().lowercase().split(Regex("\\s+"))
        if (words.size != PHRASE_WORDS || !words.all { Bip39Wordlist.isWord(it) }) return null
        val form = words.joinToString(" ")
        return if (form == nfc(typed)) null else form
    }

    /** The first thing wrong with a typed password, or null. A phrase made by the app is not checked here. */
    fun check(typed: String): PasswordProblem? {
        val p = nfc(typed)
        val points = p.codePoints().toArray()
        if (points.isNotEmpty() && points.all { it == points[0] }) return PasswordProblem.ALL_SAME
        if (isSequence(p)) return PasswordProblem.SEQUENCE
        if (isCommon(p)) return PasswordProblem.COMMON
        if (points.size < MIN_CHARS) return PasswordProblem.TOO_SHORT
        return null
    }

    /** A common word followed only by digits or symbols (`password1234`, `Bitcoin2024!`) is as weak as the word. */
    private val COMMON_WORDS = setOf(
        "password", "passw0rd", "qwerty", "letmein", "welcome", "iloveyou", "admin", "monkey", "dragon", "login", "master",
        "football", "baseball", "sunshine", "princess", "bitcoin", "wallet", "secret", "abc", "test",
    )

    fun isCommon(p: String): Boolean {
        val t = p.trim().lowercase()
        return t in COMMON || t.trimEnd { !it.isLetter() } in COMMON_WORDS
    }

    /** Counting up or down by one, a stretch of a keyboard row or the alphabet, or one to four characters repeated. */
    fun isSequence(p: String): Boolean {
        val s = p.lowercase()
        val points = s.codePoints().toArray()
        if (points.size < 2) return false
        val d = points[1] - points[0]
        if ((d == 1 || d == -1) && (1 until points.size).all { points[it] - points[it - 1] == d }) return true
        for (r in RUNS) if (s in r || s in r.reversed()) return true
        for (period in 1..4) {
            if (points.size > period && (period until points.size).all { points[it] == points[it - period] }) return true
        }
        return false
    }
}
