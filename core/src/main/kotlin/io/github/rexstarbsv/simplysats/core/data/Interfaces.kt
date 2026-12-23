// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.data

import io.github.rexstarbsv.simplysats.core.lock.LockError
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.paymail.PayMailProblem
import io.github.rexstarbsv.simplysats.core.model.AddressEntry
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import io.github.rexstarbsv.simplysats.core.model.Balance
import io.github.rexstarbsv.simplysats.core.model.Chain
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.GapStatus
import io.github.rexstarbsv.simplysats.core.model.HistoryRow
import io.github.rexstarbsv.simplysats.core.model.Quote
import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.model.Seal
import io.github.rexstarbsv.simplysats.core.model.StartResult
import io.github.rexstarbsv.simplysats.core.model.WalletInfo

/** Inkan seals for public data only. Never a seal of words, a seed or any private key. */
interface SealProvider {
    fun wallet(accountPubKey: ByteArray): Seal
    fun address(address: String): Seal
    fun signer(devicePubKeyHex: String): Seal
    fun file(sha256Hex: String): Seal
}

/** The word list used for autocomplete and validity checks while typing. */
interface WordList {
    fun suggest(prefix: String, limit: Int = 4): List<String>
    fun contains(word: String): Boolean
}

data class NewWalletRequest(
    val level: ColdLevel,
    val wordCount: Int,
    val passphrase: String?,
    val diceEntropy: String?,
    /** The words come from the rolls alone (core `DiceOnly`); fewer rolls than its floor are refused. */
    val diceOnly: Boolean = false,
)

/** The answer of [WalletRepository.commit]. */
sealed interface CommitResult {
    data class Saved(val wallet: WalletInfo) : CommitResult
    data object NeedsNewerAndroid : CommitResult
    data object NoLock : CommitResult
    data object Duplicate : CommitResult

    /** The phone holds the most wallets it takes ([io.github.rexstarbsv.simplysats.core.vault.WalletLimit.MAX]); nothing was saved. */
    data object WalletLimit : CommitResult
    data object WrongSecret : CommitResult
    data class Throttled(val waitSeconds: Int) : CommitResult
    data object Failed : CommitResult

    /** A wallet with keys needs a stronger lock than the one set (a PIN of 10 digits, or a password). */
    data object LockTooWeak : CommitResult
    data class CannotOpen(val problem: StorageProblem) : CommitResult
}

/** Why stored data cannot be opened. None of them is a wrong PIN or password. */
enum class StorageProblem {
    /** A Keystore key or a file is gone or damaged for good: only the recovery words bring the wallets back. */
    LOST,

    /** Written by a newer version of the app: updating opens it. */
    NEWER_VERSION,

    /** The phone's secure storage did not answer. Nothing is lost; try again. */
    BUSY,

    /** A wallet listed as damaged opens again, or could not be read just now: nothing was erased and the list was read again. */
    CHANGED_NOW,
}

/** The network side of a wallet: the real network code implements it, a fixture stands in for it in tests. */
interface WalletNetwork {
    /** The scan's figures, or null when the wallet's saved history cannot be read now: never a number then. */
    fun balance(id: String): Balance?

    /** Whether [balance] of this wallet answers from memory now, so a screen may ask on its own thread without waiting for a read. */
    fun balanceLoaded(id: String): Boolean = true

    /** Runs [block] so that many wallets' saved histories are read with as few Keystore calls as possible. */
    fun <T> batched(block: () -> T): T = block()

    /** A wallet is about to be erased: what is held for it is dropped, a load under way finishes first, and none starts again. */
    fun forget(id: String) {}

    /** The erase of [id] did not go through: it may load again. */
    fun unforget(id: String) {}

    fun route(): RouteState
    fun retryRoute()
}

interface WalletRepository : WalletNetwork {
    fun start(): StartResult

    /** How many more wallets may be added (0 at or over the limit). Early notice only: the add itself is checked in the vault. */
    fun walletRoom(): Int = Int.MAX_VALUE

    /** Told how far the start check has got ([done] of [total] wallets), from the thread that runs [start]. Null stops it. */
    fun startProgress(listener: ((done: Int, total: Int) -> Unit)?) {}
    fun wallets(): List<WalletInfo>
    fun currentId(): String?
    fun select(id: String)

    /** Makes a saved wallet the current one after the typed PIN or password ([secret], never the fingerprint). */
    fun selectChecked(id: String, secret: String): UnlockResult = UnlockResult.Wrong

    /** Whether this phone may create or restore a wallet that holds spendable keys (level 1). */
    fun mayHoldKeys(): Boolean

    /** Starts a new wallet. Nothing is saved until [commit]. */
    fun beginNew(request: NewWalletRequest): WalletInfo

    /** The seal of the wallet these words open, or null when they are not a valid phrase. */
    fun previewRestore(words: List<String>, passphrase: String?): Seal?

    /**
     * Whether this phone already holds the wallet these words give. Asked before the scan: the duplicate
     * test needs only the account key, which the preview has already derived, and running it inside
     * commit meant a wasted restore, a full network scan and a PIN before the refusal (B7).
     */
    fun alreadyHolds(words: List<String>, passphrase: String?): Boolean

    /** Takes words typed for a restore as a wallet waiting to be [commit]ted. */
    fun commitRestore(words: List<String>, passphrase: String?, level: ColdLevel): WalletInfo

    /**
     * Saves a wallet whose gate has passed. Every kind needs the typed PIN or password ([secret]) once the lock is set:
     * level 1 to seal the words, the others because a saved wallet decides where the next deposit goes.
     */
    fun commit(id: String, secret: String?): CommitResult
    fun addWatch(xpub: String): WalletInfo?

    /**
     * A level 2 wallet read from a backup file: the account xpub and the word shape a paper spend asks (the count and whether a
     * 25th word is used), no word. Waits to be [commit]ted. Null when the xpub is not an account node or the count is not valid.
     */
    fun addLevelTwo(xpub: String, wordCount: Int, usesPassphrase: Boolean): WalletInfo? = null

    /**
     * A level 3 wallet enrolled with an offline signer, whose export and key check passed, waiting to be [commit]ted.
     * Null when the xpub is not an account node.
     */
    fun addSigner(xpub: String, signer: io.github.rexstarbsv.simplysats.core.signer.SignerEnrolment, name: String): WalletInfo? = null

    /** The signer a level 3 wallet was enrolled with, or null. */
    fun signerOf(walletId: String): io.github.rexstarbsv.simplysats.core.signer.SignerEnrolment? = null

    /**
     * A wallet read from a backup file, waiting to be [commit]ted. Unlike [commitRestore] it has NOT passed the re-entry
     * gate: the words are shown once ([BackupSource.words]) and the gate follows. Null when the words are not a valid phrase.
     */
    fun beginFromFile(words: List<String>, passphrase: String?, level: ColdLevel, name: String): WalletInfo? = null
    fun rename(id: String, title: String)

    /** Renames a saved wallet after the typed PIN or password ([secret], never the fingerprint). */
    fun renameChecked(id: String, title: String, secret: String): UnlockResult = UnlockResult.Wrong

    /** Changes a saved wallet's cold level after the typed PIN or password ([secret], never the fingerprint). No coin moves. */
    fun changeLevel(id: String, change: LevelChange, secret: String): LevelChangeResult = LevelChangeResult.Failed

    /** The coins of this wallet are being moved to a fresh level 3 wallet: it is kept, with a banner, until they have arrived. */
    fun markMovePending(id: String): Boolean = false

    /** After the move has confirmed (the caller checked the proven balance is 0): the wallet is kept for watching only. Needs the typed secret. */
    fun finishMove(id: String, secret: String): UnlockResult = UnlockResult.Wrong

    /** The user gives up the move: the wallet is as it was before it was marked. Needs the typed secret. */
    fun cancelMove(id: String, secret: String): UnlockResult = UnlockResult.Wrong

    /** A level 2 wallet's words matched its xpub in a paper spend: the word count and 25th-word bit they showed are recorded. */
    fun correctWordShape(id: String, wordCount: Int, usesPassphrase: Boolean) {}

    /** Needs the typed PIN or password, always. Removes this wallet and no other. */
    fun erase(id: String, secret: String): UnlockResult

    /** The keys the last erase could not delete from the phone's secure storage, as what they were for. Empty when all went. */
    fun undeletedKeys(): List<Vault.KeyRole> = emptyList()

    /** Tries again only those keys, and returns the ones still left. */
    fun retryKeyDeletes(): List<Vault.KeyRole> = emptyList()

    /** The erase screen was closed: nothing is kept to retry. */
    fun forgetUndeletedKeys() {}

    /** True once when the last full reset could not delete the app's shared keys. Never offered for retry. */
    fun takeResetKeysLeft(): Boolean = false
    fun discardUnpassed()

    /** Wallets on the phone that cannot be opened. They are shown, never hidden, with the way back: the words. */
    fun damaged(): List<UnreadableWallet> = emptyList()

    /** Removes one wallet that cannot be opened. Needs the typed PIN or password, like [erase]. */
    fun eraseDamaged(id: String, secret: String): UnlockResult = UnlockResult.Wrong

    /** Whether the whole store cannot be opened, so the app may offer to erase it and restore from the words. */
    fun unreadable(): UnreadableKind = UnreadableKind.NONE

    /** Starts again from the words. A lost lock needs no secret (none can be checked); damaged wallets need the typed one. */
    fun eraseUnreadable(secret: String?): UnlockResult = UnlockResult.Wrong
}

class UnreadableWallet(val id: String, val problem: StorageProblem)

/** [LOCK_RETRY]: the lock did not read, seen once so far. Close the app and open it again; no erase is offered. */
enum class UnreadableKind { NONE, LOCK_LOST, WALLETS_DAMAGED, LOCK_RETRY }

fun WalletRepository.current(): WalletInfo? = wallets().firstOrNull { it.id == currentId() }

/** Compares what the user typed with the wallet. Opens the gate only on a match. */
interface BackupGate {
    fun verify(walletId: String, words: List<String>, passphrase: String?): Boolean

    /**
     * Whether [words] alone are this wallet's words, judged with the wallet's OWN 25th word rather than
     * a typed one. Used only to tell a wrong 25th word apart from wrong words: [verify] returns a single
     * false for a failing checksum, for another wallet's valid words and for a wrong 25th word alike, so
     * somebody whose words were all correct was sent to re-check correct words (C6).
     *
     * Verifying with no passphrase cannot do this: a wallet whose account key was derived WITH a 25th
     * word never matches words alone, so every case would look like wrong words.
     */
    fun wordsMatchOwnPassphrase(walletId: String, words: List<String>): Boolean
}

/** Words exist in memory only for a level 1 wallet, or for a new wallet until its gate passes. */
interface BackupSource {
    /** The words of a new wallet that has not been saved yet. A saved wallet gives none here, use [reveal]. */
    fun words(walletId: String): List<String>?

    /** The words of a saved level 1 wallet, after the typed PIN or password. */
    fun reveal(walletId: String, secret: String): RevealResult
    fun pathLine(walletId: String): String
}

sealed interface RevealResult {
    data class Words(val words: List<String>) : RevealResult {
        override fun toString(): String = "RevealResult.Words(hidden)"
    }
    data object Wrong : RevealResult
    data class Throttled(val waitSeconds: Int) : RevealResult
    data object Unavailable : RevealResult
    data class CannotOpen(val problem: StorageProblem) : RevealResult
}

/** A transaction of a batch that went out or may have: its place in the batch, its id, and the old coins it takes (`txid:vout`). */
class BatchOut(val place: Int, val txid: String, val spends: List<String> = emptyList()) {
    override fun toString(): String = "BatchOut($place)"
}

/**
 * The destinations of one sweep batch: [entries] in address order, the first [holes] of them reserved addresses a former batch left unpaid.
 * [usedBefore] are the receive indices already used, which the sender's order rule counts from.
 */
class ReceiveBatch(val entries: List<AddressEntry>, val holes: Int, val usedBefore: Set<Long> = emptySet(), val prefer: Set<Int> = emptySet()) {
    val fresh: List<AddressEntry> get() = entries.drop(holes)
    override fun toString(): String = "ReceiveBatch(${entries.size} addresses)"
}

interface AddressBook {
    fun receiveAddress(walletId: String): AddressEntry?

    /** "Check again": lets the wallet's unfinished restore check run once more, now. Nothing else moves. */
    fun checkAgain(walletId: String) {}

    /** Moves on by one inside the gap limit, or null when the limit is reached (or no address can be given). */
    fun nextAddress(walletId: String): AddressEntry?

    /**
     * The receive addresses a batch of [count] sweep transactions would pay, one each, in address order: the reserved ones nobody has paid
     * yet first (lowest first), then new ones in a row. [count] may be any size, even past the gap limit, because every address of the
     * batch is the destination of a transaction of that batch ([ReceiveBatch]); null when the wallet cannot give that many safely. Moves nothing.
     */
    fun peekReceive(walletId: String, count: Int, prefer: Set<Int> = emptySet()): ReceiveBatch? =
        if (count == 1) receiveAddress(walletId)?.let { ReceiveBatch(listOf(it), 0) } else null

    /** Reserved addresses whose hold ran out, each with the old coins (`txid:vout`) its sweep was to take: a batch sweeping any of them [peekReceive]s that address first, so the same group is paid to the same address. */
    fun lapsedHolds(walletId: String): Map<Int, List<String>> = emptyMap()

    /** Claims [batch] in one step; false (and nothing moved) when the wallet no longer gives the same addresses. The claim stays until a proven payment uses each address. */
    fun reserveReceive(walletId: String, batch: ReceiveBatch): Boolean =
        batch.entries.size == 1 && receiveAddress(walletId)?.index == batch.entries[0].index

    /**
     * What became of the transactions of [batch]: [sent] went out or may have (an answer was lost); their addresses are held back from every use
     * until a proof settles them. [notOut] (places in its entries) certainly did not and will not be sent: their addresses are free to be paid
     * by anyone or by the next batch. A place in neither stays held, as a Send again may still reach it.
     */
    fun batchSent(walletId: String, batch: ReceiveBatch, sent: List<BatchOut>, notOut: List<Int> = emptyList()) {}

    /** Gives back the new addresses of a claim none of whose transactions went out, if the receive screen has not moved since. */
    fun releaseReceive(walletId: String, batch: ReceiveBatch) {}

    /** The receive addresses given out and not yet proven paid, oldest first. At the limit these are the ones to reuse. */
    fun outstanding(walletId: String): List<AddressEntry> = emptyList()
    fun list(walletId: String, chain: Chain): List<AddressEntry>
    fun gap(walletId: String): GapStatus
    fun xpub(walletId: String): String
}

interface HistorySource {
    fun page(walletId: String, offset: Int, limit: Int): List<HistoryRow>
}

/** The answer of [SendPlanner.prepare]. */
sealed interface Prepared {
    /** Coins chosen, fee and change worked out, and (for a wallet that sends) the second operator agrees every coin is unspent. */
    class Ready(val quote: Quote) : Prepared

    /** The amount is more than the proven spendable balance, or the balance does not cover amount and fee. */
    data class Insufficient(val spendableSats: Long, val wantedSats: Long) : Prepared

    /** The payment is below the dust limit. */
    data class Dust(val minimumSats: Long) : Prepared

    /** A second operator says a coin is spent or does not know it. Nothing is offered for signing. */
    data object CoinSpent : Prepared

    /** No second operator answered, so the coins cannot be checked now. */
    data object CannotCheck : Prepared

    /**
     * Every change address a restore from the words would reach shows use (too many payments waiting to be confirmed,
     * or a source reporting use that is not proven): no change address is safe to give, so nothing is planned.
     */
    data object ChangeBlocked : Prepared

    /** The address is not one this wallet pays. */
    data object BadAddress : Prepared

    /** The wallet's saved history cannot be read now, so no coin is known: nothing is planned or computed. */
    data object HistoryUnavailable : Prepared

    /** This wallet does not send from the phone (watch-only, level 2 or 3). */
    data object NotSupported : Prepared

    /** Level 3: every proven coin is left out of a signer spend (its parent is too big, or not held now): [skipped] names them. */
    data class SignerParents(val skipped: List<io.github.rexstarbsv.simplysats.core.model.SkippedCoin>) : Prepared

    /** Level 3: the request would need [frames] QR frames, more than the [limit] a signer loop keeps. Nothing was offered. */
    data class RequestTooBig(val frames: Int, val limit: Int) : Prepared

    /** The PayMail host's answer was not usable ([problem]); nothing was offered. */
    data class PayMailRefused(val problem: PayMailProblem) : Prepared

    /** The PayMail host does not accept Tor. The screen may offer one direct request, saying the host will see the phone's address. */
    data object PayMailTorRefused : Prepared

    /** A re-plan was asked for but no reviewed plan is waiting (it expired or was cleared): the review stands as it was. */
    data object Stale : Prepared
}

/** The answer of [SendPlanner.send]. */
sealed interface SendResult {
    /** An operator took the transaction ([judged]: a node accepted it). It stays "not yet seen" until a source reports it. */
    data class Sent(
        val txid: String, val judged: Boolean, val hostConfirmed: Boolean = true,
        /** What the user's relay bridge answered, when one is set: the send's detail line. */
        val bridge: io.github.rexstarbsv.simplysats.core.bridge.BridgeBroadcast? = null,
    ) : SendResult

    /** The PayMail host refused the payment plainly, so nothing was broadcast. It has the signed bytes, so the coins stay held as may-have-gone-out. */
    data class HostRejected(val reason: String) : SendResult
    data object WrongSecret : SendResult
    data object WrongPassphrase : SendResult
    data class Throttled(val waitSeconds: Int) : SendResult
    data class CannotOpen(val problem: StorageProblem) : SendResult

    /** The reviewed plan is gone, too old, or its coins changed: nothing was signed, make the plan again. */
    data object Stale : SendResult

    /** The coins were checked by one source only and the spend was not ticked for that. Nothing was signed. */
    data object OneSourceNotTicked : SendResult

    /** The payee's host is not told of this payment and "I understand" was not ticked. Nothing was signed. */
    data object HostNotToldNotTicked : SendResult

    /** The payment spends held coins (the check before spending could not run for them) and "I understand" was not ticked. Nothing was signed. */
    data object HeldNotTicked : SendResult

    /** The signed transaction differs from the reviewed one, or the phone's own check refused it. Nothing was sent. */
    data object Refused : SendResult

    /** An operator's node judged the transaction and said no. It has the signed bytes, so the coins stay held as may-have-gone-out. */
    data class Rejected(val reason: String) : SendResult

    /** No operator took it and none may hold it. */
    data class NotSent(val reason: String) : SendResult

    /** An operator's answer was lost: the coins count as spent until a pass settles them. */
    data class MayHaveGoneOut(val reason: String) : SendResult

    /** Level 3: the offline signer's answer does not match the payment that was reviewed. Nothing was signed or sent; the review stands. */
    data class BadAnswer(val problem: io.github.rexstarbsv.simplysats.core.signer.SignerProblem) : SendResult
}

interface SendPlanner {
    /** The most this wallet can send in one payment at [feePerKb] (satoshis per 1000 bytes); a higher rate leaves a little less. */
    fun maxSendable(walletId: String, feePerKb: Long = io.github.rexstarbsv.simplysats.core.TxBuilder.DEFAULT_FEE_PER_KB): Long

    /**
     * Blocking. A payment to a PayMail name: the host is asked over Tor for the outputs of [sats], and the quote that comes
     * back lists every one of them. [direct]: the user agreed that this payment's requests to the host go without Tor.
     * [feePerKb] is the network fee rate the plan is built at.
     */
    fun preparePayMail(walletId: String, handle: String, sats: Long, direct: Boolean, feePerKb: Long = io.github.rexstarbsv.simplysats.core.TxBuilder.DEFAULT_FEE_PER_KB): Prepared

    /** Blocking (the app runs it off the main thread). [sats] null: send everything that can be sent. [feePerKb] is the network fee rate. */
    fun prepare(walletId: String, address: String, sats: Long?, feePerKb: Long = io.github.rexstarbsv.simplysats.core.TxBuilder.DEFAULT_FEE_PER_KB): Prepared

    /**
     * Blocking. Re-plan the payment under review at a new [feePerKb], reusing exactly the outputs already reviewed and, for a
     * PayMail payment, the host's offer already received, so the host is never asked again just to change a fee. Used by the
     * per-transaction fee override. [Prepared.Stale] when no reviewed plan is waiting (it expired or was cleared).
     */
    fun replan(walletId: String, feePerKb: Long): Prepared = Prepared.Stale

    /** Level 3: the animated QR frames of the signer request for the reviewed [quote] (empty when there is none). */
    fun requestFrames(quote: Quote): List<String>

    /** Level 3: the review of a signer request this wallet is still waiting an answer for, or null. */
    fun waitingQuote(walletId: String): Quote? = null

    /**
     * Blocking. Level 3: the signer's answer, as the bytes the scanned frames made, checked against the transaction the
     * phone froze, then the final check and the broadcast. Nothing is signed or sent for an answer with any fault.
     */
    fun acceptResponse(walletId: String, quote: Quote, response: ByteArray): SendResult = SendResult.Stale

    /**
     * "Spend anyway": from now on this wallet's plans may take its held coins (proven earlier at an address the last pass could not
     * read), which no second operator is asked about; a plan that does says so in its quote and needs its own tick. Off by default
     * and never remembered.
     */
    fun spendHeldAnyway(walletId: String, on: Boolean) {}

    /** What the wallet's held coins add up to (the immature ones left out), or 0. */
    fun heldSats(walletId: String): Long = 0

    /** Blocking. Unlocks with the typed [secret] (and [passphrase] for a 25th word wallet), signs, checks and broadcasts exactly [quote]. */
    fun send(walletId: String, quote: Quote, secret: String, passphrase: String): SendResult
}

sealed interface UnlockResult {
    data object Ok : UnlockResult
    data object Wrong : UnlockResult
    data class Throttled(val waitSeconds: Int) : UnlockResult

    /** The stored data cannot be opened on this phone. Not a wrong secret: no delay and no count. */
    data class CannotOpen(val problem: StorageProblem) : UnlockResult

    /** The secret was right, but a deletion could not be verified: nothing was changed. Not a wrong secret. */
    data object NotVerified : UnlockResult
}

/**
 * The one lock of the app: a PIN (10 or more digits) or a password (8 or more characters), always set.
 * The fingerprint is an add-on that opens the screens and nothing else: the typed secret is needed after
 * a restart, after 5 failed fingerprint tries, and for showing words, erasing and changing the lock.
 */
interface AppLock {
    val isSet: Boolean
    val kind: LockKind?
    val isUnlocked: Boolean

    /** Whether the phone has secure hardware, so the fingerprint add-on may be offered. */
    val hasSecureHardware: Boolean
    val fingerprintOn: Boolean

    /** Counts the secrets and fingerprints accepted this run, so a late opening can tell that a newer one owns the session. */
    val acceptances: Int get() = 0

    /** Whether the fingerprint button may be shown now (on, secret typed this run, fewer than 5 failures). */
    val fingerprintUsable: Boolean

    /**
     * The secret typed last was right but falls short of [LockRules] (a lock made by an older version). The fingerprint is
     * not offered, and the lock screen asks for a new secret, until the lock is changed.
     */
    val mustChange: Boolean

    /** First setup only. Null when set, otherwise what is wrong with the secret (see [LockRules]). */
    fun setSecret(kind: LockKind, secret: String): LockError?
    fun setPassword(password: String): Boolean = setSecret(LockKind.PASSWORD, password) == null

    /** Checks a typed secret. Wrong ones cost growing delays and nothing else. */
    fun verify(secret: String): UnlockResult
    fun change(old: String, kind: LockKind, new: String): VaultOutcome<Unit>
    fun setFingerprint(secret: String, on: Boolean): VaultOutcome<Unit>
    fun fingerprintAccepted(): Boolean

    /** Returns true when the fingerprint is now off until the secret is typed. */
    fun fingerprintRejected(): Boolean
    fun relock()
}

/**
 * What [SecretSource.open] hands over for one print. [toString] never shows them. The phrase (single-spaced words)
 * and the key are char arrays that [wipe] zeroes; the holder wipes them as soon as the print job ends. What this
 * cannot do: [wordList] and the sheet built from it are Strings, which stay on the heap until collection, and the
 * key text starts as the String Bip32.xprv returns. The array copies are the part that is wiped.
 */
class OpenedSecrets(val phrase: CharArray, xprv: CharArray?) {
    var xprv: CharArray? = xprv
        private set

    /** The words as Strings, for the sheet. Made when asked; the caller keeps them no longer than the sheet needs. */
    fun wordList(): List<String> = splitWords(phrase)

    /** Drops and zeroes the private key, for a wallet with a 25th word. */
    fun dropXprv() {
        xprv?.fill('\u0000')
        xprv = null
    }

    fun wipe() {
        phrase.fill('\u0000')
        dropXprv()
    }

    override fun toString(): String = "OpenedSecrets(hidden)"
}

/** The space-separated words of [chars] as Strings, equal to `String(chars).split(" ")` without a String of the whole phrase. */
fun splitWords(chars: CharArray): List<String> {
    val out = ArrayList<String>()
    var start = 0
    for (i in 0..chars.size) {
        if (i == chars.size || chars[i] == ' ') {
            out.add(String(chars, start, i - start))
            start = i + 1
        }
    }
    return out
}

sealed interface SecretOutcome {
    data class Opened(val secrets: OpenedSecrets) : SecretOutcome
    data object Wrong : SecretOutcome
    data object WrongPassphrase : SecretOutcome
    data class Throttled(val waitSeconds: Int) : SecretOutcome
    data object Unavailable : SecretOutcome
    data class CannotOpen(val problem: StorageProblem) : SecretOutcome
}

/**
 * The words and the account private key, for the opt-in printed sheet only. Always behind the typed PIN or
 * password (never the fingerprint) and never for a watch-only wallet or a level 2 or 3 wallet. A wallet with a
 * 25th word needs it typed again, because it is not stored. The caller keeps the result for one print and drops it.
 */
interface SecretSource {
    /** Whether this phone holds secrets for the wallet at all. */
    fun available(walletId: String): Boolean
    fun open(walletId: String, secret: String, passphrase: String): SecretOutcome
}

/** The safe default: nothing to print. */
object NoSecrets : SecretSource {
    override fun available(walletId: String): Boolean = false
    override fun open(walletId: String, secret: String, passphrase: String): SecretOutcome = SecretOutcome.Unavailable
}

/** What the last run of the scan says besides the figures: see [io.github.rexstarbsv.simplysats.core.ledger.Notice]. */
class LedgerStatus(
    val notice: io.github.rexstarbsv.simplysats.core.ledger.Notice,
    /** How old the last complete figures are, or null when no pass has read everything yet. */
    val ageMillis: Long?,
    val running: Boolean,
    /** The state file was damaged and is being rebuilt by a fresh pass. */
    val rebuilt: Boolean = false,
    /** Operators that sent a branch or bytes that cannot be true. */
    val badSources: Int = 0,
    /** Payments sent that no pass has reported yet: "Sent, not yet seen". */
    val sentNotSeen: Int = 0,
    /** Payments an operator's answer was lost for: they may or may not have gone out, and their coins count as spent. */
    val mayHaveGoneOut: Int = 0,
    /** The wallet was kept after an unfinished restore: the two-operator check runs at the next online moment. */
    val restorePending: Boolean = false,
    /** Proven coins found more than 20 addresses past the proven depth, where a restore would not look: "move it". */
    val beyondWindowCoins: Int = 0,
    val beyondWindowSats: Long = 0,
    /** How many sources the last restore asked: 0 when none ran. */
    val restoreSources: Int = 0,
    /** History rows no proof backs yet (reported or immature): a payment sent or received that is not proven. */
    val unprovenRows: Int = 0,
    /** Addresses of each chain a running restore has read so far (0 when none runs). */
    val checkedReceive: Int = 0,
    val checkedChange: Int = 0,
    /** What the last complete pass set aside, as counts (docs/reference/proofs-and-states.md): addresses with too many transactions to read. */
    val setAsideHistory: Int = 0,
    /** Addresses left out because the pass would have listed too many transactions. */
    val setAsideCrowded: Int = 0,
    /** Transactions longer than the app reads. */
    val setAsideLong: Int = 0,
    /** Addresses not read this time, to keep the pass short. */
    val setAsideBudget: Int = 0,
    /** Small coins on busy addresses that were listed and not read. */
    val coinsUnread: Int = 0,
    /** What the unread coins add up to on the operators' word: shown beside the count. */
    val coinsUnreadSats: Long = 0,
    /** Coins proven earlier that the last pass could not re-check: how many, what they add up to, and when the earliest was last proven. */
    val heldCoins: Int = 0,
    val heldSats: Long = 0,
    val heldSinceMillis: Long? = null,
    /** The operators that sent more than the limit for the transactions set aside as too long: their say, shown beside the count. */
    val setAsideLongBy: Set<String> = emptySet(),
    /** What the running (or last) pass is doing, for the progress line; null where nothing tracks it. */
    val progress: ScanProgress? = null,
)

/**
 * A pass as a progress line reads it. [read] of about [wanted] addresses (0: not known), [longReadBytes] of a transaction too long to hold
 * being read from server number [server] (0: none), [waitingMs] since the request in flight was sent and nothing came back, and how
 * the last pass ended: [cancelled] by the user, [finishedMillis] when it ended.
 */
class ScanProgress(
    val startedMillis: Long, val read: Int = 0, val wanted: Int = 0, val longReadBytes: Long = 0, val server: Int = 0,
    val waitingMs: Long = 0, val cancelled: Boolean = false, val finishedMillis: Long = 0,
)

/** The scan as the screens ask it. Blocking calls: the app runs them off the main thread. */
interface LedgerView {
    fun status(walletId: String): LedgerStatus
    fun refresh(walletId: String)
    fun restore(walletId: String)

    /** The chain tip height the wallet holds, a clock-free "when" for the backup indicator; null when no tip is known yet. */
    fun tipHeight(): Int? = null

    /** Calls the running pass off: it ends incomplete, blames nobody and loses nothing proven. */
    fun cancel(walletId: String) {}

    /** The user accepts that the coins the last pass listed and did not read are left out (their amount was shown). Clears the notice, for this run. */
    fun acknowledgeUnread(walletId: String) {}

    /** Retry after the saved history could not be read: the next read asks for it again at once. */
    fun retryHistory(walletId: String) {}

    /** "Keep the wallet and check later": the two-operator restore check is scheduled for the next online moment. */
    fun deferRestore(walletId: String) {}

    /** The user's explicit release of payments flagged "may have gone out", after a plain warning. Returns how many. */
    fun releaseHeld(walletId: String): Int = 0

    /** The manual check of every coin with a second operator (spec 7.2). Blocking. Spent coins go back to Reported. */
    fun secondSource(walletId: String): SecondSourceOutcome = SecondSourceOutcome.CannotCheck

    /**
     * The wallet's unspent coins as the coins screen reads them, each by its outpoint, with its amount and where it stands.
     * The held coins (proven earlier, not re-checked) are in the list too, marked [CoinRow.held]. Empty when nothing can be
     * read now. Read-only: freezing a coin is a separate choice kept in the wallet's own frozen set, not here.
     */
    fun coins(walletId: String): List<CoinRow> = emptyList()
}

/**
 * One unspent coin of a wallet for the coins screen: the outpoint ([txid]:[vout]), its amount, where its proof stands, and
 * whether it is [held] (proven earlier and not re-checked, so outside the totals) or [immature] (a coinbase under 100 blocks).
 */
class CoinRow(
    val txid: String, val vout: Int, val sats: Long,
    val state: io.github.rexstarbsv.simplysats.core.ledger.CoinState, val held: Boolean, val immature: Boolean,
    /** The coin looks like it may carry a 1Sat Ordinal (the same test the spend side uses to leave it out): shown "view only", never offered to a spend. */
    val ordinal: Boolean = false,
) {
    override fun toString(): String = "CoinRow(vout=$vout, state=$state, held=$held, immature=$immature, ordinal=$ordinal)"
}

/** One coin's line in the manual second-source check. */
class SecondSourceRow(
    val address: String, val chain: Int, val index: Long, val txid: String, val vout: Int, val sats: Long,
    val verdict: io.github.rexstarbsv.simplysats.core.send.CoinVerdict,
) {
    override fun toString(): String = "SecondSourceRow(verdict=$verdict)"
}

sealed interface SecondSourceOutcome {
    /** A verdict for every coin the wallet holds. Coins the second operator lists as spent are already marked for a fresh pass. */
    class Checked(val rows: List<SecondSourceRow>) : SecondSourceOutcome

    /** No second operator could be asked: only one set, none reachable, no route. */
    data object CannotCheck : SecondSourceOutcome

    data object NoCoins : SecondSourceOutcome
}

object NoLedger : LedgerView {
    override fun status(walletId: String) = LedgerStatus(io.github.rexstarbsv.simplysats.core.ledger.Notice.NONE, null, false)
    override fun refresh(walletId: String) {}
    override fun restore(walletId: String) {}
}

class Services(
    wallets: WalletRepository,
    val gate: BackupGate,
    val backup: BackupSource,
    val addresses: AddressBook,
    val history: HistorySource,
    send: SendPlanner,
    val lock: AppLock,
    val words: WordList,
    val seals: SealProvider,
    val secrets: SecretSource = NoSecrets,
    val clock: () -> Long,
) {
    /** The one gate every entry point and the guarded services below ask: closed when the copy check found a cloner. */
    val copyGate = io.github.rexstarbsv.simplysats.core.guard.CopyGate { copy }

    /** Making wallets, taking words and changing level refuse through [copyGate]; the rest is the wallets as given. */
    val wallets: WalletRepository = GuardedWallets(wallets, copyGate)
    private val rawWallets = wallets

    /** Signing and sending refuse through [copyGate]. */
    val send: SendPlanner = GuardedSend(send, copyGate)
    private val rawSend = send

    /**
     * Writes the automatic History note of a sweep transaction that went out, keyed by txid: [kind] says where it came from, [part] of
     * [total] is 0 when the sweep was one transaction. Never overwrites a note the user wrote. The app sets it. Notes are kept on the phone and go into the encrypted backup file.
     */
    var autoNote: (txid: String, kind: io.github.rexstarbsv.simplysats.core.vm.NoteKind, part: Int, total: Int) -> Unit = { _, _, _, _ -> }

    /** The scan's notes and refresh. Set with [withLedger]; [NoLedger] (nothing to say) otherwise. */
    var ledger: LedgerView = NoLedger
        private set

    fun withLedger(view: LedgerView): Services =
        Services(rawWallets, gate, backup, addresses, history, rawSend, lock, words, seals, secrets, clock).also {
            it.ledger = view; it.backupVault = backupVault; it.sweepNet = rawSweepNet; it.radios = radios; it.paper = rawPaper; it.net = net; it.copy = copy
        }

    /**
     * What the copy check found (see [io.github.rexstarbsv.simplysats.core.guard.CopyGuard]). The wiring sets it once at start. While it
     * refuses (a cloner) nothing is created, no words or keys are taken and nothing is spent; watching, backing up and erasing stay.
     * Another user space only gives a notice.
     */
    var copy: io.github.rexstarbsv.simplysats.core.guard.CopyVerdict = io.github.rexstarbsv.simplysats.core.guard.CopyVerdict.CLEAR

    /** The phone's radios, read for level 2 (words are shown or typed only with every radio off). The wiring sets it; all off otherwise. */
    var radios: io.github.rexstarbsv.simplysats.core.radio.RadioGuard = io.github.rexstarbsv.simplysats.core.radio.QuietRadios

    /** Signing a level 2 spend from paper. The wiring sets it; nothing otherwise. */
    var paper: io.github.rexstarbsv.simplysats.core.send.PaperSpender = GuardedPaper(io.github.rexstarbsv.simplysats.core.send.NoPaperSpender, copyGate)
        set(value) { rawPaper = value; field = GuardedPaper(value, copyGate) }
    private var rawPaper: io.github.rexstarbsv.simplysats.core.send.PaperSpender = io.github.rexstarbsv.simplysats.core.send.NoPaperSpender

    /**
     * The app's network state. The app wiring sets its own (offline at every start); this default is online, for the
     * fixtures of the gallery and the tests, which have no network to ask about.
     */
    var net: io.github.rexstarbsv.simplysats.core.net.NetworkSession = io.github.rexstarbsv.simplysats.core.net.NetworkSession(startOnline = true)

    /** Whether a network action can be tried now: offline asks the user first, so only a failed route blocks it. */
    fun canReach(): Boolean = !net.mode.online || wallets.route() != io.github.rexstarbsv.simplysats.core.model.RouteState.NONE

    /** The sweeps' own network: their own engine and circuits, apart from the wallet's. Set by the wiring; [NoSweepNetwork] otherwise. */
    var sweepNet: io.github.rexstarbsv.simplysats.core.sweep.SweepNetwork = GuardedSweepNetwork(io.github.rexstarbsv.simplysats.core.sweep.NoSweepNetwork, copyGate)
        set(value) { rawSweepNet = value; field = GuardedSweepNetwork(value, copyGate) }
    private var rawSweepNet: io.github.rexstarbsv.simplysats.core.sweep.SweepNetwork = io.github.rexstarbsv.simplysats.core.sweep.NoSweepNetwork

    /** What the backup file reads from the vault. The wiring sets it once, right after building the services. */
    var backupVault: io.github.rexstarbsv.simplysats.core.backup.BackupVault = io.github.rexstarbsv.simplysats.core.backup.NoBackupVault
}
