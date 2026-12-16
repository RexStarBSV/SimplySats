// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.security.SecureRandom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The seed-at-rest seal: round-trip, constant size (presence/length hiding), and fail-closed. */
class SeedVaultTest {

    private fun rand(n: Int) = ByteArray(n).also { SecureRandom().nextBytes(it) }

    private val key = rand(32)
    private val iv = rand(12)
    private val short = "abandon abandon abandon abandon abandon abandon abandon abandon " +
        "abandon abandon abandon about"
    private val long = "legal winner thank year wave sausage worth useful legal winner thank " +
        "year wave sausage worth useful legal winner thank year wave sausage worth title"

    @Test
    fun seals_and_opens_round_trip() {
        val ct = SeedVault.seal(key, iv, short)
        assertEquals(short, SeedVault.open(key, iv, ct))
    }

    @Test
    fun the_sealed_size_is_constant_regardless_of_seed_length() {
        // Presence + length hiding: a 12-word and a 24-word seed produce identical-size blobs, and a
        // never-set-up device can hold a random blob of exactly this size.
        val a = SeedVault.seal(key, iv, short)
        val b = SeedVault.seal(key, rand(12), long)
        assertEquals(SeedVault.SEALED_SIZE, a.size)
        assertEquals(SeedVault.SEALED_SIZE, b.size)
    }

    @Test
    fun ciphertext_differs_per_iv() {
        val a = SeedVault.seal(key, rand(12), short)
        val b = SeedVault.seal(key, rand(12), short)
        assertNotEquals(Hex.encode(a), Hex.encode(b))
    }

    @Test
    fun a_wrong_key_throws() {
        val ct = SeedVault.seal(key, iv, short)
        assertFailsWith<Exception> { SeedVault.open(rand(32), iv, ct) }
    }

    @Test
    fun a_tampered_blob_throws() {
        val ct = SeedVault.seal(key, iv, short)
        ct[ct.size / 2] = (ct[ct.size / 2].toInt() xor 0x01).toByte()
        assertFailsWith<Exception> { SeedVault.open(key, iv, ct) }
    }

    @Test
    fun a_random_never_sealed_blob_throws_and_is_treated_as_no_seed() {
        // The caller catches this and reports "no seed" — absent and empty look the same.
        assertFailsWith<Exception> { SeedVault.open(key, iv, rand(SeedVault.SEALED_SIZE)) }
    }

    @Test
    fun a_key_of_wrong_length_is_rejected_up_front() {
        assertFailsWith<IllegalArgumentException> { SeedVault.seal(rand(16), iv, short) }
    }

    @Test
    fun unicode_passphrase_words_survive_the_round_trip() {
        // Not a real BIP39 phrase, just proving UTF-8 fidelity through the seal.
        val s = "café naïve façade résumé"
        val ct = SeedVault.seal(key, iv, s)
        assertTrue(SeedVault.open(key, iv, ct) == s)
    }

    @Test
    fun open_chars_matches_open_exactly() {
        // The wipeable path must give byte-identical chars to the String path, short and long seeds
        // and a non-ASCII payload, or it would derive a different wallet than open() does.
        for (s in listOf(short, long, "café naïve façade résumé")) {
            val ct = SeedVault.seal(key, iv, s)
            val chars = SeedVault.openChars(key, iv, ct)
            assertTrue(chars.contentEquals(SeedVault.open(key, iv, ct).toCharArray()))
            assertEquals(s, String(chars))
        }
    }

    @Test
    fun open_chars_fails_closed_like_open() {
        val ct = SeedVault.seal(key, iv, short)
        assertFailsWith<Exception> { SeedVault.openChars(rand(32), iv, ct) }
        ct[ct.size / 2] = (ct[ct.size / 2].toInt() xor 0x01).toByte()
        assertFailsWith<Exception> { SeedVault.openChars(key, iv, ct) }
    }
}
