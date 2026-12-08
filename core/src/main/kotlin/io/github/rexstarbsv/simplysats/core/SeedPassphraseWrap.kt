// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The passphrase layer of the device seed's envelope. The 32-byte data key that seals the
 * mnemonic ([SeedVault]) is itself wrapped under a key DERIVED FROM THE USER'S PASSPHRASE via Argon2id
 * ([PassphraseKdf]), so the seed cannot be unsealed by anyone who merely holds the unlocked phone or a
 * copy of its files, they must also supply the passphrase.
 *
 * In [vault.Vault] this wrap sits UNDER the hardware-Keystore wrap, so unsealing
 * needs BOTH a user secret (the passphrase) AND the device's secure hardware. The passphrase is the
 * root, it works with no biometric, no secure hardware and no lock screen, on any phone, and the
 * Keystore is defence-in-depth on top (PassphraseKdf's own note says the same). A data key wrapped by
 * the Keystore key ALONE would release to anything on an unlocked device, so the seed would unseal
 * with no user authentication at all.
 *
 * Pure JVM (javax.crypto + the BouncyCastle Argon2 inside PassphraseKdf) so it unit-tests directly ,
 * the same discipline as [SeedVault]; the Android layer owns only persistence and the Keystore wrap.
 *
 * NONCE OWNERSHIP. The derived key is DETERMINISTIC in (passphrase, salt, params), so the IV is the
 * only thing keeping two wraps distinct, and GCM nonce reuse under one key is catastrophic (keystream
 * reuse + authentication-subkey recovery). So [wrap] GENERATES the IV itself and returns it prepended
 * to the ciphertext (`iv ‖ ct+tag`); a caller never supplies or stores an IV and so can never reuse
 * one. This mirrors [SealedFile], which likewise refuses a caller-chosen IV.
 * (This is the one place the [SeedVault] shape would be unsafe to copy: SeedVault seals under a FRESH
 * RANDOM data key each time, so its caller IV cannot cause keystream reuse; here the key is derived.)
 *
 * The Argon2 parameters are carried alongside the ciphertext so a future device can open a vault
 * written with any cost; the Vault integration must (a) floor the params it accepts and (b) never
 * re-WRAP with storage-sourced params, only read them to OPEN, and should pass the format version +
 * params + salt as [aad] so any tampering of those plaintext fields fails loudly here.
 *
 * Authenticated by AES-256-GCM: a wrong passphrase, wrong params/salt/aad, or any tampering (ciphertext
 * OR the embedded IV) fails [unwrap] with a GCM tag error, no partial, re-guessable output, exactly
 * as a wrong key fails [SeedVault.open].
 */
object SeedPassphraseWrap {
    const val SALT_BYTES = 16
    const val IV_BYTES = 12
    const val DATA_KEY_BYTES = 32
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val GCM_TAG_BYTES = GCM_TAG_BITS / 8

    /**
     * The Argon2id cost carried with a wrapped blob, so a device can open a vault written with ANY
     * cost (and a later device can raise the defaults). Defaults mirror [PassphraseKdf]. The caller at
     * the trust boundary (Vault) must reject storage-sourced params below a safe floor.
     */
    data class Params(
        val memoryKiB: Int = PassphraseKdf.DEFAULT_MEMORY_KIB,
        val iterations: Int = PassphraseKdf.DEFAULT_ITERATIONS,
        val parallelism: Int = PassphraseKdf.DEFAULT_PARALLELISM,
    )

    /** A fresh random salt for a new vault (stored, stable for the life of that vault). */
    fun newSalt(): ByteArray = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }

    /**
     * Wrap [dataKey] (the 32-byte seed data key) under Argon2id([passphrase], [salt], [params]) with
     * AES-256-GCM. Returns `iv ‖ ciphertext+tag`: this function owns the fresh random IV so a caller
     * can never reuse one with the deterministic derived key. [aad] (default empty) is
     * authenticated-but-not-encrypted, pass the format version + params + salt to bind them. The
     * passphrase is NFKD-normalised inside [PassphraseKdf]. An empty passphrase is refused.
     */
    fun wrap(dataKey: ByteArray, passphrase: String, salt: ByteArray,
             params: Params = Params(), aad: ByteArray = ByteArray(0)): ByteArray {
        require(dataKey.size == DATA_KEY_BYTES) { "data key must be $DATA_KEY_BYTES bytes" }
        require(passphrase.isNotEmpty()) { "a seed passphrase must not be empty" }
        require(salt.size == SALT_BYTES) { "salt must be $SALT_BYTES bytes" }
        val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
        val pek = PassphraseKdf.deriveKey(passphrase, salt, params.memoryKiB, params.iterations, params.parallelism)
        try {
            val cipher = Cipher.getInstance(TRANSFORM).apply {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(pek, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
                if (aad.isNotEmpty()) updateAAD(aad)
            }
            return iv + cipher.doFinal(dataKey)
        } finally {
            pek.fill(0)
        }
    }

    /**
     * Recover the 32-byte data key from an `iv ‖ ciphertext+tag` blob produced by [wrap]. THROWS on a
     * wrong passphrase, wrong params/salt/[aad], a tampered blob or IV, or a malformed/short blob; the
     * caller treats ANY failure as "wrong passphrase", never as a partial result. [aad] must equal
     * whatever [wrap] was given. Same fail-shape as [SeedVault.open].
     */
    fun unwrap(blob: ByteArray, passphrase: String, salt: ByteArray,
               params: Params = Params(), aad: ByteArray = ByteArray(0)): ByteArray {
        require(passphrase.isNotEmpty()) { "a seed passphrase must not be empty" }
        require(salt.size == SALT_BYTES) { "salt must be $SALT_BYTES bytes" }
        require(blob.size >= IV_BYTES + GCM_TAG_BYTES) { "wrapped blob is too short to be valid" }
        val iv = blob.copyOfRange(0, IV_BYTES)
        val ct = blob.copyOfRange(IV_BYTES, blob.size)
        val pek = PassphraseKdf.deriveKey(passphrase, salt, params.memoryKiB, params.iterations, params.parallelism)
        try {
            val cipher = Cipher.getInstance(TRANSFORM).apply {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(pek, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
                if (aad.isNotEmpty()) updateAAD(aad)
            }
            val dek = cipher.doFinal(ct)
            check(dek.size == DATA_KEY_BYTES) { "unwrapped data key is not $DATA_KEY_BYTES bytes" }
            return dek
        } finally {
            pek.fill(0)
        }
    }
}
