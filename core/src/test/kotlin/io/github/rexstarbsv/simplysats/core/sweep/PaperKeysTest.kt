// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.Base58
import io.github.rexstarbsv.simplysats.core.Bip38
import io.github.rexstarbsv.simplysats.core.Chain
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Secp256k1
import io.github.rexstarbsv.simplysats.core.Wif
import org.bouncycastle.crypto.generators.SCrypt
import java.math.BigInteger
import java.security.MessageDigest
import java.util.Random
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Test-side BIP 38 encryption, written from the BIP and sharing no code with [Bip38], to make keys with leading zero bytes anywhere. */
object Bip38Maker {
    private fun sha256d(b: ByteArray) = MessageDigest.getInstance("SHA-256").let { it.digest(it.digest(b)) }
    private fun aes(key: ByteArray, data: ByteArray) = Cipher.getInstance("AES/ECB/NoPadding").also { it.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }.doFinal(data)
    fun be32(k: BigInteger) = ByteArray(32).also { val b = k.toByteArray(); System.arraycopy(b, maxOf(0, b.size - 32), it, 32 - minOf(32, b.size), minOf(32, b.size)) }

    private fun pub(k: BigInteger, compressed: Boolean) = if (compressed) Secp256k1.pubKey(k) else Secp256k1.mulG(k).getEncoded(false)
    private fun addressHash(k: BigInteger, compressed: Boolean, version: Int) =
        sha256d(Address.p2pkh(pub(k, compressed), version).toByteArray(Charsets.US_ASCII)).copyOfRange(0, 4)

    /** The plain form (6PR for uncompressed, 6PY for compressed). */
    fun plain(key: BigInteger, compressed: Boolean, passphrase: String, version: Int = 0): String {
        val ah = addressHash(key, compressed, version)
        val d = SCrypt.generate(passphrase.toByteArray(), ah, 16384, 8, 8, 64)
        val kb = be32(key)
        val x = ByteArray(32) { (kb[it].toInt() xor d[it].toInt()).toByte() }
        val enc = aes(d.copyOfRange(32, 64), x)
        return Base58.encodeCheck(byteArrayOf(1, 0x42, if (compressed) 0xE0.toByte() else 0xC0.toByte()) + ah + enc)
    }

    /** The factors of an EC-multiplied key: the pass factor from the owner's passphrase and salt, factorb from [seedb]. */
    class Factors(val passFactor: ByteArray, val factorB: ByteArray, val key: BigInteger)

    fun prefactor(passphrase: String, ownerSalt: ByteArray) = SCrypt.generate(passphrase.toByteArray(), ownerSalt, 16384, 8, 8, 32)

    fun factors(prefactor: ByteArray, ownerEntropy: ByteArray, lot: Boolean, seedb: ByteArray): Factors {
        val pf = if (lot) sha256d(prefactor + ownerEntropy) else prefactor
        val fb = sha256d(seedb)
        return Factors(pf, fb, BigInteger(1, pf).multiply(BigInteger(1, fb)).mod(Secp256k1.N))
    }

    /** The EC-multiplied form (6PR or 6PY too, type byte 0x43). [ownerEntropy] is 8 bytes (salt, or 4 bytes of salt and 4 of lot and sequence). */
    fun ecMultiplied(passphrase: String, ownerEntropy: ByteArray, seedb: ByteArray, compressed: Boolean, lot: Boolean, version: Int = 0): String {
        val salt = if (lot) ownerEntropy.copyOfRange(0, 4) else ownerEntropy
        val f = factors(prefactor(passphrase, salt), ownerEntropy, lot, seedb)
        val passPoint = Secp256k1.decodePoint(Secp256k1.pubKey(BigInteger(1, f.passFactor)))
        val generated = passPoint.multiply(BigInteger(1, f.factorB)).normalize().getEncoded(compressed)
        val ah = sha256d(Address.p2pkh(generated, version).toByteArray(Charsets.US_ASCII)).copyOfRange(0, 4)
        val d = SCrypt.generate(passPoint.normalize().getEncoded(true), ah + ownerEntropy, 1024, 1, 1, 64)
        val h1 = d.copyOfRange(0, 32)
        val key = d.copyOfRange(32, 64)
        val part1 = aes(key, ByteArray(16) { (seedb[it].toInt() xor h1[it].toInt()).toByte() })
        val second = ByteArray(16) { i -> ((if (i < 8) part1[8 + i].toInt() else seedb[16 + i - 8].toInt()) xor h1[16 + i].toInt()).toByte() }
        val part2 = aes(key, second)
        val flag = (if (compressed) 0x20 else 0) or (if (lot) 0x04 else 0)
        return Base58.encodeCheck(byteArrayOf(1, 0x43, flag.toByte()) + ah + ownerEntropy + part1.copyOfRange(0, 8) + part2)
    }
}

/** Paper keys: WIF both kinds, the networks, and BIP 38 of both kinds with leading zero bytes in the key and in every intermediate. */
class PaperKeysTest {
    private val random = Random(38)

    private fun keyWithZeros(zeros: Int): BigInteger {
        val b = ByteArray(32).also { random.nextBytes(it) }
        for (i in 0 until zeros) b[i] = 0
        if (b[zeros] == 0.toByte()) b[zeros] = 0x2b
        return BigInteger(1, b)
    }

    @Test
    fun `plain BIP 38 round trips for keys with leading zero bytes, compressed and not`() {
        for (zeros in 0..3) for (compressed in listOf(true, false)) {
            val key = keyWithZeros(zeros)
            val enc = Bip38Maker.plain(key, compressed, "pässword $zeros")
            val got = Bip38.decrypt(enc, "pässword $zeros")
            assertEquals(Hex.encode(Bip38Maker.be32(key)), Hex.encode(Bip38Maker.be32(got.privateKey)), "$zeros zero bytes")
            assertEquals(compressed, got.compressed)
            assertEquals(zeros, Bip38Maker.be32(got.privateKey).takeWhile { it == 0.toByte() }.size)
        }
    }

    private fun ecRoundTrip(what: String, passphrase: String, ownerEntropy: ByteArray, seedb: ByteArray, compressed: Boolean, lot: Boolean): Bip38Maker.Factors {
        val enc = Bip38Maker.ecMultiplied(passphrase, ownerEntropy, seedb, compressed, lot)
        val salt = if (lot) ownerEntropy.copyOfRange(0, 4) else ownerEntropy
        val f = Bip38Maker.factors(Bip38Maker.prefactor(passphrase, salt), ownerEntropy, lot, seedb)
        val got = Bip38.decrypt(enc, passphrase)
        assertEquals(Hex.encode(Bip38Maker.be32(f.key)), Hex.encode(Bip38Maker.be32(got.privateKey)), what)
        assertEquals(compressed, got.compressed, what)
        assertEquals(if (compressed) got.compressedAddress else got.uncompressedAddress, Address.p2pkh(
            if (compressed) Secp256k1.pubKey(got.privateKey) else Secp256k1.mulG(got.privateKey).getEncoded(false), 0), what)
        return f
    }

    @Test
    fun `EC-multiplied keys decrypt with a zero byte in the pass factor, the factor b and the final key`() {
        val pass = "TestingOneTwoThree"
        val salt = ByteArray(4).also { random.nextBytes(it) }
        val prefactor = Bip38Maker.prefactor(pass, salt)
        // a lot and sequence that give a pass factor with a leading zero byte (1 in 256 of them: a cheap search on one scrypt)
        var lotSeq = ByteArray(4)
        var n = 0
        while (true) {
            lotSeq = byteArrayOf((n shr 8).toByte(), n.toByte(), 0, 1)
            val pf = Bip38Maker.factors(prefactor, salt + lotSeq, true, ByteArray(24)).passFactor
            if (pf[0] == 0.toByte()) break
            n++
        }
        val owner = salt + lotSeq
        val seed0 = ByteArray(24).also { random.nextBytes(it) }
        // a seedb that gives each of the other intermediates a leading zero byte
        fun seedWhere(test: (Bip38Maker.Factors) -> Boolean): ByteArray {
            while (true) {
                val s = ByteArray(24).also { random.nextBytes(it) }
                if (test(Bip38Maker.factors(prefactor, owner, true, s))) return s
            }
        }
        val zeroFactorB = seedWhere { it.factorB[0] == 0.toByte() }
        val zeroKey = seedWhere { Bip38Maker.be32(it.key)[0] == 0.toByte() }
        for (compressed in listOf(true, false)) {
            val f1 = ecRoundTrip("pass factor with a zero byte", pass, owner, seed0, compressed, lot = true)
            assertEquals(0.toByte(), f1.passFactor[0])
            val f2 = ecRoundTrip("factor b with a zero byte", pass, owner, zeroFactorB, compressed, lot = true)
            assertEquals(0.toByte(), f2.factorB[0])
            assertEquals(0.toByte(), f2.passFactor[0])
            val f3 = ecRoundTrip("final key with a zero byte", pass, owner, zeroKey, compressed, lot = true)
            assertEquals(0.toByte(), Bip38Maker.be32(f3.key)[0])
            ecRoundTrip("no lot, no zero", pass, salt + ByteArray(4), seed0, compressed, lot = false)
        }
    }

    @Test
    fun `the gold set holds the zero byte cases for every fixed width value`() {
        val dir = generateSequence(java.io.File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }.first { java.io.File(it, "gold/GOLD.md").isFile }
        val text = java.io.File(dir, "gold/g4-bip38-extra.json").readText()
        for (what in listOf("private key with one leading zero byte", "private key with two leading zero bytes", "passfactor with a leading zero byte",
            "factorb with a leading zero byte", "final private key with a leading zero byte", "final private key with two leading zero bytes")) {
            assertTrue(text.contains(what), what)
        }
    }

    @Test
    fun `a wrong passphrase, a damaged key and a key for another network are told apart`() {
        val key = keyWithZeros(1)
        val enc = Bip38Maker.plain(key, true, "right")
        assertFailsWith<Bip38.WrongPassphrase> { Bip38.decrypt(enc, "wrong") }
        assertFailsWith<Bip38.WrongPassphrase> { Bip38.decrypt(enc, "right", Address.P2PKH_TESTNET) }
        val damaged = enc.dropLast(1) + (if (enc.last() == 'A') 'B' else 'A')
        assertFailsWith<Bip38.Damaged> { Bip38.decrypt(damaged, "right") }
        assertFailsWith<Bip38.Damaged> { Bip38.decrypt(enc.dropLast(3), "right") }
        assertFailsWith<Bip38.Damaged> { Bip38.decrypt("not a key", "right") }
        val d = Base58.decodeCheck(enc).also { it[2] = 0x11 }
        assertFailsWith<Bip38.Damaged> { Bip38.decrypt(Base58.encodeCheck(d), "right") }
        val test = Bip38Maker.ecMultiplied("pw", ByteArray(8) { 3 }, ByteArray(24) { 5 }, true, false, version = Address.P2PKH_TESTNET)
        assertEquals(true, Bip38.decrypt(test, "pw", Address.P2PKH_TESTNET).compressed)
        assertFailsWith<Bip38.WrongPassphrase> { Bip38.decrypt(test, "pw") }
        assertTrue(Bip38.looksLikeKey(enc) && Bip38.looksLikeKey(test))
        assertFalse(Bip38.looksLikeKey(damaged) || Bip38.looksLikeKey("KwDiBf89QgGbjEhKnhXJuH7LrciVrZi3qYjgd9M7rFU73sVHnoWn"))
    }

    @Test
    fun `WIF of both kinds gives both addresses for an uncompressed key, and refuses another network with the reason`() {
        val k = keyWithZeros(2)
        val compressed = Wif.encode(k, true)
        val uncompressed = Wif.encode(k, false)
        assertTrue(compressed[0] == 'K' || compressed[0] == 'L')
        assertEquals('5', uncompressed[0])
        val c = Wif.decode(compressed)
        val u = Wif.decode(uncompressed)
        assertTrue(c.compressed && !u.compressed)
        assertEquals(listOf(c.compressedAddress), c.sweepAddresses)
        assertEquals(listOf(u.uncompressedAddress, u.compressedAddress), u.sweepAddresses)
        assertEquals(c.compressedAddress, u.compressedAddress)
        assertEquals(listOf(33), c.sweepPubKeys().map { it.size })
        assertEquals(listOf(65, 33), u.sweepPubKeys().map { it.size })
        assertFalse(c.toString().contains(compressed) || u.toString().contains("5"))
        // a test network key on mainnet, and a mainnet key on a test network
        val testnet = Base58.encodeCheck(byteArrayOf(0xEF.toByte()) + Bip38Maker.be32(k) + byteArrayOf(1))
        assertEquals(Wif.Why.OTHER_NETWORK, assertFailsWith<Wif.Refused> { Wif.decode(testnet) }.why)
        assertEquals(Wif.Why.OTHER_NETWORK, assertFailsWith<Wif.Refused> { Wif.decode(compressed, Chain.REGTEST) }.why)
        assertTrue(Wif.decode(testnet, Chain.REGTEST).compressed)
        assertEquals(Wif.Why.NOT_BASE58, assertFailsWith<Wif.Refused> { Wif.decode(compressed.dropLast(1) + "1") }.why)
        assertEquals(Wif.Why.NOT_A_KEY, assertFailsWith<Wif.Refused> { Wif.decode(Base58.encodeCheck(byteArrayOf(0x05) + Bip38Maker.be32(k))) }.why)
        assertEquals(Wif.Why.LENGTH, assertFailsWith<Wif.Refused> { Wif.decode(Base58.encodeCheck(byteArrayOf(0x80.toByte()) + Bip38Maker.be32(k) + byteArrayOf(1, 1))) }.why)
        assertEquals(Wif.Why.FLAG, assertFailsWith<Wif.Refused> { Wif.decode(Base58.encodeCheck(byteArrayOf(0x80.toByte()) + Bip38Maker.be32(k) + byteArrayOf(2))) }.why)
        assertEquals(Wif.Why.RANGE, assertFailsWith<Wif.Refused> { Wif.decode(Base58.encodeCheck(byteArrayOf(0x80.toByte()) + ByteArray(32))) }.why)
    }
}
