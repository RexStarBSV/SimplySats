// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.math.BigInteger

/** Wallet Import Format (version 0x80 on mainnet, 0xEF on the test networks, optional 0x01 for a compressed key). */
object Wif {
    enum class Why { NOT_BASE58, OTHER_NETWORK, NOT_A_KEY, LENGTH, FLAG, RANGE }

    class Refused(message: String, val why: Why = Why.NOT_A_KEY) : IllegalArgumentException(message)

    class Key(val privateKey: BigInteger, val compressed: Boolean) {
        val compressedAddress: String get() = Address.p2pkh(Secp256k1.pubKey(privateKey), 0x00)
        val uncompressedAddress: String
            get() = Address.p2pkh(Secp256k1.mulG(privateKey).getEncoded(false), 0x00)

        /** The addresses a sweep looks up: both for an uncompressed key, the compressed one otherwise. */
        val sweepAddresses: List<String>
            get() = if (compressed) listOf(compressedAddress) else listOf(uncompressedAddress, compressedAddress)

        /** The public keys whose addresses a sweep looks up, in the order of [sweepAddresses]. */
        fun sweepPubKeys(): List<ByteArray> {
            val c = Secp256k1.pubKey(privateKey)
            return if (compressed) listOf(c) else listOf(Secp256k1.mulG(privateKey).getEncoded(false), c)
        }

        override fun toString(): String = "Wif.Key(hidden)"
    }

    private fun versionOf(chain: Chain) = if (chain == Chain.MAINNET) 0x80 else 0xEF

    fun decode(text: String, chain: Chain = Chain.MAINNET): Key {
        val d = try {
            Base58.decodeCheck(text)
        } catch (e: Exception) {
            throw Refused("not Base58Check text", Why.NOT_BASE58)
        }
        try {
            if (d.isEmpty()) throw Refused("not a private key", Why.NOT_A_KEY)
            val v = d[0].toInt() and 0xff
            if (v != versionOf(chain)) {
                val other = if (chain == Chain.MAINNET) 0xEF else 0x80
                throw Refused(if (v == other) "a key for another network" else "not a private key", if (v == other) Why.OTHER_NETWORK else Why.NOT_A_KEY)
            }
            val compressed = when (d.size) {
                33 -> false
                34 -> if (d[33] == 1.toByte()) true else throw Refused("the compression flag must be 01", Why.FLAG)
                else -> throw Refused("wrong length", Why.LENGTH)
            }
            val k = BigInteger(1, d.copyOfRange(1, 33))
            if (k.signum() == 0 || k >= Secp256k1.N) throw Refused("private key is out of range", Why.RANGE)
            return Key(k, compressed)
        } finally {
            d.fill(0)
        }
    }

    fun encode(privateKey: BigInteger, compressed: Boolean): String {
        require(privateKey.signum() > 0 && privateKey < Secp256k1.N) { "private key is out of range" }
        val raw = privateKey.toByteArray().let { b -> ByteArray(32).also { System.arraycopy(b, maxOf(0, b.size - 32), it, 32 - minOf(32, b.size), minOf(32, b.size)) } }
        return Base58.encodeCheck(byteArrayOf(0x80.toByte()) + raw + if (compressed) byteArrayOf(1) else ByteArray(0))
    }
}
