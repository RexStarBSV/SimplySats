// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.math.BigInteger

/**
 * BIP 32 extended keys, mainnet (xpub 0488B21E, xprv 0488ADE4), as Base58Check text, read strictly:
 * every malformed key is refused. Also the coin a transaction input spends, for the pre-broadcast check.
 */
object ExtendedFormat {
    const val MAX_SATS = 2_100_000_000_000_000L

    /** One spent coin: its value and its locking script. */
    class Coin(val valueSats: Long, val lockingScript: ByteArray)

    class Refused(message: String) : IllegalArgumentException(message)

    private val XPUB = byteArrayOf(0x04, 0x88.toByte(), 0xB2.toByte(), 0x1E)
    private val XPRV = byteArrayOf(0x04, 0x88.toByte(), 0xAD.toByte(), 0xE4.toByte())

    fun xpub(node: Bip32): String = node.xpub()

    fun xprv(node: Bip32): String = node.xprv()

    /** A public node from an xpub; an xprv, a bad checksum, a bad point or inconsistent depth is refused. */
    fun parseXpub(text: String): Bip32 {
        val d = payload(text, XPUB)
        val key = d.copyOfRange(45, 78)
        if (key[0] != 2.toByte() && key[0] != 3.toByte()) throw Refused("public key prefix is not 02 or 03")
        try {
            Secp256k1.decodePoint(key)
        } catch (e: Exception) {
            throw Refused("public key is not on the curve")
        }
        return node(null, key, d)
    }

    /** A private node from an xprv; an xpub, a bad checksum, a bad key or inconsistent depth is refused. */
    fun parseXprv(text: String): Bip32 {
        val d = payload(text, XPRV)
        if (d[45] != 0.toByte()) throw Refused("private key does not start with 00")
        val k = BigInteger(1, d.copyOfRange(46, 78))
        if (k.signum() == 0 || k >= Secp256k1.N) throw Refused("private key is out of range")
        return node(k, Secp256k1.pubKey(k), d)
    }

    private fun node(priv: BigInteger?, pub: ByteArray, d: ByteArray): Bip32 {
        val depth = d[4].toInt() and 0xff
        val parent = d.copyOfRange(5, 9)
        val child = ((d[9].toLong() and 0xff) shl 24) or ((d[10].toLong() and 0xff) shl 16) or
            ((d[11].toLong() and 0xff) shl 8) or (d[12].toLong() and 0xff)
        if (depth == 0 && (parent.any { it != 0.toByte() } || child != 0L)) {
            throw Refused("a depth 0 key has a parent fingerprint or index")
        }
        return Bip32(priv, pub, d.copyOfRange(13, 45), depth, parent, child)
    }

    private fun payload(text: String, version: ByteArray): ByteArray {
        val d = try {
            Base58.decodeCheck(text)
        } catch (e: Exception) {
            throw Refused("not Base58Check text")
        }
        if (d.size != 78) throw Refused("an extended key is 78 bytes")
        if (!d.copyOfRange(0, 4).contentEquals(version)) throw Refused("unknown or wrong version bytes")
        return d
    }
}
