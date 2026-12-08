// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.send

import io.github.rexstarbsv.simplysats.core.Bip32
import io.github.rexstarbsv.simplysats.core.Bip39Wordlist
import io.github.rexstarbsv.simplysats.core.Keygen
import org.bouncycastle.crypto.digests.SHA512Digest
import org.bouncycastle.crypto.generators.PKCS5S2ParametersGenerator
import org.bouncycastle.crypto.params.KeyParameter
import java.nio.CharBuffer
import java.security.MessageDigest
import java.text.Normalizer

/**
 * The account node of typed words, made without ever building a String of the phrase: the words and the 25th word are
 * char arrays, the entropy, the seed and the pass-phrase bytes are byte arrays, and every one of them is zeroed here.
 *
 * What still becomes a String, and for how long: a 25th word that is not plain ASCII goes through
 * [Normalizer] (NFKD), which only returns a String; it lives until the garbage collector takes it. A plain ASCII 25th
 * word and every phrase of the English list stay in arrays. The `BigInteger` private keys inside [Bip32] cannot be
 * zeroed; they are dropped as soon as the signing is done and nothing keeps a reference to them.
 */
internal object PaperKeys {
    private const val SPACE = ' '

    /** The words as lower-case ASCII separated by single spaces, or null if one is not a word of the English list. */
    private fun normalise(phrase: CharArray): CharArray? {
        val out = CharArray(phrase.size)
        var n = 0
        var pendingSpace = false
        for (c in phrase) {
            if (c.isWhitespace()) {
                pendingSpace = n > 0
                continue
            }
            if (c.code > 0x7e) { out.fill('\u0000'); return null }
            if (pendingSpace) { out[n++] = SPACE; pendingSpace = false }
            out[n++] = if (c in 'A'..'Z') (c.code + 32).toChar() else c
        }
        val trimmed = out.copyOf(n)
        out.fill('\u0000')
        return trimmed
    }

    private fun indexOf(chars: CharArray, from: Int, to: Int): Int {
        val len = to - from
        val list = Bip39Wordlist.words
        for (i in list.indices) {
            val w = list[i]
            if (w.length != len) continue
            var same = true
            for (j in 0 until len) if (w[j] != chars[from + j]) { same = false; break }
            if (same) return i
        }
        return -1
    }

    /** The BIP 39 checksum check on the normalised words, on arrays only. */
    private fun valid(norm: CharArray): Boolean {
        val indices = IntArray(24)
        var count = 0
        var start = 0
        val bits = ByteArray(24 * 11)
        try {
            for (i in 0..norm.size) {
                if (i == norm.size || norm[i] == SPACE) {
                    if (count == 24) return false
                    val idx = indexOf(norm, start, i)
                    if (idx < 0) return false
                    indices[count++] = idx
                    start = i + 1
                }
            }
            if (count !in intArrayOf(12, 15, 18, 21, 24)) return false
            return checksumHolds(indices, count, bits)
        } finally {
            indices.fill(0)
            bits.fill(0)
        }
    }

    private fun checksumHolds(indices: IntArray, count: Int, bits: ByteArray): Boolean {
        val totalBits = count * 11
        val entBits = totalBits * 32 / 33
        for (w in 0 until count) for (b in 0 until 11) bits[w * 11 + b] = ((indices[w] shr (10 - b)) and 1).toByte()
        val entropy = ByteArray(entBits / 8)
        val hash = ByteArray(32)
        try {
            for (i in entropy.indices) {
                var v = 0
                for (b in 0 until 8) v = (v shl 1) or bits[i * 8 + b].toInt()
                entropy[i] = v.toByte()
            }
            val digest = MessageDigest.getInstance("SHA-256").digest(entropy)
            digest.copyInto(hash)
            digest.fill(0)
            val csBits = totalBits - entBits
            for (b in 0 until csBits) {
                val expected = (hash[b / 8].toInt() shr (7 - b % 8)) and 1
                if (bits[entBits + b].toInt() != expected) return false
            }
            return true
        } finally {
            entropy.fill(0)
            hash.fill(0)
        }
    }

    /**
     * The private account node at m/44'/0'/0' of [phrase] and [passphrase], or null when [phrase] is not a valid
     * English BIP 39 phrase. Neither array is changed; the caller wipes them. Same result as
     * [Keygen.account] (`PaperKeysTest` compares them).
     */
    fun account(phrase: CharArray, passphrase: CharArray): Bip32? {
        val norm = normalise(phrase) ?: return null
        var password: ByteArray? = null
        var salt: ByteArray? = null
        var seed: ByteArray? = null
        try {
            if (!valid(norm)) return null
            password = ascii(norm)
            salt = saltOf(passphrase)
            val gen = PKCS5S2ParametersGenerator(SHA512Digest())
            gen.init(password, salt, 2048)
            seed = (gen.generateDerivedMacParameters(512) as KeyParameter).key
            return Keygen.accountFromSeed(seed)
        } finally {
            norm.fill('\u0000')
            password?.fill(0)
            salt?.fill(0)
            seed?.fill(0)
        }
    }

    private fun ascii(chars: CharArray) = ByteArray(chars.size) { chars[it].code.toByte() }

    /** "mnemonic" plus the 25th word, NFKD, as UTF-8. Plain ASCII stays in arrays. */
    private fun saltOf(passphrase: CharArray): ByteArray {
        val prefix = "mnemonic".toByteArray(Charsets.US_ASCII)
        if (passphrase.all { it.code in 0..0x7f }) return joined(prefix, ascii(passphrase))
        val nfkd = Normalizer.normalize(CharBuffer.wrap(passphrase), Normalizer.Form.NFKD)
        val bytes = nfkd.toByteArray(Charsets.UTF_8)
        try {
            return joined(prefix, bytes)
        } finally {
            bytes.fill(0)
        }
    }

    private fun joined(a: ByteArray, b: ByteArray): ByteArray {
        val out = ByteArray(a.size + b.size)
        a.copyInto(out)
        b.copyInto(out, a.size)
        b.fill(0)
        return out
    }
}
