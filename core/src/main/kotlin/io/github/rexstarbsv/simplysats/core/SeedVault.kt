// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The device seed at rest, AES-256-GCM under a caller-supplied 32-byte key, padded to a FIXED
 * plaintext length so the on-disk blob is a constant size regardless of whether a seed exists or how
 * long the mnemonic is. [open] throws (GCM tag failure) on a wrong key or a blob that was never
 * sealed.
 *
 * Pure JVM (javax.crypto) so it unit-tests directly. The Android [vault.Vault]
 * wraps the 32-byte key under a hardware-Keystore key (envelope encryption) and owns the IV and
 * persistence, the raw seal/format never depends on Android, so it is exercised on any JVM.
 */
object SeedVault {
    /** A 24-word mnemonic is ~215 bytes; 512 hides both length and presence with wide margin. */
    const val FIXED_PLAINTEXT = 512
    const val SEALED_SIZE = FIXED_PLAINTEXT + 16   // + 128-bit GCM tag; constant for every seed
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val VERSION = 1

    /** Seal [mnemonic] under [key] (32 bytes) with [iv] (12 bytes). Output is always [SEALED_SIZE]. */
    fun seal(key: ByteArray, iv: ByteArray, mnemonic: String): ByteArray {
        require(key.size == 32) { "seed key must be 32 bytes" }
        val cipher = Cipher.getInstance(TRANSFORM).apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        }
        return cipher.doFinal(pad(mnemonic.toByteArray(Charsets.UTF_8)))
    }

    /** Recover the mnemonic. THROWS on a wrong key, a tampered blob, or a random/never-sealed blob. */
    fun open(key: ByteArray, iv: ByteArray, ct: ByteArray): String {
        require(key.size == 32) { "seed key must be 32 bytes" }
        val cipher = Cipher.getInstance(TRANSFORM).apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        }
        return String(unpad(cipher.doFinal(ct)), Charsets.UTF_8)
    }

    // ── fixed-length padding: [1 version][2 len][payload][random fill] ───────────────────────────────
    private fun pad(payload: ByteArray): ByteArray {
        require(payload.size <= FIXED_PLAINTEXT - 3) { "seed too long to store" }
        val out = ByteArray(FIXED_PLAINTEXT).also { SecureRandom().nextBytes(it) }
        out[0] = VERSION.toByte()
        out[1] = (payload.size ushr 8).toByte()
        out[2] = payload.size.toByte()
        System.arraycopy(payload, 0, out, 3, payload.size)
        return out
    }

    private fun unpad(padded: ByteArray): ByteArray {
        require(padded.size == FIXED_PLAINTEXT) { "corrupt seed blob" }
        require((padded[0].toInt() and 0xff) == VERSION) { "unknown seed version" }
        val len = ((padded[1].toInt() and 0xff) shl 8) or (padded[2].toInt() and 0xff)
        require(len in 0..(FIXED_PLAINTEXT - 3)) { "corrupt seed blob" }
        return padded.copyOfRange(3, 3 + len)
    }
}
