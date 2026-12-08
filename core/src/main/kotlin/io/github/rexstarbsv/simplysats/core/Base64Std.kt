// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

/** Standard Base64 (RFC 4648, with padding, no line breaks) for the sealed envelope's `iv` and `ct`. */
object Base64Std {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    fun encode(b: ByteArray): String {
        val out = StringBuilder((b.size + 2) / 3 * 4)
        var i = 0
        while (i < b.size) {
            val n = ((b[i].toInt() and 0xff) shl 16) or
                ((if (i + 1 < b.size) b[i + 1].toInt() and 0xff else 0) shl 8) or
                (if (i + 2 < b.size) b[i + 2].toInt() and 0xff else 0)
            out.append(ALPHABET[(n shr 18) and 63]).append(ALPHABET[(n shr 12) and 63])
            out.append(if (i + 1 < b.size) ALPHABET[(n shr 6) and 63] else '=')
            out.append(if (i + 2 < b.size) ALPHABET[n and 63] else '=')
            i += 3
        }
        return out.toString()
    }

    /** Throws [IllegalArgumentException] on anything that is not canonical padded Base64. */
    fun decode(s: String): ByteArray {
        require(s.length % 4 == 0) { "bad base64 length" }
        val pad = s.takeLastWhile { it == '=' }.length
        require(pad <= 2) { "bad base64 padding" }
        val out = ByteArray(s.length / 4 * 3 - pad)
        var o = 0
        var i = 0
        while (i < s.length) {
            var n = 0
            for (j in 0 until 4) {
                val c = s[i + j]
                val v = if (c == '=') { require(i + j >= s.length - pad) { "bad base64 padding" }; 0 } else ALPHABET.indexOf(c)
                require(v >= 0) { "bad base64 character" }
                n = (n shl 6) or v
            }
            if (o < out.size) out[o++] = (n shr 16).toByte()
            if (o < out.size) out[o++] = (n shr 8).toByte()
            if (o < out.size) out[o++] = n.toByte()
            i += 4
        }
        return out
    }
}
