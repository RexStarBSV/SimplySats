// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

/**
 * The fee policy: every fee the phone pays is
 * checked here, from numbers the phone worked out itself. No server is asked what the fee should be.
 *
 *  1. HARD RATE CAP: more than [HARD_MAX_RATE] satoshis per byte is refused outright. No setting lifts it.
 *  2. HARD ABSOLUTE CAP: more than [HARD_MAX_FEE_SATS] satoshis (0.1 BSV) of fee on one transaction is refused
 *     outright, whatever its size.
 *  3. A WARNING, not a refusal, when the fee is [SHARE_WARN_PERCENT] percent of the amount sent or more. Amounts
 *     under [SHARE_MIN_AMOUNT] satoshis are not judged this way.
 *
 * The phone pays one fixed rate ([TxBuilder.DEFAULT_FEE_PER_KB]) and offers no fee setting, so the hard caps are the
 * backstop. The builders ([SpendBuilder]) check the fee before anything is signed; [PreBroadcast] checks it again,
 * read from the coins and the outputs, before anything is sent. Integer arithmetic only, so a fee exactly at a cap
 * passes.
 */
object FeePolicy {

    /** Above this many satoshis per byte a transaction is refused outright. */
    const val HARD_MAX_RATE = 50L

    /** Above this many satoshis of fee a transaction is refused outright (0.1 BSV). */
    const val HARD_MAX_FEE_SATS = 10_000_000L

    /** The fee-share warning shows at this percentage of the amount sent or more. */
    const val SHARE_WARN_PERCENT = 10L

    /** Amounts below this (the dust threshold) are not judged by fee share. */
    const val SHARE_MIN_AMOUNT = 546L

    /** Which cap a fee broke. */
    enum class Reason { NEGATIVE, RATE, ABSOLUTE }

    /** A fee above a hard cap. The app shows a translated sentence chosen by [reason]; the message is for the log. */
    class FeeRefused(val reason: Reason, message: String) : IllegalArgumentException(message)

    /** Refuse ([FeeRefused]) a fee of [fee] satoshis on a transaction of [size] bytes that breaks a hard cap. */
    fun checkFee(fee: Long, size: Int) {
        val bytes = maxOf(size, 1).toLong()
        if (fee < 0L) throw FeeRefused(Reason.NEGATIVE, "the transaction spends more than its coins hold")
        if (fee > HARD_MAX_RATE * bytes) {
            throw FeeRefused(Reason.RATE, "the fee is too high: the most allowed is $HARD_MAX_RATE satoshis per byte")
        }
        if (fee > HARD_MAX_FEE_SATS) {
            throw FeeRefused(Reason.ABSOLUTE, "the fee is too high: the most allowed on one transaction is " +
                "$HARD_MAX_FEE_SATS satoshis")
        }
    }

    /** The fee as a whole percentage of [amount] (rounded down), or null when [amount] is under [SHARE_MIN_AMOUNT]. */
    fun feeSharePercent(fee: Long, amount: Long): Long? {
        if (amount < SHARE_MIN_AMOUNT) return null
        return fee * 100L / amount
    }

    /** What the confirmation warns of: nothing, the fee's share in percent, or a fee more than the amount. */
    sealed interface ShareWarning {
        data class Percent(val percent: Long) : ShareWarning
        object MoreThanAmount : ShareWarning
    }

    /** The fee's share in percent when [shareWarning] would warn, else null: what a review shows. */
    fun warnedSharePercent(fee: Long, amount: Long): Long? =
        if (shareWarning(fee, amount) == null) null else feeSharePercent(fee, amount)

    /** A warning when the fee is [SHARE_WARN_PERCENT] percent of [amount] or more, else null (its sentence chosen
     *  by the app). */
    fun shareWarning(fee: Long, amount: Long): ShareWarning? {
        val share = feeSharePercent(fee, amount) ?: return null
        if (share < SHARE_WARN_PERCENT) return null
        return if (fee >= amount) ShareWarning.MoreThanAmount else ShareWarning.Percent(share)
    }
}
