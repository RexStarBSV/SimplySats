// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * User-supplied entropy (gesture samples, motion sensors, dice) folded into seed generation.
 *
 * THE ONLY PROPERTY THAT MATTERS is that it cannot make the seed worse. A naive "seed from the
 * gesture" is strictly weaker than the CSPRNG it replaces; a naive `sha256(user || csprng)` is
 * fine in practice but gives no argument about a chosen-input attacker. `mixEntropy` uses the
 * CSPRNG output as the HMAC KEY and the user's bytes as the MESSAGE, so the result is a PRF output
 * under a secret uniformly random key. An attacker who chooses, knows, or observes every byte of
 * the user contribution still faces output indistinguishable from random.
 *
 * These tests are written from the attacker's side wherever possible: the interesting cases are
 * empty input, all-zero input, attacker-chosen input, and repeated input — the shapes under which
 * a weak construction leaks.
 */
class UserEntropyMixTest {

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private val csprng16 = ByteArray(16) { it.toByte() }
    private val csprng32 = ByteArray(32) { (it * 7).toByte() }

    // ── the untouched path ──────────────────────────────────────────────────────────────────────

    @Test
    fun `no user entropy returns the csprng bytes exactly`() {
        assertContentEquals(csprng16, Bip39.mixEntropy(csprng16, null))
    }

    @Test
    fun `empty user entropy is the same as none`() {
        assertContentEquals(csprng16, Bip39.mixEntropy(csprng16, ByteArray(0)))
    }

    // ── the mixing path ─────────────────────────────────────────────────────────────────────────

    @Test
    fun `mixing preserves the requested entropy length`() {
        for (size in intArrayOf(16, 20, 24, 28, 32)) {
            val csprng = ByteArray(size) { it.toByte() }
            assertEquals(size, Bip39.mixEntropy(csprng, bytes(1, 2, 3)).size,
                "a $size-byte request must yield $size bytes")
        }
    }

    @Test
    fun `mixing actually changes the result`() {
        val mixed = Bip39.mixEntropy(csprng16, bytes(9, 9, 9))
        assertNotEquals(csprng16.toList(), mixed.toList(),
            "the user contribution was discarded — it is not being mixed at all")
    }

    @Test
    fun `the mix is deterministic for the same inputs`() {
        assertContentEquals(
            Bip39.mixEntropy(csprng16, bytes(4, 5, 6)),
            Bip39.mixEntropy(csprng16, bytes(4, 5, 6)))
    }

    @Test
    fun `a one-bit change in the user samples changes the whole output`() {
        val a = Bip39.mixEntropy(csprng32, bytes(0x10, 0x20, 0x30))
        val b = Bip39.mixEntropy(csprng32, bytes(0x10, 0x20, 0x31))
        assertNotEquals(a.toList(), b.toList())
        val differing = a.indices.count { a[it] != b[it] }
        assertTrue(differing > a.size / 4,
            "only $differing of ${a.size} bytes moved — the mix is not diffusing the input")
    }

    @Test
    fun `a different csprng draw with identical user samples gives a different seed`() {
        val a = Bip39.mixEntropy(ByteArray(16) { 1 }, bytes(7, 7, 7))
        val b = Bip39.mixEntropy(ByteArray(16) { 2 }, bytes(7, 7, 7))
        assertNotEquals(a.toList(), b.toList(),
            "the CSPRNG draw is not reaching the output — user input alone must never decide the seed")
    }

    // ── the attacker's cases ────────────────────────────────────────────────────────────────────

    @Test
    fun `all-zero user entropy still produces full-length unpredictable output`() {
        // The shape a dead sensor or a stuck touch digitiser produces: no real entropy at all.
        val mixed = Bip39.mixEntropy(csprng32, ByteArray(64))
        assertEquals(32, mixed.size)
        assertNotEquals(csprng32.toList(), mixed.toList())
        assertTrue(mixed.toSet().size > 8, "output collapsed to a near-constant: ${mixed.toSet().size} distinct bytes")
    }

    @Test
    fun `attacker-chosen user entropy cannot steer the seed to a chosen value`() {
        // An attacker who fully controls the contribution still cannot predict the result without
        // the CSPRNG key, so distinct chosen inputs must not collide onto one output.
        val seen = HashSet<List<Byte>>()
        for (i in 0 until 256) {
            seen.add(Bip39.mixEntropy(csprng32, bytes(i)).toList())
        }
        assertEquals(256, seen.size, "chosen inputs collided — the mix is not injective enough to be a PRF")
    }

    @Test
    fun `a very long gesture stream is accepted and does not truncate the output`() {
        val stream = ByteArray(50_000) { (it % 251).toByte() }
        assertEquals(32, Bip39.mixEntropy(csprng32, stream).size)
    }

    // ── end to end ──────────────────────────────────────────────────────────────────────────────

    @Test
    fun `a mnemonic generated with user entropy is a valid BIP39 phrase`() {
        for (strength in intArrayOf(128, 256)) {
            val words = Bip39.generateMnemonic(strength, "shake shake shake".toByteArray())
            assertTrue(Bip39.isValidMnemonic(words), "generated phrase failed its own checksum")
            assertEquals(if (strength == 128) 12 else 24, Bip39.normalizeWords(words).size)
        }
    }

    @Test
    fun `the default call is unchanged and still produces a valid phrase`() {
        val words = Bip39.generateMnemonic()
        assertEquals(12, Bip39.normalizeWords(words).size)
        assertTrue(Bip39.isValidMnemonic(words))
    }

    @Test
    fun `two generations with the same user entropy still differ`() {
        // The CSPRNG is redrawn every call, so repeating a gesture must not repeat a seed. This is
        // the failure that would matter most in the field: two users performing the same "random"
        // swipe must not land on the same wallet.
        val gesture = "identical gesture".toByteArray()
        val a = Bip39.generateMnemonic(128, gesture)
        val b = Bip39.generateMnemonic(128, gesture)
        assertNotEquals(a, b, "the same gesture produced the same seed twice — the CSPRNG is not being redrawn")
    }

    // ── cross-implementation vector ─────────────────────────────────────────────────────────────
    // Fixed literals for the (device, user) -> output mix, so a second implementation can be held to
    // them. Two implementations that each
    // merely "use HMAC-SHA512" can still disagree — on argument order, on which half is the key, on
    // truncation — and nothing would notice until two devices derived different wallets from one
    // gesture. A shared literal is the cheapest thing that cannot drift silently.

    @Test
    fun `the shared cross-implementation vector`() {
        val user = "mix-vector-1".toByteArray()
        assertEquals("f5bdaa9ea2ad714a0691e701c5f8f2af",
            Bip39.mixEntropy(ByteArray(16) { it.toByte() }, user).toHex())
        assertEquals("d17c26c02bf97198577f3ebab2692578be8466c0d9b6e7245619380faf692e76",
            Bip39.mixEntropy(ByteArray(32) { it.toByte() }, user).toHex())
    }

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
}
