// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The wipeable CharArray seed derivation (S5) MUST be byte-for-byte what the String derivation
 * produces, or a revealed/signed wallet would differ from the one set up. This pins the CharArray
 * overload against the String overload (the one the canonical vectors already cover) over many
 * random phrases and passphrases, non-ASCII among them, empty and present passphrases, and the
 * canonical `abandon*11 about` vector. It also proves the inputs are left intact (not wiped by us).
 */
class Bip39SeedParityTest {

    private val canonical = "abandon abandon abandon abandon abandon abandon abandon abandon " +
        "abandon abandon abandon about"

    @Test
    fun chars_and_string_derive_identical_seeds() {
        val passphrases = listOf("", "TREZOR", "café naïve", "日本語パス", "  spaced  ", "ﬀ ligature")
        var n = 0
        // A spread of real phrases across the supported strengths.
        for (bits in listOf(128, 160, 192, 224, 256)) {
            repeat(40) {
                val phrase = Bip39.generateMnemonic(bits)
                val pass = passphrases[n % passphrases.size]
                n++
                val fromString = Bip39.seed(phrase, pass)
                val fromChars = Bip39.seed(phrase.toCharArray(), pass.toCharArray())
                assertTrue(
                    fromChars.contentEquals(fromString),
                    "CharArray seed diverged from String seed for strength $bits, pass index ${n - 1}",
                )
            }
        }
        assertTrue(n >= 200)
    }

    @Test
    fun the_canonical_vector_matches_on_the_char_path() {
        assertTrue(
            Bip39.seed(canonical.toCharArray(), "TREZOR".toCharArray())
                .contentEquals(Bip39.seed(canonical, "TREZOR")),
        )
        assertTrue(
            Bip39.seed(canonical.toCharArray(), CharArray(0)).contentEquals(Bip39.seed(canonical)),
        )
    }

    @Test
    fun the_char_overload_does_not_modify_its_inputs() {
        val phrase = canonical.toCharArray()
        val pass = "café".toCharArray()
        val phraseCopy = phrase.copyOf()
        val passCopy = pass.copyOf()
        Bip39.seed(phrase, pass)
        assertTrue(phrase.contentEquals(phraseCopy), "mnemonic chars were modified")
        assertTrue(pass.contentEquals(passCopy), "passphrase chars were modified")
    }
}
