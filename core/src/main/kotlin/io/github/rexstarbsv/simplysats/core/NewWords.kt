// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The dice rule. The user types the rolls as digits 1 to 6. The text of the digits, as ASCII, is hashed:
 *
 *     userEntropy = SHA-256(ASCII(digits))                      32 bytes
 *
 * and goes into the imported mix, [Bip39.mixEntropy], as the message, with the platform's random bytes as
 * the HMAC key:
 *
 *     entropy = HMAC-SHA512(key = SecureRandom bytes, message = userEntropy)[0 until n]
 *
 * with n = 32 for 24 words and 16 for 12 words. The dice can only add: if the rolls are known, bad or
 * empty, the words are as good as the phone's random source alone. So the words cannot be rebuilt from the
 * dice by other software, by design (the dice are an addition, not a replacement). [DiceOnly] is the other option,
 * where the words can be rebuilt from the rolls.
 * Anything other than the digits 1 to 6 is dropped before hashing, so spaces and typing slips do not change the rule.
 */
object DiceEntropy {
    fun cleanRolls(text: String): String = text.filter { it in '1'..'6' }

    fun userEntropy(rolls: String): ByteArray {
        val clean = cleanRolls(rolls)
        return MessageDigest.getInstance("SHA-256").digest(clean.toByteArray(Charsets.US_ASCII))
    }
}

/**
 * The verifiable dice-only rule. Nothing but the rolls goes in, so anyone can rebuild the words:
 *
 *     entropy = first n bytes of SHA-256(ASCII(the roll digits))      n = 32 for 24 words, 16 for 12 words
 *     words   = BIP 39 English from entropy
 *
 * Only the digits 1 to 6 count, typed one after another with no spaces and no newline (for example
 * `printf %s 1234... | sha256sum`). At least [minRolls] rolls: 99 for 24 words, 50 for 12.
 */
object DiceOnly {
    const val MIN_ROLLS_24 = 99
    const val MIN_ROLLS_12 = 50

    /** Bits one fair roll of a six sided die adds: log2(6). */
    val BITS_PER_ROLL: Double = Math.log(6.0) / Math.log(2.0)

    /** [BITS_PER_ROLL] as shown to people, two decimals. */
    val bitsPerRollText: String get() = String.format(java.util.Locale.ROOT, "%.2f", BITS_PER_ROLL)

    /** The strength in bits of the words (256 for 24, 128 for 12). */
    fun strengthBits(words: Int): Int = if (words == 24) 256 else if (words == 12) 128 else throw IllegalArgumentException("24 words, or 12")

    /** Hex characters of the roll hash kept as the BIP 39 entropy (64 for 24 words, 32 for 12). */
    fun hexChars(words: Int): Int = strengthBits(words) / 4

    fun minRolls(words: Int): Int = when (words) {
        24 -> MIN_ROLLS_24
        12 -> MIN_ROLLS_12
        else -> throw IllegalArgumentException("24 words, or 12")
    }

    fun entropy(rolls: String, words: Int): ByteArray {
        val clean = DiceEntropy.cleanRolls(rolls)
        require(clean.length >= minRolls(words)) { "dice only needs at least ${minRolls(words)} rolls for $words words" }
        return DiceEntropy.userEntropy(clean).copyOf(if (words == 24) 32 else 16)
    }

    fun words(rolls: String, words: Int): String {
        val entropy = entropy(rolls, words)
        val mnemonic = Bip39.entropyToMnemonic(entropy)
        check(mnemonic.split(" ").size == words && Bip39.mnemonicToEntropy(mnemonic).contentEquals(entropy)) {
            "the words do not re-derive from their entropy"
        }
        return mnemonic
    }
}

object NewWords {
    /**
     * A fresh phrase of 24 (default) or 12 words from [random] bytes, mixed with the dice when [rolls] has any.
     * The words are turned back into entropy and compared before they are returned, so a coding slip stops
     * here and never reaches the screen.
     */
    fun generate(
        words: Int = 24,
        rolls: String? = null,
        random: (Int) -> ByteArray = { n -> ByteArray(n).also { SecureRandom().nextBytes(it) } },
    ): String {
        require(words == 24 || words == 12) { "24 words, or 12" }
        val size = if (words == 24) 32 else 16
        val csprng = random(size)
        require(csprng.size == size) { "the random source gave the wrong length" }
        val user = rolls?.let { DiceEntropy.cleanRolls(it) }?.takeIf { it.isNotEmpty() }?.let { DiceEntropy.userEntropy(it) }
        val entropy = Bip39.mixEntropy(csprng, user)
        val mnemonic = Bip39.entropyToMnemonic(entropy)
        check(mnemonic.split(" ").size == words && Bip39.mnemonicToEntropy(mnemonic).contentEquals(entropy)) {
            "the words do not re-derive from their entropy"
        }
        return mnemonic
    }
}
