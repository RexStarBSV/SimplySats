// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vault

import io.github.rexstarbsv.simplysats.core.Base64Std
import io.github.rexstarbsv.simplysats.core.SealedFile
import io.github.rexstarbsv.simplysats.core.model.FiatRate
import io.github.rexstarbsv.simplysats.core.model.StoredFiatRate
import java.security.SecureRandom
import javax.crypto.spec.SecretKeySpec

/**
 * The record of the user's own fiat rate (`settings/fiat`): a fixed-size text file that is always there once the lock is
 * set, so its size and its presence say nothing about whether a rate is kept.
 *
 *     Base64( iv(12) || AES-256-GCM(HKDF subkey of the lock key, file name "fiat.rate") of PLAIN_BYTES bytes, tag(16) )
 *
 * It is sealed by [SealedFile] under a subkey of the lock key (the one the PIN or password opens): HKDF-SHA256 of the lock key
 * with the label [LABEL], so the lock key itself is never used as a cipher key and no other use can meet this key.
 * With no rate the file holds random bytes of the same length. The plain bytes are a fixed layout: version, set flag,
 * code length and code, rate length and rate, the date; zero padding. A record of any other size, version or layout, one
 * that fails authentication and one made under another lock key all read as no rate, and nothing is thrown.
 */
object FiatRecord {
    const val FILE = "settings/fiat"
    const val VERSION = 1
    const val PLAIN_BYTES = 128
    const val RECORD_BYTES = 12 + PLAIN_BYTES + 16
    private const val SEALED_NAME = "fiat.rate"
    private const val IV_BYTES = 12

    /** The HKDF label that makes the key of this record. */
    const val LABEL = "simplysats settings/fiat v1"
    private const val CODE_AT = 3
    private const val CODE_MAX = 24
    private const val RATE_AT = CODE_AT + CODE_MAX + 1
    private const val RATE_MAX = 24
    private const val DATE_AT = RATE_AT + RATE_MAX
    private const val DATE_LEN = 10

    /** A record that holds [rate], or a random one of the same size when it is null. */
    fun seal(lockKey: ByteArray, rate: FiatRate?, random: SecureRandom): ByteArray {
        if (rate == null) return decoy(random)
        val stored = rate.toStored()
        val code = stored.code.toByteArray(Charsets.UTF_8)
        val value = stored.rate.toByteArray(Charsets.US_ASCII)
        val date = stored.date.toByteArray(Charsets.US_ASCII)
        require(code.size <= CODE_MAX && value.size <= RATE_MAX && date.size == DATE_LEN) { "does not fit the record" }
        val plain = ByteArray(PLAIN_BYTES)
        plain[0] = VERSION.toByte()
        plain[1] = 1
        plain[2] = code.size.toByte()
        code.copyInto(plain, CODE_AT)
        plain[RATE_AT - 1] = value.size.toByte()
        value.copyInto(plain, RATE_AT)
        date.copyInto(plain, DATE_AT)
        val key = subKey(lockKey)
        val sealed = try { SealedFile.seal(SecretKeySpec(key, "AES"), SEALED_NAME, plain) } finally { key.fill(0); plain.fill(0) }
        check(sealed.iv.size == IV_BYTES) { "the cipher chose an IV of another length, and the record would change size" }
        return Base64Std.encode(sealed.iv + sealed.ct).toByteArray(Charsets.US_ASCII)
    }

    /** What the file holds, or null for no rate: absent, damaged, of another size, made under another key. Never throws. */
    fun open(file: ByteArray?, lockKey: ByteArray): FiatRate? {
        if (file == null) return null
        return try {
            val raw = Base64Std.decode(String(file, Charsets.US_ASCII))
            if (raw.size != RECORD_BYTES) return null
            val key = subKey(lockKey)
            val plain = try {
                SealedFile.open(SecretKeySpec(key, "AES"), SEALED_NAME, SealedFile.Sealed(raw.copyOfRange(0, IV_BYTES), raw.copyOfRange(IV_BYTES, raw.size)))
            } finally { key.fill(0) }
            try { read(plain) } finally { plain.fill(0) }
        } catch (e: Exception) {
            null
        }
    }

    /** The 32-byte key of the record: HKDF-SHA256 (RFC 5869) of the lock key, no salt, with [LABEL] as the info. */
    fun subKey(lockKey: ByteArray): ByteArray = hkdfSha256(lockKey, ByteArray(0), LABEL.toByteArray(Charsets.US_ASCII), 32)

    /** HKDF-SHA256 as RFC 5869 writes it; an empty [salt] is the 32 zero bytes the RFC names. */
    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..255 * 32)
        fun mac(key: ByteArray, data: ByteArray) =
            javax.crypto.Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)
        val prk = mac(if (salt.isEmpty()) ByteArray(32) else salt, ikm)
        val out = java.io.ByteArrayOutputStream()
        var t = ByteArray(0)
        var i = 1
        while (out.size() < length) {
            t = mac(prk, t + info + byteArrayOf(i++.toByte()))
            out.write(t)
        }
        prk.fill(0)
        return out.toByteArray().copyOf(length)
    }

    /** Random bytes of the size of a record: what the file holds when no rate is kept. */
    fun decoy(random: SecureRandom): ByteArray = Base64Std.encode(ByteArray(RECORD_BYTES).also { random.nextBytes(it) }).toByteArray(Charsets.US_ASCII)

    /** The size of a record on disk: the same with a rate and without. */
    val FILE_BYTES: Int get() = (RECORD_BYTES + 2) / 3 * 4

    private fun read(plain: ByteArray): FiatRate? {
        if (plain.size != PLAIN_BYTES || plain[0].toInt() != VERSION || plain[1].toInt() != 1) return null
        val codeLen = plain[2].toInt() and 0xff
        val rateLen = plain[RATE_AT - 1].toInt() and 0xff
        if (codeLen !in 1..CODE_MAX || rateLen !in 1..RATE_MAX) return null
        val code = String(plain, CODE_AT, codeLen, Charsets.UTF_8)
        val rate = String(plain, RATE_AT, rateLen, Charsets.US_ASCII)
        val date = String(plain, DATE_AT, DATE_LEN, Charsets.US_ASCII)
        if (plain.drop(DATE_AT + DATE_LEN).any { it.toInt() != 0 }) return null
        return FiatRate.fromStored(StoredFiatRate(code, rate, date))
    }
}
