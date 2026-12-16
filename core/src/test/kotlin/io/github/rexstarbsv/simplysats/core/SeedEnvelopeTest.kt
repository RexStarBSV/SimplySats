// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The format-2 device-seed envelope: passphrase-rooted, header-bound, floor-checked.
 *
 * Argon2id at the production cost is seconds per derivation, so one seal is cached and reused across
 * the tamper cases; each case pays a single open. The purely-structural cases (floor, version, AAD,
 * supported-version) do no key derivation at all.
 */
class SeedEnvelopeTest {

    private companion object {
        const val MNEMONIC =
            "abandon abandon abandon abandon abandon abandon abandon abandon " +
                "abandon abandon abandon about"
        const val PASS = "correct horse battery staple"

        /** Sealed ONCE for the whole class — the only production-cost derivation the suite pays here. */
        val fixture: SeedEnvelope.Sealed by lazy { SeedEnvelope.seal(MNEMONIC, PASS) }
    }

    private fun flip(a: ByteArray, i: Int = 0): ByteArray =
        a.copyOf().also { it[i] = (it[i].toInt() xor 0x01).toByte() }

    // ── round trip + authentication ────────────────────────────────────────────────────────────────

    @Test
    fun seal_then_open_recovers_the_mnemonic() {
        val f = fixture
        assertEquals(SeedEnvelope.FORMAT_VERSION, f.version)
        val out = SeedEnvelope.open(f.version, f.seedCt, f.seedIv, f.pwBlob, f.salt, f.params, PASS)
        assertEquals(MNEMONIC, out)
    }

    @Test
    fun open_chars_recovers_the_same_mnemonic_as_open() {
        val f = fixture
        val chars = SeedEnvelope.openChars(f.version, f.seedCt, f.seedIv, f.pwBlob, f.salt, f.params, PASS)
        assertEquals(MNEMONIC, String(chars))
    }

    @Test
    fun open_chars_fails_closed_on_a_wrong_passphrase() {
        val f = fixture
        assertFails { SeedEnvelope.openChars(f.version, f.seedCt, f.seedIv, f.pwBlob, f.salt, f.params, "wrong pass") }
    }

    @Test
    fun a_wrong_passphrase_fails_closed() {
        val f = fixture
        assertFails { SeedEnvelope.open(f.version, f.seedCt, f.seedIv, f.pwBlob, f.salt, f.params, "wrong pass") }
    }

    @Test
    fun a_tampered_seed_ciphertext_fails_closed() {
        val f = fixture
        assertFails {
            SeedEnvelope.open(f.version, flip(f.seedCt), f.seedIv, f.pwBlob, f.salt, f.params, PASS)
        }
    }

    @Test
    fun a_tampered_wrap_blob_fails_closed() {
        val f = fixture
        // Flip a byte inside the ciphertext body, past the 12-byte embedded IV.
        assertFails {
            SeedEnvelope.open(f.version, f.seedCt, f.seedIv, flip(f.pwBlob, f.pwBlob.size - 1), f.salt, f.params, PASS)
        }
    }

    @Test
    fun a_tampered_salt_fails_closed() {
        val f = fixture
        assertFails { SeedEnvelope.open(f.version, f.seedCt, f.seedIv, f.pwBlob, flip(f.salt), f.params, PASS) }
    }

    @Test
    fun tampered_parameters_still_above_the_floor_fail_closed() {
        // 20 MiB clears the 19 MiB floor, so this is NOT caught by requireParamsFloor — it must be
        // caught by the AAD/key binding: the blob was sealed at 64 MiB, so a 20 MiB open cannot match.
        val f = fixture
        val lowered = SeedPassphraseWrap.Params(
            memoryKiB = 20 * 1024, iterations = f.params.iterations, parallelism = f.params.parallelism,
        )
        assertTrue(lowered.memoryKiB >= SeedEnvelope.MIN_MEMORY_KIB, "precondition: above the floor")
        assertFails { SeedEnvelope.open(f.version, f.seedCt, f.seedIv, f.pwBlob, f.salt, lowered, PASS) }
    }

    // ── structural guards (no key derivation) ────────────────────────────────────────────────────────

    @Test
    fun below_floor_parameters_are_refused_before_any_derivation() {
        val f = fixture
        val weak = SeedPassphraseWrap.Params(memoryKiB = 1024, iterations = 1, parallelism = 1)
        val e = assertFailsWith<IllegalArgumentException> {
            SeedEnvelope.open(f.version, f.seedCt, f.seedIv, f.pwBlob, f.salt, weak, PASS)
        }
        assertTrue(e.message!!.contains("bounds"))
    }

    @Test
    fun an_unsupported_version_is_refused_before_any_derivation() {
        val f = fixture
        val e = assertFailsWith<IllegalArgumentException> {
            SeedEnvelope.open(1, f.seedCt, f.seedIv, f.pwBlob, f.salt, f.params, PASS)
        }
        assertTrue(e.message!!.contains("version"))
    }

    @Test
    fun a_too_short_or_empty_passphrase_is_refused_before_any_derivation() {
        assertFailsWith<IllegalArgumentException> { SeedEnvelope.seal(MNEMONIC, "") }
        assertFailsWith<IllegalArgumentException> { SeedEnvelope.seal(MNEMONIC, "short12") }  // 7 < 8
        SeedEnvelope.seal(MNEMONIC, "a".repeat(SeedEnvelope.MIN_PASSPHRASE_LEN))               // exactly 8 is fine
    }

    @Test
    fun oversized_parameters_are_refused_before_any_derivation() {
        // A tampered seed file with a near-Int.MAX argonMemKiB must be rejected BEFORE Argon2 tries to
        // allocate it, not left to OOM mid-derivation.
        val f = fixture
        val huge = SeedPassphraseWrap.Params(memoryKiB = Int.MAX_VALUE, iterations = f.params.iterations,
            parallelism = f.params.parallelism)
        val e = assertFailsWith<IllegalArgumentException> {
            SeedEnvelope.open(f.version, f.seedCt, f.seedIv, f.pwBlob, f.salt, huge, PASS)
        }
        assertTrue(e.message!!.contains("bounds"))
    }

    @Test
    fun only_version_2_is_supported() {
        assertTrue(SeedEnvelope.isSupportedVersion(2))
        assertFalse(SeedEnvelope.isSupportedVersion(1), "v1 (Keystore-only, no passphrase) is retired")
        assertFalse(SeedEnvelope.isSupportedVersion(3), "a future version is not opened")
        assertFalse(SeedEnvelope.isSupportedVersion(0))
        assertFalse(SeedEnvelope.isSupportedVersion(null))
    }

    @Test
    fun the_shipped_defaults_sit_within_the_accepted_bounds() {
        SeedEnvelope.requireAcceptableParams(SeedPassphraseWrap.Params())   // must not throw
        assertFailsWith<IllegalArgumentException> {                         // below the floor
            SeedEnvelope.requireAcceptableParams(SeedPassphraseWrap.Params(memoryKiB = 1024))
        }
        assertFailsWith<IllegalArgumentException> {                         // above the ceiling
            SeedEnvelope.requireAcceptableParams(SeedPassphraseWrap.Params(memoryKiB = Int.MAX_VALUE))
        }
    }

    @Test
    fun the_aad_binds_version_params_and_salt() {
        val salt = ByteArray(SeedPassphraseWrap.SALT_BYTES) { it.toByte() }
        val base = SeedEnvelope.aad(2, SeedPassphraseWrap.Params(), salt)
        assertTrue(base.contentEquals(SeedEnvelope.aad(2, SeedPassphraseWrap.Params(), salt)), "deterministic")
        assertFalse(base.contentEquals(SeedEnvelope.aad(3, SeedPassphraseWrap.Params(), salt)), "version bound")
        assertFalse(
            base.contentEquals(SeedEnvelope.aad(2, SeedPassphraseWrap.Params(memoryKiB = 32 * 1024), salt)),
            "params bound",
        )
        val salt2 = ByteArray(SeedPassphraseWrap.SALT_BYTES) { (it + 1).toByte() }
        assertFalse(base.contentEquals(SeedEnvelope.aad(2, SeedPassphraseWrap.Params(), salt2)), "salt bound")
    }
}
