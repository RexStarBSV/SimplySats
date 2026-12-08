// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.math.BigInteger
import java.security.MessageDigest

/** Base58 + Base58Check (double-SHA256 checksum), as used for xprv/xpub extended keys. */
object Base58 {
    private const val ALPHABET = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
    private val BASE = BigInteger.valueOf(58)

    fun encode(input: ByteArray): String {
        if (input.isEmpty()) return ""
        var zeros = 0
        while (zeros < input.size && input[zeros].toInt() == 0) zeros++
        var num = BigInteger(1, input)
        val sb = StringBuilder()
        while (num > BigInteger.ZERO) {
            val (q, r) = num.divideAndRemainder(BASE)
            sb.append(ALPHABET[r.toInt()])
            num = q
        }
        repeat(zeros) { sb.append(ALPHABET[0]) }
        return sb.reverse().toString()
    }

    fun decode(input: String): ByteArray {
        if (input.isEmpty()) return ByteArray(0)
        var num = BigInteger.ZERO
        for (c in input) {
            val d = ALPHABET.indexOf(c)
            require(d >= 0) { "invalid base58 character" }
            num = num.multiply(BASE).add(BigInteger.valueOf(d.toLong()))
        }
        var bytes = if (num.signum() == 0) ByteArray(0) else num.toByteArray()
        if (bytes.size > 1 && bytes[0].toInt() == 0) bytes = bytes.copyOfRange(1, bytes.size)
        var zeros = 0
        while (zeros < input.length && input[zeros] == ALPHABET[0]) zeros++
        val out = ByteArray(zeros + bytes.size)
        System.arraycopy(bytes, 0, out, zeros, bytes.size)
        return out
    }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)

    fun encodeCheck(payload: ByteArray): String {
        val checksum = sha256(sha256(payload)).copyOfRange(0, 4)
        return encode(payload + checksum)
    }

    fun decodeCheck(text: String): ByteArray {
        val full = decode(text)
        require(full.size >= 4) { "too short for base58check" }
        val payload = full.copyOfRange(0, full.size - 4)
        val checksum = full.copyOfRange(full.size - 4, full.size)
        val expected = sha256(sha256(payload)).copyOfRange(0, 4)
        require(checksum.contentEquals(expected)) { "bad base58check checksum" }
        return payload
    }
}
