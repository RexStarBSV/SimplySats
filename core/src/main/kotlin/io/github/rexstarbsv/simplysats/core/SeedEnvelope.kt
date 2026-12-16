// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.io.ByteArrayOutputStream
import java.security.SecureRandom

/**
 * The device seed's on-disk envelope, format 2. This is the pure-JVM layering that turns a
 * mnemonic + a user passphrase into the fields the Android [vault.Vault] persists,
 * and back. It owns everything that can be reasoned about and tested WITHOUT Android, the layering
 * order, the Argon2 parameter floor, and the header binding, leaving the app only the hardware
 * Keystore wrap, the JSON, and the file IO.
 *
 * THE LAYERS (inner = root of trust, outer = convenience):
 *
 *   mnemonic --SeedVault.seal(dek)----------------> seedCt          (constant-size, presence-hiding)
 *   dek      --SeedPassphraseWrap.wrap(passphrase)-> pwBlob         (Argon2id; iv‖ct, wrap owns the iv)
 *   pwBlob   --Keystore.wrap (app layer) ---------> wrappedDek      (hardware-bound, non-exportable)
 *
 * Unseal reverses it: Keystore unwraps to pwBlob, [open] turns (pwBlob, passphrase) back into the dek
 * and opens the SeedVault. The passphrase is the ROOT, it needs no secure hardware, no biometric and
 * no lock screen, so a repurposed offline phone can still protect its seed, and the Keystore is a
 * second factor on top. Before format 2, the dek was wrapped by the Keystore key ALONE, which releases
 * to anything on an unlocked phone, so the seed would unseal with no user authentication.
 *
 * VERSIONING IS SEED-LOCAL. The seed file carries its own version and only version 2 is openable here.
 * A format-1 blob (Keystore-only, no passphrase) is deliberately NOT opened, opening it would re-admit
 * the very no-passphrase bypass format 2 closes, so [isSupportedVersion] reports it unusable and the
 * app treats it as present-but-unreadable, routing the user to restore from their recovery phrase. This
 * is kept out of the cross-store [StoredFormat] on purpose: that classifier is shared with the
 * other stores (still format 1), so a single global version number cannot retire the seed's v1
 * without also stranding them.
 *
 * HEADER BINDING. The version, the Argon2 parameters and the salt travel in the clear (the parameters
 * so a future device can open a vault written with any cost). They are bound into the ciphertext as GCM
 * additional-authenticated-data, so flipping any of them makes [open] fail with a tag error rather than
 * silently derive a different key. Belt and braces over the fact that the salt and parameters already
 * feed the key derivation.
 */
object SeedEnvelope {

    /** The only seed envelope version this build writes and opens. */
    const val FORMAT_VERSION = 2

    /**
     * The Argon2id cost BOUNDS accepted from storage. The floor is OWASP's minimum (m ≥ 19 MiB, t ≥ 2,
     * p ≥ 1) so a tampered-down cost field cannot make the next unlock cheap to brute-force. The ceiling
     * is a sanity bound (well above any legitimate future increase) so a tampered-UP field, e.g.
     * argonMemKiB near Int.MAX in a rewritten seed file, cannot force a multi-TiB allocation inside
     * Argon2 before the GCM tag can reject it (a denial-of-service on the unlock).
     * Both are checked BEFORE any key derivation. The shipped defaults (64 MiB / 3 / 1) sit inside them;
     * [seal] always writes the current code defaults, never a value read back from a file.
     */
    const val MIN_MEMORY_KIB = 19 * 1024
    const val MIN_ITERATIONS = 2
    const val MIN_PARALLELISM = 1
    const val MAX_MEMORY_KIB = 1024 * 1024    // 1 GiB, far above any sane cost, far below an OOM attack
    const val MAX_ITERATIONS = 64
    const val MAX_PARALLELISM = 64

    /**
     * The shortest passphrase [seal] will create a seal under. Enforced HERE, in core, so every
     * creation path (setup, restore, tests) shares one floor rather than each screen enforcing its own. [open] imposes no length:
     * it must accept whatever a seed was actually sealed under.
     */
    const val MIN_PASSPHRASE_LEN = 8

    private val AAD_PREFIX = "SimplySats-seed-env-v2".toByteArray(Charsets.US_ASCII)

    /**
     * The result of [seal]: the three ciphertext fields plus the plaintext header the app must persist.
     * [pwBlob] is the passphrase-wrapped data key; the app wraps THIS under the hardware Keystore key
     * before writing it. (Not a data class: it holds byte arrays, for which structural equality would
     * be misleading, and nothing compares these by value.)
     */
    class Sealed(
        val version: Int,
        val seedCt: ByteArray,
        val seedIv: ByteArray,
        val pwBlob: ByteArray,
        val salt: ByteArray,
        val params: SeedPassphraseWrap.Params,
    )

    /**
     * Seal [mnemonic] under [passphrase]. Generates a fresh random data key and salt, seals the
     * mnemonic in a [SeedVault], and passphrase-wraps the data key with the CURRENT code defaults ,
     * never parameters read from storage. Returns the fields the app persists. Refuses a passphrase
     * shorter than [MIN_PASSPHRASE_LEN] before deriving anything.
     */
    fun seal(mnemonic: String, passphrase: String): Sealed {
        require(passphrase.length >= MIN_PASSPHRASE_LEN) {
            "a seed passphrase must be at least $MIN_PASSPHRASE_LEN characters"
        }
        val dek = ByteArray(SeedPassphraseWrap.DATA_KEY_BYTES).also { SecureRandom().nextBytes(it) }
        try {
            val seedIv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val seedCt = SeedVault.seal(dek, seedIv, mnemonic)
            val salt = SeedPassphraseWrap.newSalt()
            val params = SeedPassphraseWrap.Params()          // current defaults only
            requireAcceptableParams(params)                   // our own defaults must sit within bounds
            val pwBlob = SeedPassphraseWrap.wrap(
                dek, passphrase, salt, params, aad(FORMAT_VERSION, params, salt),
            )
            return Sealed(FORMAT_VERSION, seedCt, seedIv, pwBlob, salt, params)
        } finally {
            dek.fill(0)
        }
    }

    /**
     * Recover the mnemonic. Refuses a version this build does not open and a parameter set outside the
     * accepted bounds BEFORE doing any work, then unwraps the data key (binding version+params+salt as
     * AAD) and opens the SeedVault. THROWS on a wrong passphrase, a tampered field or blob, an
     * out-of-bounds or mismatched parameter set, or a short/corrupt blob, never a partial result. The
     * caller wipes nothing here; the data key is wiped internally.
     */
    fun open(
        version: Int, seedCt: ByteArray, seedIv: ByteArray, pwBlob: ByteArray,
        salt: ByteArray, params: SeedPassphraseWrap.Params, passphrase: String,
    ): String {
        require(version == FORMAT_VERSION) { "unsupported seed envelope version $version" }
        requireAcceptableParams(params)
        val dek = SeedPassphraseWrap.unwrap(pwBlob, passphrase, salt, params, aad(version, params, salt))
        try {
            return SeedVault.open(dek, seedIv, seedCt)
        } finally {
            dek.fill(0)
        }
    }

    /**
     * As [open], but recovers the mnemonic into a WIPEABLE char array (via [SeedVault.openChars])
     * rather than an un-zeroable String, for the reveal/sign path
     * (docs/seed-wipe-s5.md). Same version and parameter checks,
     * same throwing on a wrong passphrase or a tampered field; the data key is wiped internally. The
     * caller owns and wipes the returned chars.
     */
    fun openChars(
        version: Int, seedCt: ByteArray, seedIv: ByteArray, pwBlob: ByteArray,
        salt: ByteArray, params: SeedPassphraseWrap.Params, passphrase: String,
    ): CharArray {
        require(version == FORMAT_VERSION) { "unsupported seed envelope version $version" }
        requireAcceptableParams(params)
        val dek = SeedPassphraseWrap.unwrap(pwBlob, passphrase, salt, params, aad(version, params, salt))
        try {
            return SeedVault.openChars(dek, seedIv, seedCt)
        } finally {
            dek.fill(0)
        }
    }

    /** Whether a seed file's declared version is one this build can open. Only [FORMAT_VERSION] is. */
    fun isSupportedVersion(declaredVersion: Int?): Boolean = declaredVersion == FORMAT_VERSION

    /** Throws [IllegalArgumentException] if [params] falls outside the accepted Argon2id bounds. */
    fun requireAcceptableParams(params: SeedPassphraseWrap.Params) {
        require(
            params.memoryKiB in MIN_MEMORY_KIB..MAX_MEMORY_KIB &&
                params.iterations in MIN_ITERATIONS..MAX_ITERATIONS &&
                params.parallelism in MIN_PARALLELISM..MAX_PARALLELISM,
        ) { "seed KDF parameters are outside the accepted bounds" }
    }

    /** The additional-authenticated-data that binds the plaintext header to the ciphertext. */
    fun aad(version: Int, params: SeedPassphraseWrap.Params, salt: ByteArray): ByteArray {
        val buf = ByteArrayOutputStream()
        buf.write(AAD_PREFIX)
        buf.write(be32(version))
        buf.write(be32(params.memoryKiB))
        buf.write(be32(params.iterations))
        buf.write(be32(params.parallelism))
        buf.write(salt)
        return buf.toByteArray()
    }

    private fun be32(v: Int): ByteArray =
        byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
}
