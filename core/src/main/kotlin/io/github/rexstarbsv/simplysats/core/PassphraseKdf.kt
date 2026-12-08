// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.text.Normalizer

/**
 * Passphrase → 32-byte key via Argon2id. This is the UNIVERSAL protection floor for the seed: it
 * needs no biometric, no secure hardware, no lock screen, and runs on old Android, so a repurposed
 * offline phone with none of those can still protect its seed. Biometric / Keystore hardening is an
 * optional convenience layered on top (see [SeedPassphraseWrap], wrapped in turn under Vault's
 * hardware-Keystore key); the passphrase is always the root and the always-available fallback.
 *
 * Deterministic given (passphrase, salt, params), so it is pinned by a fixed known-answer vector.
 * The passphrase is NFKD-normalised, matching how seeds/passphrases are normalised elsewhere.
 *
 * Defaults are tuned to finish in a couple of seconds on modest/old hardware without OOM; they are
 * stored alongside the ciphertext so a future device can raise them without breaking old vaults.
 */
object PassphraseKdf {
    const val DEFAULT_MEMORY_KIB = 65536   // 64 MiB, memory-hard but safe on low-RAM phones
    const val DEFAULT_ITERATIONS = 3
    const val DEFAULT_PARALLELISM = 1
    const val KEY_BYTES = 32

    fun deriveKey(passphrase: String, salt: ByteArray,
                  memoryKiB: Int = DEFAULT_MEMORY_KIB,
                  iterations: Int = DEFAULT_ITERATIONS,
                  parallelism: Int = DEFAULT_PARALLELISM): ByteArray {
        val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withMemoryAsKB(memoryKiB)
            .withIterations(iterations)
            .withParallelism(parallelism)
            .withSalt(salt)
            .build()
        val generator = Argon2BytesGenerator().apply { init(params) }
        val out = ByteArray(KEY_BYTES)
        val normalized = Normalizer.normalize(passphrase, Normalizer.Form.NFKD)
        generator.generateBytes(normalized.toByteArray(Charsets.UTF_8), out)
        return out
    }
}
