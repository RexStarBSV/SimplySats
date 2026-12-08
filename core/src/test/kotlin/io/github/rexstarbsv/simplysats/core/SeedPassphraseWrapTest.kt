// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import javax.crypto.AEADBadTagException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/**
 * The device seed's data key is wrapped under an Argon2id passphrase key, so the seed cannot be
 * unsealed without the passphrase. These prove the primitive round-trips, fails CLOSED on a wrong
 * passphrase / tamper / wrong salt / wrong params / wrong AAD, never leaks the key, owns its own IV,
 * and refuses malformed input.
 */
class SeedPassphraseWrapTest {
    private val dek = ByteArray(32) { it.toByte() }
    private val salt = ByteArray(16) { (it + 7).toByte() }

    // Fast Argon2 cost so the suite isn't dominated by the KDF; correctness does not depend on cost.
    // One test below exercises the real production defaults end-to-end.
    private val fast = SeedPassphraseWrap.Params(memoryKiB = 1024, iterations = 1, parallelism = 1)

    @Test fun round_trips_with_the_right_passphrase() {
        val w = SeedPassphraseWrap.wrap(dek, "correct horse battery staple", salt, fast)
        val back = SeedPassphraseWrap.unwrap(w, "correct horse battery staple", salt, fast)
        assertContentEquals(dek, back)
    }

    @Test fun a_wrong_passphrase_throws_not_a_partial_result() {
        val w = SeedPassphraseWrap.wrap(dek, "right", salt, fast)
        assertFailsWith<AEADBadTagException> { SeedPassphraseWrap.unwrap(w, "wrong", salt, fast) }
    }

    @Test fun a_tampered_ciphertext_throws() {
        val w = SeedPassphraseWrap.wrap(dek, "pw", salt, fast)
        w[w.size - 1] = (w[w.size - 1] + 1).toByte()          // flip a tag byte
        assertFailsWith<AEADBadTagException> { SeedPassphraseWrap.unwrap(w, "pw", salt, fast) }
    }

    @Test fun a_tampered_iv_throws() {
        val w = SeedPassphraseWrap.wrap(dek, "pw", salt, fast)
        w[0] = (w[0] + 1).toByte()                            // the IV is the first IV_BYTES of the blob
        assertFailsWith<AEADBadTagException> { SeedPassphraseWrap.unwrap(w, "pw", salt, fast) }
    }

    @Test fun a_different_salt_does_not_open() {
        val w = SeedPassphraseWrap.wrap(dek, "pw", salt, fast)
        val otherSalt = ByteArray(16) { (it + 99).toByte() }
        assertFailsWith<AEADBadTagException> { SeedPassphraseWrap.unwrap(w, "pw", otherSalt, fast) }
    }

    @Test fun different_params_do_not_open() {
        // Proves the Argon2 params are bound for OPENING: a blob written at one cost cannot be opened at
        // another (the derived key differs), so stored params cannot be downgraded to cheapen an open.
        val w = SeedPassphraseWrap.wrap(dek, "pw", salt, fast)
        val other = SeedPassphraseWrap.Params(memoryKiB = 2048, iterations = 1, parallelism = 1)
        assertFailsWith<AEADBadTagException> { SeedPassphraseWrap.unwrap(w, "pw", salt, other) }
    }

    @Test fun aad_binds_and_a_mismatch_does_not_open() {
        val v2 = "simplysats.seed.v2".toByteArray()
        val w = SeedPassphraseWrap.wrap(dek, "pw", salt, fast, aad = v2)
        assertContentEquals(dek, SeedPassphraseWrap.unwrap(w, "pw", salt, fast, aad = v2))
        // a different AAD (e.g. a forged version / tampered params) must NOT open
        assertFailsWith<AEADBadTagException> {
            SeedPassphraseWrap.unwrap(w, "pw", salt, fast, aad = "simplysats.seed.v1".toByteArray())
        }
        // and dropping the AAD entirely must NOT open
        assertFailsWith<AEADBadTagException> { SeedPassphraseWrap.unwrap(w, "pw", salt, fast) }
    }

    @Test fun the_wrapped_blob_does_not_expose_the_data_key() {
        val w = SeedPassphraseWrap.wrap(dek, "pw", salt, fast)
        val ct = w.copyOfRange(SeedPassphraseWrap.IV_BYTES, SeedPassphraseWrap.IV_BYTES + 32)
        assertFalse(ct.contentEquals(dek), "the wrapped blob must not expose the data key")
    }

    @Test fun an_empty_passphrase_is_refused() {
        assertFailsWith<IllegalArgumentException> { SeedPassphraseWrap.wrap(dek, "", salt, fast) }
        val w = SeedPassphraseWrap.wrap(dek, "pw", salt, fast)
        assertFailsWith<IllegalArgumentException> { SeedPassphraseWrap.unwrap(w, "", salt, fast) }
    }

    @Test fun a_non_32_byte_data_key_is_refused() {
        assertFailsWith<IllegalArgumentException> { SeedPassphraseWrap.wrap(ByteArray(31), "pw", salt, fast) }
    }

    @Test fun a_short_or_malformed_blob_is_refused() {
        assertFailsWith<IllegalArgumentException> { SeedPassphraseWrap.unwrap(ByteArray(10), "pw", salt, fast) }
    }

    @Test fun passphrase_is_nfkd_normalised_like_the_rest_of_the_suite() {
        // The same passphrase in different Unicode forms must open the same vault (NFKD inside the KDF).
        val composed = "café"        // é as one code point
        val decomposed = "café"     // e + combining acute
        val w = SeedPassphraseWrap.wrap(dek, composed, salt, fast)
        assertContentEquals(dek, SeedPassphraseWrap.unwrap(w, decomposed, salt, fast))
    }

    @Test fun production_default_params_round_trip() {
        val w = SeedPassphraseWrap.wrap(dek, "pw", salt)               // real Argon2id defaults
        assertContentEquals(dek, SeedPassphraseWrap.unwrap(w, "pw", salt))
    }
}
