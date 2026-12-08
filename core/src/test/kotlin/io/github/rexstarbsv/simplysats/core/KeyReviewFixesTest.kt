// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The key fixes: each fix and the test that pins it. G1c messy words are in GoldVectorsTest. */
class KeyReviewFixesTest {

    private val words = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"

    @Test
    fun a_merkle_sibling_that_is_not_32_bytes_is_refused() {
        val leaf = ByteArray(32) { 1 }
        assertFailsWith<IllegalArgumentException> { Merkle.fold(leaf, 0, listOf(ByteArray(31))) }
        assertFailsWith<IllegalArgumentException> { Merkle.fold(leaf, 0, listOf(ByteArray(33))) }
        assertNotNull(Merkle.fold(leaf, 0, listOf(ByteArray(32))))
        assertNotNull(Merkle.fold(leaf, 0, listOf<ByteArray?>(null)))
    }

    @Test
    fun the_old_loose_xpub_parser_is_gone_and_the_strict_one_refuses_an_xprv() {
        val account = Keygen.account(words)
        assertFailsWith<ExtendedFormat.Refused> { ExtendedFormat.parseXpub(account.xprv()) }
        assertTrue(Bip32.Companion::class.java.methods.none { it.name == "fromXpub" })
    }

    @Test
    fun errors_never_carry_the_typed_input() {
        val secret = "secretword"
        val e1 = assertFailsWith<IllegalArgumentException> { Bip39.mnemonicToEntropy("$secret $words") }
        assertFalse(e1.message.orEmpty().contains(secret))
        val e2 = assertFailsWith<IllegalArgumentException> { Bip39Wordlist.indexOf(secret) }
        assertFalse(e2.message.orEmpty().contains(secret))
        val e3 = assertFailsWith<IllegalArgumentException> { Base58.decode("1abc0def") }
        assertFalse(e3.message.orEmpty().contains("0"))
    }

    @Test
    fun base58_of_all_ones_is_that_many_zero_bytes() {
        assertContentEquals(ByteArray(1), Base58.decode("1"))
        assertContentEquals(ByteArray(3), Base58.decode("111"))
        assertContentEquals(byteArrayOf(0, 1), Base58.decode("12"))
        assertEquals("111", Base58.encode(ByteArray(3)))
    }

    @Test
    fun a_signature_is_low_s_strict_der_and_repeatable_across_many_keys() {
        for (i in 1..300) {
            val priv = BigInteger.valueOf(i.toLong() * 7919 + 13)
            val hash = Hex.decode(Hex.encode(Merkle.sha256d(byteArrayOf(i.toByte(), (i shr 8).toByte()))))
            val sig = Secp256k1.signDer(priv, hash)
            val pub = Secp256k1.pubKey(priv)
            assertTrue(Secp256k1.verifyDerStrict(pub, hash, sig), "signature $i")
            assertContentEquals(sig, Secp256k1.signDer(priv, hash), "signature $i is deterministic")
        }
    }

    @Test
    fun the_seal_provider_takes_a_real_point_a_real_address_and_a_real_signer_key() {
        val seals = InkanSealProvider()
        val account = Keygen.account(words)
        seals.wallet(account.pubKey)
        val offCurveX = (1..200).map { ByteArray(32).also { b -> b[31] = it.toByte() } }.first { x -> runCatching { Secp256k1.decodePoint(byteArrayOf(2) + x) }.isFailure }
        assertFailsWith<IllegalArgumentException> { seals.wallet(byteArrayOf(2) + offCurveX) }
        assertFailsWith<IllegalArgumentException> { seals.address("not an address") }
        assertFailsWith<IllegalArgumentException> { seals.address(account.xprv()) }
        seals.address(Keygen.address(account, Keygen.RECEIVE, 0))
        assertFailsWith<IllegalArgumentException> { seals.signer("xyz") }
        assertFailsWith<IllegalArgumentException> { seals.signer("04" + "5a".repeat(32)) }
        seals.signer("02" + "5a".repeat(32))
    }

    @Test
    fun a_signing_account_key_equals_the_old_variable_time_result() {
        val k = BigInteger("123456789abcdef", 16)
        assertContentEquals(Secp256k1.G.multiply(k).normalize().getEncoded(true), Secp256k1.pubKey(k))
    }
}
