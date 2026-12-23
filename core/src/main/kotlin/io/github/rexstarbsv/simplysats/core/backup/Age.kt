// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.backup

import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.generators.SCrypt
import org.bouncycastle.crypto.macs.HMac
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import java.security.MessageDigest
import java.security.SecureRandom

/** Why an age file was refused. Every one has its own plain message and none carries file content. */
enum class AgeError {
    NOT_AGE, MALFORMED_HEADER, BAD_BASE64, UNSUPPORTED_RECIPIENT, TOO_MANY_RECIPIENTS,
    WORK_FACTOR_TOO_HIGH, WRONG_PASSPHRASE, HEADER_MAC, TRUNCATED, EXTENDED, EMPTY_FINAL_CHUNK,
    CORRUPT_PAYLOAD, TOO_LARGE, NOT_ENOUGH_MEMORY,
}

class AgeException(val error: AgeError) : Exception(error.name)

/**
 * The age file format (age-encryption.org/v1) with exactly one scrypt recipient, written from the specification.
 * Header: version line, one `-> scrypt <salt> <logN>` stanza whose body is the 16-byte file key sealed with
 * ChaCha20-Poly1305 under an scrypt key, and a `--- <mac>` line (HMAC-SHA-256 under HKDF of the file key).
 * Payload: a 16-byte nonce, then STREAM chunks of 64 KiB under an HKDF payload key, the last one flagged.
 */
object Age {
    const val VERSION_LINE = "age-encryption.org/v1"
    const val WRITE_LOG_N = 18
    const val MAX_READ_LOG_N = 22
    const val CHUNK = 65536
    const val MAX_FILE_BYTES = 8 * 1024 * 1024

    /** Whether a file made from [plainSize] bytes stays within [MAX_FILE_BYTES]: the header, a tag per chunk and the nonce are counted with room to spare. */
    fun fits(plainSize: Int): Boolean = plainSize.toLong() + (plainSize / CHUNK + 1) * 16L + 1024 <= MAX_FILE_BYTES
    private const val TAG = 16
    private const val SCRYPT_LABEL = "age-encryption.org/v1/scrypt"
    private const val SALT_LEN = 16
    private const val KEY_LEN = 16
    private const val NONCE_LEN = 16
    private const val TRIM_LIMIT = 1024
    private const val R = 8

    /** Bytes of memory scrypt needs for [logN] at r = 8: 128 * r * 2^logN. */
    fun scryptBytes(logN: Int): Long = 128L * R * (1L shl logN)

    /** The random parts of a file. Only tests build one; the writer draws all three from the system's random source. */
    class Fixed(val salt: ByteArray, val fileKey: ByteArray, val nonce: ByteArray)

    /** Writes a file at the work factor [WRITE_LOG_N]. A phone that lacks the memory gets [AgeError.NOT_ENOUGH_MEMORY]. */
    fun encrypt(plain: ByteArray, passphrase: ByteArray, random: SecureRandom = SecureRandom()): ByteArray =
        build(plain, passphrase, WRITE_LOG_N, Fixed(random.bytes(SALT_LEN), random.bytes(KEY_LEN), random.bytes(NONCE_LEN)))

    /** Test seam: any work factor from 1 up and fixed random parts. Never called by the app. */
    internal fun encryptFixed(plain: ByteArray, passphrase: ByteArray, logN: Int, fixed: Fixed): ByteArray =
        build(plain, passphrase, logN, fixed)

    private fun SecureRandom.bytes(n: Int) = ByteArray(n).also { nextBytes(it) }

    private fun build(plain: ByteArray, passphrase: ByteArray, logN: Int, fx: Fixed): ByteArray {
        require(logN in 1..MAX_READ_LOG_N && fx.salt.size == SALT_LEN && fx.fileKey.size == KEY_LEN && fx.nonce.size == NONCE_LEN)
        val wrapKey = scrypt(passphrase, fx.salt, logN)
        val wrapped = try { aead(wrapKey, ByteArray(12), fx.fileKey, true) } finally { wrapKey.fill(0) }
        val head = StringBuilder()
            .append(VERSION_LINE).append('\n')
            .append("-> scrypt ").append(B64.encode(fx.salt)).append(' ').append(logN).append('\n')
            .append(wrapLines(B64.encode(wrapped)))
            .append("---")
            .toString().toByteArray(Charsets.US_ASCII)
        val macKey = hkdf(fx.fileKey, ByteArray(0), "header")
        val mac = try { hmac(macKey, head) } finally { macKey.fill(0) }
        val tail = (" " + B64.encode(mac) + "\n").toByteArray(Charsets.US_ASCII)
        val payloadKey = hkdf(fx.fileKey, fx.nonce, "payload")
        try {
            val out = java.io.ByteArrayOutputStream(head.size + tail.size + NONCE_LEN + plain.size + plain.size / CHUNK * TAG + 2 * TAG)
            out.write(head); out.write(tail); out.write(fx.nonce)
            var off = 0
            var counter = 0L
            do {
                val n = minOf(CHUNK, plain.size - off)
                val last = off + n == plain.size
                out.write(aead(payloadKey, chunkNonce(counter, last), plain.copyOfRange(off, off + n), true))
                off += n
                counter++
            } while (!last)
            return out.toByteArray()
        } finally {
            payloadKey.fill(0)
        }
    }

    /** Opens a file with one scrypt recipient. Throws [AgeException] with the reason; never anything else. */
    fun decrypt(file: ByteArray, passphrase: ByteArray): ByteArray {
        if (file.size > MAX_FILE_BYTES) throw AgeException(AgeError.TOO_LARGE)
        val h = parseHeader(file)
        if (h.logN > MAX_READ_LOG_N) throw AgeException(AgeError.WORK_FACTOR_TOO_HIGH)
        val wrapKey = scrypt(passphrase, h.salt, h.logN)
        val fileKey = try {
            try { aead(wrapKey, ByteArray(12), h.wrapped, false) } catch (e: org.bouncycastle.crypto.InvalidCipherTextException) {
                throw AgeException(AgeError.WRONG_PASSPHRASE)
            }
        } finally { wrapKey.fill(0) }
        try {
            val macKey = hkdf(fileKey, ByteArray(0), "header")
            val expected = try { hmac(macKey, file.copyOfRange(0, h.macInputEnd)) } finally { macKey.fill(0) }
            if (!MessageDigest.isEqual(expected, h.mac)) throw AgeException(AgeError.HEADER_MAC)
            if (file.size - h.payloadStart < NONCE_LEN) throw AgeException(AgeError.TRUNCATED)
            val nonce = file.copyOfRange(h.payloadStart, h.payloadStart + NONCE_LEN)
            val key = hkdf(fileKey, nonce, "payload")
            try {
                return openStream(key, file, h.payloadStart + NONCE_LEN)
            } finally { key.fill(0) }
        } finally { fileKey.fill(0) }
    }

    private fun openStream(key: ByteArray, file: ByteArray, start: Int): ByteArray {
        val total = file.size - start
        if (total <= 0) throw AgeException(AgeError.TRUNCATED)
        val full = CHUNK + TAG
        val count = (total + full - 1) / full
        val out = java.io.ByteArrayOutputStream(total)
        try {
            for (i in 0 until count) {
                val from = start + i * full
                val to = minOf(file.size, from + full)
                val last = i == count - 1
                val chunk = file.copyOfRange(from, to)
                val plain = tryOpen(key, i.toLong(), last, chunk)
                if (plain != null) {
                    if (last && plain.isEmpty() && i > 0) throw AgeException(AgeError.EMPTY_FINAL_CHUNK)
                    out.write(plain)
                    plain.fill(0)
                    continue
                }
                throw AgeException(classify(key, i.toLong(), last, chunk))
            }
            return out.toByteArray()
        } catch (e: AgeException) {
            wipe(out)
            throw e
        }
    }

    private fun wipe(out: java.io.ByteArrayOutputStream) {
        val b = out.toByteArray()
        b.fill(0)
        out.reset()
    }

    /** A chunk that does not open: was the stream cut short, extended, or is it just damaged? */
    private fun classify(key: ByteArray, index: Long, last: Boolean, chunk: ByteArray): AgeError {
        if (last) {
            if (chunk.size >= TAG && tryOpen(key, index, false, chunk)?.also { it.fill(0) } != null) return AgeError.TRUNCATED
            val scratch = ByteArray(maxOf(0, chunk.size - TAG))
            try {
                var k = 1
                while (k <= minOf(TRIM_LIMIT, chunk.size - TAG)) {
                    if (opens(key, index, chunk, chunk.size - k, scratch)) return AgeError.EXTENDED
                    k++
                }
            } finally { scratch.fill(0) }
            return if (chunk.size < TAG) AgeError.TRUNCATED else AgeError.CORRUPT_PAYLOAD
        }
        tryOpen(key, index, true, chunk)?.let {
            it.fill(0)
            return AgeError.EXTENDED
        }
        return AgeError.CORRUPT_PAYLOAD
    }

    /** Whether the first [len] bytes of [chunk] open as a final chunk; the plaintext goes into [scratch], reused across calls. */
    private fun opens(key: ByteArray, index: Long, chunk: ByteArray, len: Int, scratch: ByteArray): Boolean {
        if (len < TAG) return false
        val c = ChaCha20Poly1305()
        c.init(false, AEADParameters(KeyParameter(key), 128, chunkNonce(index, true)))
        return try {
            val n = c.processBytes(chunk, 0, len, scratch, 0)
            c.doFinal(scratch, n)
            true
        } catch (e: org.bouncycastle.crypto.InvalidCipherTextException) { false }
    }

    private fun tryOpen(key: ByteArray, index: Long, last: Boolean, chunk: ByteArray): ByteArray? {
        if (chunk.size < TAG) return null
        return try { aead(key, chunkNonce(index, last), chunk, false) } catch (e: org.bouncycastle.crypto.InvalidCipherTextException) { null }
    }

    private class Header(
        val salt: ByteArray, val logN: Int, val wrapped: ByteArray, val mac: ByteArray,
        val macInputEnd: Int, val payloadStart: Int,
    )

    private fun parseHeader(f: ByteArray): Header {
        var pos = 0
        fun line(): String? {
            var e = pos
            while (e < f.size && f[e] != '\n'.code.toByte()) e++
            if (e >= f.size) return null
            val s = String(f, pos, e - pos, Charsets.ISO_8859_1)
            pos = e + 1
            return s
        }
        val v = line() ?: throw AgeException(AgeError.NOT_AGE)
        if (v != VERSION_LINE) throw AgeException(AgeError.NOT_AGE)
        var scrypt: Triple<ByteArray, Int, ByteArray>? = null
        var stanzas = 0
        while (true) {
            val lineStart = pos
            val l = line() ?: throw AgeException(AgeError.MALFORMED_HEADER)
            if (l.startsWith("--- ")) {
                if (stanzas == 0) throw AgeException(AgeError.MALFORMED_HEADER)
                val mac = B64.decode(l.substring(4)) ?: throw AgeException(AgeError.BAD_BASE64)
                if (mac.size != 32) throw AgeException(AgeError.BAD_BASE64)
                val s = scrypt ?: throw AgeException(AgeError.UNSUPPORTED_RECIPIENT)
                return Header(s.first, s.second, s.third, mac, lineStart + 3, pos)
            }
            if (!l.startsWith("-> ")) throw AgeException(AgeError.MALFORMED_HEADER)
            val args = l.substring(3).split(' ')
            if (args.any { it.isEmpty() || it.any { c -> c.code !in 33..126 } }) throw AgeException(AgeError.MALFORMED_HEADER)
            val body = StringBuilder()
            while (true) {
                val b = line() ?: throw AgeException(AgeError.MALFORMED_HEADER)
                if (b.length > 64) throw AgeException(AgeError.MALFORMED_HEADER)
                body.append(b)
                if (b.length < 64) break
            }
            stanzas++
            if (stanzas > 1) throw AgeException(AgeError.TOO_MANY_RECIPIENTS)
            if (args[0] != "scrypt") throw AgeException(AgeError.UNSUPPORTED_RECIPIENT)
            if (args.size != 3) throw AgeException(AgeError.MALFORMED_HEADER)
            val salt = B64.decode(args[1]) ?: throw AgeException(AgeError.BAD_BASE64)
            if (salt.size != SALT_LEN) throw AgeException(AgeError.BAD_BASE64)
            val n = args[2]
            if (!n.all { it in '0'..'9' } || n.length > 9 || (n.length > 1 && n[0] == '0')) throw AgeException(AgeError.MALFORMED_HEADER)
            val logN = n.toInt()
            val wrapped = B64.decode(body.toString()) ?: throw AgeException(AgeError.BAD_BASE64)
            if (wrapped.size != KEY_LEN + TAG) throw AgeException(AgeError.BAD_BASE64)
            if (logN < 1) throw AgeException(AgeError.MALFORMED_HEADER)
            scrypt = Triple(salt, logN, wrapped)
        }
    }

    private fun scrypt(passphrase: ByteArray, salt: ByteArray, logN: Int): ByteArray {
        val full = SCRYPT_LABEL.toByteArray(Charsets.US_ASCII) + salt
        val needed = scryptBytes(logN)
        val rt = Runtime.getRuntime()
        if (needed + (16L shl 20) > rt.maxMemory()) throw AgeException(AgeError.NOT_ENOUGH_MEMORY)
        try {
            return SCrypt.generate(passphrase, full, 1 shl logN, R, 1, 32)
        } catch (e: OutOfMemoryError) {
            throw AgeException(AgeError.NOT_ENOUGH_MEMORY)
        }
    }

    private fun hkdf(ikm: ByteArray, salt: ByteArray, info: String): ByteArray {
        val g = HKDFBytesGenerator(SHA256Digest())
        g.init(HKDFParameters(ikm, salt, info.toByteArray(Charsets.US_ASCII)))
        return ByteArray(32).also { g.generateBytes(it, 0, 32) }
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val m = HMac(SHA256Digest())
        m.init(KeyParameter(key))
        m.update(data, 0, data.size)
        return ByteArray(32).also { m.doFinal(it, 0) }
    }

    private fun chunkNonce(counter: Long, last: Boolean): ByteArray {
        val n = ByteArray(12)
        for (i in 0 until 8) n[3 + i] = (counter ushr (8 * (7 - i))).toByte()
        n[11] = if (last) 1 else 0
        return n
    }

    private fun aead(key: ByteArray, nonce: ByteArray, input: ByteArray, encrypt: Boolean): ByteArray {
        val c = ChaCha20Poly1305()
        c.init(encrypt, AEADParameters(KeyParameter(key), 128, nonce))
        val out = ByteArray(c.getOutputSize(input.size))
        var n = c.processBytes(input, 0, input.size, out, 0)
        n += c.doFinal(out, n)
        return if (n == out.size) out else out.copyOf(n)
    }

    private fun wrapLines(b64: String): String {
        val sb = StringBuilder()
        var i = 0
        while (b64.length - i >= 64) {
            sb.append(b64, i, i + 64).append('\n')
            i += 64
        }
        sb.append(b64, i, b64.length).append('\n')
        return sb.toString()
    }
}

/** Standard Base64 without padding. [decode] is strict: no padding, no stray characters, canonical trailing bits. */
internal object B64 {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    fun encode(b: ByteArray): String {
        val out = StringBuilder((b.size * 4 + 2) / 3)
        var i = 0
        while (i < b.size) {
            val b0 = b[i].toInt() and 0xff
            val b1 = if (i + 1 < b.size) b[i + 1].toInt() and 0xff else 0
            val b2 = if (i + 2 < b.size) b[i + 2].toInt() and 0xff else 0
            val n = (b0 shl 16) or (b1 shl 8) or b2
            out.append(ALPHABET[(n shr 18) and 63]).append(ALPHABET[(n shr 12) and 63])
            if (i + 1 < b.size) out.append(ALPHABET[(n shr 6) and 63])
            if (i + 2 < b.size) out.append(ALPHABET[n and 63])
            i += 3
        }
        return out.toString()
    }

    fun decode(s: String): ByteArray? {
        if (s.length % 4 == 1) return null
        val out = ByteArray(s.length * 3 / 4)
        var acc = 0
        var bits = 0
        var o = 0
        for (c in s) {
            val v = ALPHABET.indexOf(c)
            if (v < 0) return null
            acc = (acc shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out[o++] = (acc shr bits).toByte()
                acc = acc and ((1 shl bits) - 1)
            }
        }
        if (acc != 0) return null
        return out
    }
}
