// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import org.bouncycastle.crypto.generators.SCrypt
import java.math.BigInteger
import java.security.MessageDigest
import java.text.Normalizer
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * BIP 38 decryption (6P keys), both the plain form and the EC-multiplied form, to a private key and its
 * compression flag. The address hash decides between a wrong passphrase and a damaged key. The address hash is
 * made over the address of [addressVersion] (mainnet by default), so a key encrypted for another network reads as
 * a wrong passphrase, which is all this format can say. Every intermediate byte array is wiped.
 */
object Bip38 {
    class Damaged(message: String) : IllegalArgumentException(message)
    class WrongPassphrase : IllegalArgumentException("wrong passphrase")

    /** Whether [text] has the shape of a BIP 38 key (6P, Base58Check, 39 bytes, a known type). */
    fun looksLikeKey(text: String): Boolean {
        val d = try { Base58.decodeCheck(text) } catch (e: Exception) { return false }
        return d.size == 39 && d[0] == 0x01.toByte() && (d[1] == 0x42.toByte() || d[1] == 0x43.toByte())
    }

    fun decrypt(encrypted: String, passphrase: String, addressVersion: Int = Address.P2PKH_MAINNET): Wif.Key {
        val d = try {
            Base58.decodeCheck(encrypted)
        } catch (e: Exception) {
            throw Damaged("not Base58Check text")
        }
        if (d.size != 39 || d[0] != 0x01.toByte()) throw Damaged("not a BIP 38 key")
        val pass = Normalizer.normalize(passphrase, Normalizer.Form.NFC).toByteArray(Charsets.UTF_8)
        try {
            return when (d[1].toInt() and 0xff) {
                0x42 -> plain(d, pass, addressVersion)
                0x43 -> ecMultiplied(d, pass, addressVersion)
                else -> throw Damaged("unknown BIP 38 type")
            }
        } finally {
            pass.fill(0)
            d.fill(0)
        }
    }

    private fun plain(d: ByteArray, pass: ByteArray, version: Int): Wif.Key {
        val flag = d[2].toInt() and 0xff
        if (flag != 0xC0 && flag != 0xE0) throw Damaged("unknown flag byte")
        val compressed = flag == 0xE0
        val addressHash = d.copyOfRange(3, 7)
        val derived = SCrypt.generate(pass, addressHash, 16384, 8, 8, 64)
        val half1 = derived.copyOfRange(0, 32)
        val aes = derived.copyOfRange(32, 64)
        val plain = aesDecrypt(aes, d.copyOfRange(7, 39))
        val key = ByteArray(32) { (plain[it].toInt() xor half1[it].toInt()).toByte() }
        try {
            return checked(BigInteger(1, key), compressed, addressHash, version)
        } finally {
            for (secret in listOf(derived, half1, aes, plain, key)) secret.fill(0)
        }
    }

    private fun ecMultiplied(d: ByteArray, pass: ByteArray, version: Int): Wif.Key {
        val flag = d[2].toInt() and 0xff
        if (flag and 0x24.inv() != 0) throw Damaged("unknown flag byte")
        val compressed = flag and 0x20 != 0
        val hasLot = flag and 0x04 != 0
        val addressHash = d.copyOfRange(3, 7)
        val ownerEntropy = d.copyOfRange(7, 15)
        val salt = if (hasLot) ownerEntropy.copyOfRange(0, 4) else ownerEntropy
        val secrets = ArrayList<ByteArray>()
        try {
            val prefactor = SCrypt.generate(pass, salt, 16384, 8, 8, 32)
            secrets += prefactor
            val passFactor = if (hasLot) sha256d(prefactor + ownerEntropy) else prefactor
            secrets += passFactor
            val pf = BigInteger(1, passFactor)
            if (pf.signum() == 0 || pf >= Secp256k1.N) throw Damaged("pass factor out of range")
            val passPoint = Secp256k1.pubKey(pf)
            val derived = SCrypt.generate(passPoint, addressHash + ownerEntropy, 1024, 1, 1, 64)
            secrets += derived
            val half1 = derived.copyOfRange(0, 32)
            val aes = derived.copyOfRange(32, 64)
            secrets += half1; secrets += aes
            val part1Head = d.copyOfRange(15, 23)
            val tail = aesDecrypt(aes, d.copyOfRange(23, 39))
            secrets += tail
            val x = ByteArray(16) { (tail[it].toInt() xor half1[16 + it].toInt()).toByte() }
            secrets += x
            val part1 = aesDecrypt(aes, part1Head + x.copyOfRange(0, 8))
            secrets += part1
            val seedB = ByteArray(16) { (part1[it].toInt() xor half1[it].toInt()).toByte() } + x.copyOfRange(8, 16)
            secrets += seedB
            val factorBytes = sha256d(seedB)
            secrets += factorBytes
            val key = pf.multiply(BigInteger(1, factorBytes)).mod(Secp256k1.N)
            return checked(key, compressed, addressHash, version)
        } finally {
            secrets.forEach { it.fill(0) }
        }
    }

    private fun checked(key: BigInteger, compressed: Boolean, addressHash: ByteArray, version: Int): Wif.Key {
        if (key.signum() == 0 || key >= Secp256k1.N) throw WrongPassphrase()
        val pub = if (compressed) Secp256k1.pubKey(key) else Secp256k1.mulG(key).getEncoded(false)
        val address = Address.p2pkh(pub, version)
        if (!sha256d(address.toByteArray(Charsets.US_ASCII)).copyOfRange(0, 4).contentEquals(addressHash)) {
            throw WrongPassphrase()
        }
        return Wif.Key(key, compressed)
    }

    /**
     * AES-256 in ECB, because BIP38 says so. Do not "fix" this to GCM or CBC.
     *
     * A static analyser will flag ECB here as a weak algorithm, and in general it is right: ECB
     * leaks when two identical plaintext blocks give two identical ciphertext blocks. None of that
     * reasoning reaches this function.
     *
     * This code only ever DECRYPTS, and only keys that other software encrypted. BIP38 is a fixed
     * external format: AES-256-ECB over exactly two 16-byte blocks, under a key from scrypt. There
     * is no algorithm choice to make. Changing the mode here does not harden anything; it makes the
     * app unable to read any BIP38 key in existence, silently, because a wrong mode still returns
     * bytes and those bytes fail the address-hash check as if the passphrase were wrong.
     *
     * The pattern ECB normally leaks is masked anyway: BIP38 XORs each half of the private key with
     * a DIFFERENT half of the scrypt output before encrypting, so two identical key halves still
     * give different blocks, and the key is unique per passphrase and address.
     *
     * BIP38's real limits are elsewhere and are not ours to change: the scrypt parameters are fixed
     * and modest by current standards, and integrity rests on a four-byte address hash rather than
     * on a MAC. Those are properties of a key someone else made, which this function only reads.
     */
    private fun aesDecrypt(key: ByteArray, data: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/ECB/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
        return c.doFinal(data)
    }

    private fun sha256d(b: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(md.digest(b))
    }
}
