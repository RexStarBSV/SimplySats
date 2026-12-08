// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.send

import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.model.Quote

/** What [PaperSpender.sign] ended with. */
sealed interface PaperSignResult {
    /** Signed and checked, every key and word wiped. The transaction waits in memory for [PaperSpender.broadcast]. */
    data class Signed(val txid: String) : PaperSignResult

    /** The words (or the 25th word) do not give this wallet's key. Says nothing about which word. */
    data object NotThisWallet : PaperSignResult

    /** A radio came on before signing finished: nothing was kept and everything was wiped. */
    data object Aborted : PaperSignResult

    /** The reviewed plan is gone or too old, or its coins changed: nothing was signed. */
    data object Stale : PaperSignResult

    /** The signed transaction differs from the review, or the phone's own check refused it. Nothing was kept. */
    data object Refused : PaperSignResult

    /** This wallet does not spend from paper. */
    data object NotSupported : PaperSignResult

    /** The coins were checked by one source only and the spend was not ticked for that. Nothing was signed. */
    data object OneSourceNotTicked : PaperSignResult

    /** The payee's host is not told of this payment and "I understand" was not ticked. Nothing was signed. */
    data object HostNotToldNotTicked : PaperSignResult

    /** The payment spends held coins and "I understand" was not ticked. Nothing was signed. */
    data object HeldNotTicked : PaperSignResult
}

/**
 * Level 2: the plan is made on the phone with the network; the words are typed with the radios off; one transaction
 * is signed and kept in memory only; everything secret is wiped; then it is broadcast.
 */
interface PaperSpender {
    /**
     * Blocking. Signs exactly the reviewed plan of [walletId] with the account that [words] and [passphrase] give, only
     * if it is this wallet's. Both arrays are wiped before this returns, whatever the result. [passphrase] is empty for
     * a wallet without a 25th word.
     */
    fun sign(walletId: String, quote: Quote, words: CharArray, passphrase: CharArray): PaperSignResult

    /** A transaction signed here and not yet broadcast or discarded. */
    fun hasSigned(walletId: String): Boolean

    /** Blocking: broadcasts the held transaction through the same route as every send. Only after [sign] returned [PaperSignResult.Signed]. */
    fun broadcast(walletId: String): SendResult

    /**
     * The user left the app for a moment: the signed transaction (it holds no key and no word) is kept for a short while
     * ([WalletSpender.ABSENCE_MS]) so the words need not be typed again. Nothing secret is ever kept. By default it is dropped.
     */
    fun keepThroughAbsence(walletId: String) = discard(walletId)

    /** The id of the held transaction when the user comes back inside the absence limit, else null (and it is dropped). */
    fun signedTxid(walletId: String): String? = null

    /** Drops the held transaction and gives its coins back. Nothing secret was ever kept. */
    fun discard(walletId: String)
}

object NoPaperSpender : PaperSpender {
    override fun sign(walletId: String, quote: Quote, words: CharArray, passphrase: CharArray): PaperSignResult {
        words.fill('\u0000')
        passphrase.fill('\u0000')
        return PaperSignResult.NotSupported
    }

    override fun hasSigned(walletId: String) = false
    override fun broadcast(walletId: String): SendResult = SendResult.Stale
    override fun discard(walletId: String) {}
}
