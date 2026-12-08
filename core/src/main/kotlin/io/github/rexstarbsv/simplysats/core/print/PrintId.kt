// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import inkan.Inkan
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.model.Seal
import java.security.MessageDigest
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * The Print ID of one print job: 8 characters, shown as XXXX-XXXX, the same on every page of the job and different on the
 * next print of the same wallet. It is made from the wallet seal code, the UTC print time (to the second) and fresh random
 * bytes, and it is not stored anywhere: the recovery words restore everything without it. It is not a secret.
 */
object PrintIds {
    private val WALLET_REF = Regex("ik1[0-9a-f]{16}")

    /** The wallet reference is the wallet seal short code or null, nothing else. */
    fun requireRef(walletRef: String?) =
        require(walletRef == null || WALLET_REF.matches(walletRef)) { "the wallet reference is a seal short code or none" }

    const val DOMAIN = "simplysats/print-id/v1"
    const val RANDOM_BYTES = 8

    /** 32 characters without 0, 1, I and O, so a printed ID cannot be misread. */
    const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    private val SHAPE = Regex("[$ALPHABET]{4}-[$ALPHABET]{4}")

    /** The text that is hashed. [walletRef] is the wallet seal code, or null when the sheet prints no wallet seal. */
    fun material(walletRef: String?, utcMillis: Long, random: ByteArray): String {
        requireRef(walletRef)
        require(random.size == RANDOM_BYTES) { "the Print ID takes exactly $RANDOM_BYTES random bytes" }
        val time = Instant.ofEpochMilli(utcMillis).truncatedTo(ChronoUnit.SECONDS).toString()
        return "$DOMAIN\nwallet=${walletRef ?: PageSeals.NO_WALLET}\ntime=$time\nrandom=${Hex.encode(random)}"
    }

    fun make(walletRef: String?, utcMillis: Long, random: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(material(walletRef, utcMillis, random).toByteArray(Charsets.UTF_8))
        val chars = StringBuilder()
        var bits = 0L
        for (i in 0 until 5) bits = (bits shl 8) or (digest[i].toLong() and 0xFF)
        for (i in 7 downTo 0) chars.append(ALPHABET[((bits shr (5 * i)) and 31).toInt()])
        return chars.substring(0, 4) + "-" + chars.substring(4)
    }

    fun isValid(id: String): Boolean = SHAPE.matches(id)
}

/**
 * What marks every page of one print job: the [id] and the wallet reference that went into the page seals. The reference is
 * the wallet seal code, or null for a wallet with a 25th word, whose seal is never printed (a page seal made from it would
 * let anyone holding a page test 25th-word guesses offline).
 */
class PrintStamp(val id: String, val walletRef: String?) {
    init {
        require(PrintIds.isValid(id)) { "not a Print ID: $id" }
        PrintIds.requireRef(walletRef)
    }

    companion object {
        fun forWallet(walletSeal: Seal, passphraseUsed: Boolean): String? = if (passphraseUsed) null else walletSeal.code

        fun create(walletRef: String?, utcMillis: Long, random: ByteArray): PrintStamp =
            PrintStamp(PrintIds.make(walletRef, utcMillis, random), walletRef)
    }
}

/**
 * The Inkan seal of one page, kind `ss:page`. Its data is public text only, `ID|n|m|ref`: the 8-character Print ID without
 * its hyphen, the page number, the page count, and the 16 hex characters of the wallet seal code after `ik1` (or `-` for
 * none). A page that prints the wallet seal code can be recomputed from what it prints; the receive card prints no wallet
 * seal, so its seal is made with `-` and carries no link to the wallet. The kind follows the BRC-145 form
 * `namespace:name[@tier]`: namespace `ss` is SimplySats, the default tier needs no suffix. A change to the data or to how
 * it is made gets a new kind (for example `ss:page2`), never an in-place change.
 */
object PageSeals {
    const val KIND = "ss:page"
    const val SEPARATOR = '|'
    const val NO_REF = "-"
    const val NO_WALLET = "none"

    private const val REF_PREFIX = "ik1"

    /** The Print ID as typed into the Inkan Checker: its 8 characters, upper case, no hyphen. */
    fun idText(printId: String): String {
        require(PrintIds.isValid(printId)) { "not a Print ID: $printId" }
        return printId.replace("-", "")
    }

    /** The wallet part of the data: 16 hex characters after `ik1`, or [NO_REF]. */
    fun refText(walletRef: String?): String {
        PrintIds.requireRef(walletRef)
        return walletRef?.removePrefix(REF_PREFIX) ?: NO_REF
    }

    fun data(printId: String, page: Int, count: Int, walletRef: String?): String {
        val id = idText(printId)
        val ref = refText(walletRef)
        require(count >= 1 && page in 1..count) { "page $page of $count" }
        return listOf(id, page, count, ref).joinToString(SEPARATOR.toString())
    }

    fun seal(printId: String, page: Int, count: Int, walletRef: String?): Seal {
        val data = data(printId, page, count, walletRef)
        return Seal(KIND, Hex.encode(Inkan.digest(data, KIND)), data)
    }

    fun seal(stamp: PrintStamp, page: Int, count: Int): Seal = seal(stamp.id, page, count, stamp.walletRef)
}
