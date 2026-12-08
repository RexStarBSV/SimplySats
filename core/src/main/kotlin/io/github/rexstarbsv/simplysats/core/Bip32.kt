// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import org.bouncycastle.crypto.digests.RIPEMD160Digest
import java.math.BigInteger
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * BIP32 hierarchical deterministic keys (mainnet), matching bitcoinx's derivation and extended-key
 * serialisation. A node carries either a private scalar (private node) or only a public point
 * (public node, e.g. a parsed xpub). Hardened derivation requires a private node.
 */
class Bip32(
    val privKey: BigInteger?,          // null for a public-only node
    val pubKey: ByteArray,             // 33-byte compressed public key
    val chainCode: ByteArray,          // 32 bytes
    val depth: Int,
    val parentFingerprint: ByteArray,  // 4 bytes
    val childNumber: Long,             // 32-bit
) {
    companion object {
        const val HARDENED = 0x80000000L
        private val VERSION_XPRV = intArrayOf(0x04, 0x88, 0xAD, 0xE4)
        private val VERSION_XPUB = intArrayOf(0x04, 0x88, 0xB2, 0x1E)

        fun fromSeed(seed: ByteArray): Bip32 {
            val i = hmacSha512("Bitcoin seed".toByteArray(Charsets.UTF_8), seed)
            val il = i.copyOfRange(0, 32)
            val ir = i.copyOfRange(32, 64)
            val k = BigInteger(1, il)
            i.fill(0)
            il.fill(0)
            require(k > BigInteger.ZERO && k < Secp256k1.N) { "invalid master key" }
            return Bip32(k, Secp256k1.pubKey(k), ir, 0, ByteArray(4), 0L)
        }

        private fun hmacSha512(key: ByteArray, data: ByteArray): ByteArray {
            val mac = Mac.getInstance("HmacSHA512")
            mac.init(SecretKeySpec(key, "HmacSHA512"))
            return mac.doFinal(data)
        }

        private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
        private fun hash160(b: ByteArray): ByteArray {
            val sha = sha256(b)
            val r = RIPEMD160Digest()
            r.update(sha, 0, sha.size)
            val out = ByteArray(20)
            r.doFinal(out, 0)
            return out
        }
        private fun ser32(v: Long): ByteArray = byteArrayOf(
            ((v ushr 24) and 0xffL).toByte(), ((v ushr 16) and 0xffL).toByte(),
            ((v ushr 8) and 0xffL).toByte(), (v and 0xffL).toByte())
        private fun ser256(v: BigInteger): ByteArray {
            val b = v.toByteArray()
            val out = ByteArray(32)
            if (b.size <= 32) System.arraycopy(b, 0, out, 32 - b.size, b.size)
            else System.arraycopy(b, b.size - 32, out, 0, 32)
            return out
        }
    }

    fun fingerprint(): ByteArray = hash160(pubKey).copyOfRange(0, 4)

    /** Derive a child. Indices >= HARDENED are hardened (require a private node). */
    fun child(index: Long): Bip32 {
        val hardened = index >= HARDENED
        val data: ByteArray
        if (hardened) {
            requireNotNull(privKey) { "cannot hardened-derive from a public node" }
            data = ByteArray(37).also {
                it[0] = 0
                System.arraycopy(ser256(privKey), 0, it, 1, 32)
                System.arraycopy(ser32(index), 0, it, 33, 4)
            }
        } else {
            data = ByteArray(37).also {
                System.arraycopy(pubKey, 0, it, 0, 33)
                System.arraycopy(ser32(index), 0, it, 33, 4)
            }
        }
        val i = hmacSha512(chainCode, data)
        val il = BigInteger(1, i.copyOfRange(0, 32))
        val ir = i.copyOfRange(32, 64)
        i.fill(0)
        data.fill(0)
        require(il < Secp256k1.N) { "invalid child (IL >= N)" }
        return if (privKey != null) {
            val childK = il.add(privKey).mod(Secp256k1.N)
            require(childK > BigInteger.ZERO) { "invalid child key (zero)" }
            Bip32(childK, Secp256k1.pubKey(childK), ir, depth + 1, fingerprint(), index)
        } else {
            val childPoint = Secp256k1.pointAddTweak(Secp256k1.decodePoint(pubKey), il)
            Bip32(null, Secp256k1.compress(childPoint), ir, depth + 1, fingerprint(), index)
        }
    }

    fun derivePath(path: List<Long>): Bip32 {
        var node = this
        for (n in path) node = node.child(n)
        return node
    }

    private fun serialize(version: IntArray, keyData: ByteArray): String {
        val out = ByteArray(78)
        for (j in 0 until 4) out[j] = version[j].toByte()
        out[4] = depth.toByte()
        System.arraycopy(parentFingerprint, 0, out, 5, 4)
        System.arraycopy(ser32(childNumber), 0, out, 9, 4)
        System.arraycopy(chainCode, 0, out, 13, 32)
        System.arraycopy(keyData, 0, out, 45, 33)
        return Base58.encodeCheck(out)
    }

    fun xpub(): String = serialize(VERSION_XPUB, pubKey)

    fun xprv(): String {
        requireNotNull(privKey) { "public node has no xprv" }
        val keyData = ByteArray(33)
        keyData[0] = 0
        System.arraycopy(ser256(privKey), 0, keyData, 1, 32)
        return serialize(VERSION_XPRV, keyData)
    }
}
