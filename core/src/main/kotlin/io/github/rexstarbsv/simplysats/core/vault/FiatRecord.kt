// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vault

import io.github.rexstarbsv.simplysats.core.Base64Std
import io.github.rexstarbsv.simplysats.core.SealedFile
import io.github.rexstarbsv.simplysats.core.model.FiatBook
import io.github.rexstarbsv.simplysats.core.model.FiatCurrency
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
    const val VERSION = 2

    /** The record of version 1 (one rate), still read: its rate carries over. */
    const val V1_PLAIN_BYTES = 128
    const val V1_RECORD_BYTES = 12 + V1_PLAIN_BYTES + 16

    // version 2: 32 bytes of header, then one 16-byte slot for each currency of the frozen list and one for the user's own unit
    private const val HEADER = 64
    private const val SLOT = 16
    private const val SLOTS = FiatCurrency.SLOT_CAPACITY + 1
    private const val SEL_NONE = 0xFFFF
    private const val SEL_CUSTOM = 0xFFFE
    private const val NAME_AT = 5
    private const val NAME_MAX = 48
    val PLAIN_BYTES: Int = HEADER + SLOTS * SLOT
    val RECORD_BYTES: Int = 12 + PLAIN_BYTES + 16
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

    /** A record that holds [rate] alone (a one-rate caller), or a random one of the same size when it is null. */
    fun seal(lockKey: ByteArray, rate: FiatRate?, random: SecureRandom): ByteArray = seal(lockKey, if (rate == null) null else FiatBook.of(rate), random)

    /** A record that holds [book], or a random one of the same size when it holds no rate. */
    fun seal(lockKey: ByteArray, book: FiatBook?, random: SecureRandom): ByteArray {
        if (book == null || book.rates.isEmpty()) return decoy(random)
        val plain = ByteArray(PLAIN_BYTES)
        plain[0] = VERSION.toByte()
        plain[1] = 1
        val sel = book.selected
        val selIndex = when {
            sel == null -> SEL_NONE
            sel == FiatCurrency.CUSTOM_KEY -> SEL_CUSTOM
            else -> FiatCurrency.indexOf(sel).takeIf { it >= 0 } ?: SEL_NONE
        }
        plain[2] = (selIndex shr 8).toByte(); plain[3] = selIndex.toByte()
        for ((key, rate) in book.rates) {
            val slot = if (key == FiatCurrency.CUSTOM_KEY) FiatCurrency.SLOT_CAPACITY else FiatCurrency.indexOf(key)
            require(slot >= 0) { "not a currency of the list" }
            if (key == FiatCurrency.CUSTOM_KEY) {
                val name = rate.code.toByteArray(Charsets.UTF_8)
                require(name.size <= NAME_MAX) { "does not fit the record" }
                plain[4] = name.size.toByte()
                name.copyInto(plain, NAME_AT)
            }
            val at = HEADER + slot * SLOT
            val unscaled = rate.ratePerBsv.unscaledValue().toByteArray()
            require(unscaled.size <= 10 && rate.ratePerBsv.scale() in 0..255) { "does not fit the record" }
            plain[at] = 1
            plain[at + 1] = rate.ratePerBsv.scale().toByte()
            unscaled.copyInto(plain, at + 2 + (10 - unscaled.size))
            val day = rate.enteredOn.toEpochDay().toInt()
            for (k in 0 until 4) plain[at + 12 + k] = (day shr (24 - 8 * k)).toByte()
        }
        val key = subKey(lockKey)
        val sealed = try { SealedFile.seal(SecretKeySpec(key, "AES"), SEALED_NAME, plain) } finally { key.fill(0); plain.fill(0) }
        check(sealed.iv.size == IV_BYTES) { "the cipher chose an IV of another length, and the record would change size" }
        return Base64Std.encode(sealed.iv + sealed.ct).toByteArray(Charsets.US_ASCII)
    }

    /** The rate shown, or null for no rate. [openBook] has all of them. */
    fun open(file: ByteArray?, lockKey: ByteArray): FiatRate? = openBook(file, lockKey)?.current

    /** What the file holds, or null for no rate: absent, damaged, of another size, made under another key. Never throws. A version 1 record becomes a book of its one rate. */
    fun openBook(file: ByteArray?, lockKey: ByteArray): FiatBook? {
        if (file == null) return null
        return try {
            val text = String(file, Charsets.US_ASCII)
            val raw = Base64Std.decode(text)
            if (raw.size != RECORD_BYTES && raw.size != V1_RECORD_BYTES) return null
            if (Base64Std.encode(raw) != text) return null   // anything after the padding, or another spelling of the same bytes, is not our record
            val key = subKey(lockKey)
            val plain = try {
                SealedFile.open(SecretKeySpec(key, "AES"), SEALED_NAME, SealedFile.Sealed(raw.copyOfRange(0, IV_BYTES), raw.copyOfRange(IV_BYTES, raw.size)))
            } finally { key.fill(0) }
            try { if (raw.size == V1_RECORD_BYTES) readV1(plain)?.let { FiatBook.of(it) } else readBook(plain) } finally { plain.fill(0) }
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

    /** The size of a version 1 record on disk. */
    val V1_FILE_BYTES: Int get() = (V1_RECORD_BYTES + 2) / 3 * 4

    private fun readV1(plain: ByteArray): FiatRate? {
        if (plain.size != V1_PLAIN_BYTES || plain[0].toInt() != 1 || plain[1].toInt() != 1) return null
        val codeLen = plain[2].toInt() and 0xff
        val rateLen = plain[RATE_AT - 1].toInt() and 0xff
        if (codeLen !in 1..CODE_MAX || rateLen !in 1..RATE_MAX) return null
        val stored = String(plain, CODE_AT, codeLen, Charsets.UTF_8)
        // an earlier build kept the code as typed: "usd" is the US dollar, and is read as USD
        val code = stored.uppercase(java.util.Locale.ROOT).takeIf { FiatCurrency.byCode(it) != null } ?: stored
        val rate = String(plain, RATE_AT, rateLen, Charsets.US_ASCII)
        val date = String(plain, DATE_AT, DATE_LEN, Charsets.US_ASCII)
        if (plain.drop(DATE_AT + DATE_LEN).any { it.toInt() != 0 }) return null
        return FiatRate.fromStored(StoredFiatRate(code, rate, date))
    }

    private fun readBook(plain: ByteArray): FiatBook? {
        if (plain.size != PLAIN_BYTES || plain[0].toInt() != VERSION || plain[1].toInt() != 1) return null
        val selIndex = ((plain[2].toInt() and 0xff) shl 8) or (plain[3].toInt() and 0xff)
        val nameLen = plain[4].toInt() and 0xff
        if (nameLen > NAME_MAX) return null
        val name = String(plain, NAME_AT, nameLen, Charsets.UTF_8)
        val rates = LinkedHashMap<String, FiatRate>()
        for (slot in 0 until SLOTS) {
            val at = HEADER + slot * SLOT
            if (plain[at].toInt() != 1) continue
            val scale = plain[at + 1].toInt() and 0xff
            val rate = java.math.BigDecimal(java.math.BigInteger(1, plain.copyOfRange(at + 2, at + 12)), scale)
            var day = 0
            for (k in 0 until 4) day = (day shl 8) or (plain[at + 12 + k].toInt() and 0xff)
            val date = try { java.time.LocalDate.ofEpochDay(day.toLong()) } catch (e: Exception) { continue }
            if (date.year !in 2000..9999) continue
            val code = if (slot == FiatCurrency.SLOT_CAPACITY) name else FiatCurrency.SLOT_CODES.getOrNull(slot) ?: continue
            val kept = try { FiatRate(code, rate, date) } catch (e: RuntimeException) { continue }
            rates[if (slot == FiatCurrency.SLOT_CAPACITY) FiatCurrency.CUSTOM_KEY else code] = kept
        }
        if (rates.isEmpty()) return null
        val selected = when (selIndex) {
            SEL_NONE -> null
            SEL_CUSTOM -> FiatCurrency.CUSTOM_KEY
            else -> FiatCurrency.SLOT_CODES.getOrNull(selIndex)
        }?.takeIf { it in rates } ?: rates.keys.first()
        return FiatBook(rates, selected)
    }
}
