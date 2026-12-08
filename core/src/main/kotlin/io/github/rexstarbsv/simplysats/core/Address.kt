// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import org.bouncycastle.crypto.digests.RIPEMD160Digest
import java.security.MessageDigest

/**
 * P2PKH address encoding, Base58Check(version ‖ hash160(pubkey)). BSV uses the same version bytes as
 * the original chain: 0x00 mainnet, 0x6f testnet. No cashaddr, no bech32.
 *
 * Pure JVM (BouncyCastle for RIPEMD160, JCE for SHA-256) so it unit-tests directly against vectors.
 */
object Address {
    const val P2PKH_MAINNET = 0x00
    const val P2PKH_TESTNET = 0x6f

    /** The P2PKH address for a compressed public key under [version] (0x00 mainnet / 0x6f testnet). */
    fun p2pkh(pubkey: ByteArray, version: Int): String {
        require(version in 0..0xff) { "bad address version" }
        return Base58.encodeCheck(byteArrayOf(version.toByte()) + hash160(pubkey))
    }

    /**
     * The P2PKH locking script for a destination ADDRESS under [version], or null if the address is not
     * a valid Base58Check P2PKH address for THIS network (validating where a
     * payment goes). Rejects a bad checksum or base58, the wrong length, and the WRONG network version
     * (so a testnet address cannot be paid on mainnet, or vice versa). Script is
     * `OP_DUP OP_HASH160 <h160> OP_EQUALVERIFY OP_CHECKSIG`, built from the address's hash160 directly.
     */
    fun scriptForP2pkhAddress(address: String, version: Int): ByteArray? {
        val payload = try { Base58.decodeCheck(address) } catch (e: Exception) { return null }
        if (payload.size != 21) return null                            // 1 version byte + 20-byte hash160
        if ((payload[0].toInt() and 0xff) != version) return null      // wrong network
        val hash160 = payload.copyOfRange(1, 21)
        return byteArrayOf(0x76, 0xa9.toByte(), 0x14) + hash160 + byteArrayOf(0x88.toByte(), 0xac.toByte())
    }

    /**
     * The P2PKH address a locking [script] pays under [version], or null when it is not exactly a P2PKH script. What a
     * screen shows for a payment it BUILT is read back from the output with this, so it is the address the output pays,
     * not the text a field held when the payment was prepared.
     */
    fun addressOfP2pkhScript(script: ByteArray, version: Int): String? {
        if (version !in 0..0xff || !PreBroadcast.isP2pkh(script)) return null
        return Base58.encodeCheck(byteArrayOf(version.toByte()) + script.copyOfRange(3, 23))
    }

    /** RIPEMD160(SHA-256(bytes)), the standard Bitcoin hash160. */
    fun hash160(bytes: ByteArray): ByteArray {
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes)
        val r = RIPEMD160Digest()
        r.update(sha, 0, sha.size)
        val out = ByteArray(20)
        r.doFinal(out, 0)
        return out
    }
}
