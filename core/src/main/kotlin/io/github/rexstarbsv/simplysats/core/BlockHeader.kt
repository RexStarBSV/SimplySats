// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.math.BigInteger
import java.security.MessageDigest

/**
 * An 80-byte Bitcoin/BSV block header and its proof-of-work.
 *
 *     version(4 LE) | prevHash(32) | merkleRoot(32) | time(4 LE) | bits(4 LE) | nonce(4 LE)
 *
 * Byte order is the eternal footgun: prevHash and merkleRoot are stored INTERNAL (little-endian) in
 * the header, and a header's block hash is `sha256d(raw)`, also internal order. The DISPLAY hash
 * block explorers show is that reversed to big-endian. So [hash] returns the internal 32 bytes (which
 * a child's [prevHash] equals directly, giving clean linkage), and [hashHex] reverses to display.
 *
 * PoW: interpret the hash as a little-endian 256-bit integer and require it `<=` the target that
 * [bits] encodes. Pure JVM, so it verifies directly against pinned real mainnet headers.
 */
class BlockHeader(val raw: ByteArray) {
    init {
        require(raw.size == 80) { "a block header is exactly 80 bytes, got ${raw.size}" }
    }

    val version: Long get() = leUint32(0)
    val prevHash: ByteArray get() = raw.copyOfRange(4, 36)      // internal (LE) order
    val merkleRoot: ByteArray get() = raw.copyOfRange(36, 68)   // internal (LE) order
    val time: Long get() = leUint32(68)
    val bits: Long get() = leUint32(72)
    val nonce: Long get() = leUint32(76)

    /** sha256d(raw) in internal (little-endian) order, a child's [prevHash] equals this directly. */
    fun hash(): ByteArray = sha256d(raw)

    /** The display hash (big-endian hex), as block explorers show it. */
    fun hashHex(): String = Hex.encode(hash().reversedArray())

    /** The PoW target encoded by [bits] (the compact / nBits form). */
    fun target(): BigInteger = decodeBits(bits)

    /** True iff the header's hash, as a little-endian 256-bit number, is `<=` its target. */
    fun meetsProofOfWork(): Boolean {
        val hashNum = BigInteger(1, hash().reversedArray())     // LE hash -> BE for the numeric compare
        val target = target()
        return target.signum() > 0 && hashNum <= target
    }

    /** This header's contribution to cumulative chainwork: floor(2^256 / (target + 1)). */
    fun work(): BigInteger {
        val target = target()
        if (target.signum() <= 0) return BigInteger.ZERO
        return TWO_256 / (target + BigInteger.ONE)
    }

    private fun leUint32(off: Int): Long =
        (raw[off].toLong() and 0xff) or
            ((raw[off + 1].toLong() and 0xff) shl 8) or
            ((raw[off + 2].toLong() and 0xff) shl 16) or
            ((raw[off + 3].toLong() and 0xff) shl 24)

    companion object {
        private val TWO_256 = BigInteger.ONE.shiftLeft(256)

        fun fromHex(hex: String): BlockHeader = BlockHeader(Hex.decode(hex))

        /** The raw bytes of [headers] end to end, built in one pass. */
        fun joined(headers: List<BlockHeader>): ByteArray {
            val out = ByteArray(headers.size * 80)
            headers.forEachIndexed { i, h -> System.arraycopy(h.raw, 0, out, i * 80, 80) }
            return out
        }

        private fun sha256d(b: ByteArray): ByteArray {
            val md = MessageDigest.getInstance("SHA-256")
            return md.digest(md.digest(b))
        }

        /**
         * Decode the compact `bits` form to a target. `bits = 0xEEMMMMMM`: EE is the byte-exponent,
         * MMMMMM the mantissa. target = mantissa << 8*(exp-3) (or >> when exp < 3). A set sign bit
         * (0x00800000) is a negative/invalid encoding and yields zero, which fails PoW closed.
         */
        fun decodeBits(bits: Long): BigInteger {
            val exp = (bits ushr 24).toInt()
            val mantissa = bits and 0x007fffff
            if (bits and 0x00800000L != 0L) return BigInteger.ZERO    // negative encoding -> invalid
            val m = BigInteger.valueOf(mantissa)
            return if (exp <= 3) m.shiftRight(8 * (3 - exp)) else m.shiftLeft(8 * (exp - 3))
        }
    }
}
