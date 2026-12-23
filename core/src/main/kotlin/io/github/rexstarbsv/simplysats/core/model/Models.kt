// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

enum class ColdLevel(val number: Int) { ONE(1), TWO(2), THREE(3) }

enum class AmountUnit { BSV, SATS }

enum class ProofState { PROVEN, REPORTED, IMMATURE, UNUSED }

enum class RouteState { TOR, TOR_STARTING, NONE, DIRECT }

enum class Chain(val index: Int) { RECEIVE(0), CHANGE(1) }

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class Protection { PASSWORD, PASSWORD_FINGERPRINT }

/**
 * An Inkan seal: the kind and the full 32-byte anchor (64 hex). The picture is drawn from the anchor. [datum] is the public text
 * the anchor was computed from when the app made the seal itself (the Inkan Checker can type it back), or null. It is never
 * secret and never part of equality: two seals are the same when kind and anchor are.
 */
class Seal(val kind: String, val anchor: String, val datum: String? = null) {
    val fullCode: String get() = inkan.Inkan.CODE_PREFIX + anchor
    val code: String get() = fullCode.substring(0, inkan.Inkan.CODE_PREFIX.length + inkan.Inkan.SHORT_CODE_LEN)

    override fun equals(other: Any?): Boolean = other is Seal && other.kind == kind && other.anchor == anchor
    override fun hashCode(): Int = 31 * kind.hashCode() + anchor.hashCode()
    override fun toString(): String = "Seal(kind=$kind, anchor=$anchor)"
}

data class WalletInfo(
    val id: String,
    val title: String,
    val level: ColdLevel,
    val seal: Seal,
    val watchOnly: Boolean,
    val backupPassed: Boolean,
    val wordCount: Int,
    val hasPassphrase: Boolean,
    val createdMillis: Long? = null,
    /** A level 3 wallet enrolled with an offline signer: it spends through the signer. Without one it only watches. */
    val signer: Boolean = false,
    /** The coins are being moved to a fresh level 3 wallet: Home says so, and offers Erase once the proven balance is 0. */
    val movePending: Boolean = false,
    /** A signer enrolment is stored for this level 3 wallet, whether or not level 3 is switched on in this build. */
    val signerFile: Boolean = false,
) {
    val holdsWords: Boolean get() = level == ColdLevel.ONE && !watchOnly

    /** The line Home shows under the balance, always: what this wallet can and cannot do. */
    val honestLine: HonestLine
        get() = when {
            level == ColdLevel.THREE -> if (signer) HonestLine.SIGNER else HonestLine.WATCH_ONLY
            watchOnly -> HonestLine.WATCH_ONLY
            level == ColdLevel.ONE -> HonestLine.NOT_COLD
            else -> HonestLine.TYPE_WORDS
        }
}

enum class HonestLine { NOT_COLD, TYPE_WORDS, SIGNER, WATCH_ONLY }

/** Proven is checked by us; reportedOnly is what a source says but we have not proven yet. */
data class Balance(val proven: Long, val reportedOnly: Long, val immature: Long = 0)

data class AddressEntry(
    val chain: Chain,
    val index: Int,
    val address: String,
    val state: ProofState,
    val balance: Long,
    val seal: Seal,
    val isGap: Boolean,
) {
    val pathLabel: String get() = "/" + chain.index + "/" + index
}

/**
 * The gap guard's numbers: [unusedOut] addresses given out and not yet proven paid, [remaining] more allowed, the
 * [limit]. [warn] from 15 out; [stopped] at the limit; [mayHaveBeenUsed] when a payment to the address on screen was seen and is not proven.
 */
data class GapStatus(
    val unusedOut: Int,
    val remaining: Int,
    val limit: Int,
    val warn: Boolean = false,
    val stopped: Boolean = remaining <= 0,
    val mayHaveBeenUsed: Boolean = false,
    /** Receive addresses claimed for a sweep whose payment did not go out: the lowest is the one shown. */
    val holes: Int = 0,
    /** A restore from the words could miss payments: 20 or more unused addresses in a row lie before a used one. */
    val gapRisk: Boolean = false,
    /** No receive address is given now: the only one available belongs to a sweep that has not confirmed. */
    val waiting: Boolean = false,
    /** No receive address is given: the restore or import check of this wallet has not completed (running, cancelled, failed or deferred). It ends when a check completes. */
    val scanWait: Boolean = false,
) {
    /**
     * The one gap notice to show when several are true at once, so they never stack: a payment possibly already made to the
     * address on screen, then the restore risk (its text already covers holes and waiting), then unpaid sweep addresses,
     * the 15-out warning, and last the wait for a sweep to confirm.
     */
    fun primaryNotice(): GapNotice = when {
        mayHaveBeenUsed -> GapNotice.MAY_BE_USED
        gapRisk -> GapNotice.RESTORE_RISK
        holes > 0 -> GapNotice.HOLES
        warn -> GapNotice.NEARING_LIMIT
        waiting -> GapNotice.WAITING
        else -> GapNotice.NONE
    }
}

enum class GapNotice { NONE, MAY_BE_USED, RESTORE_RISK, HOLES, NEARING_LIMIT, WAITING }

data class HistoryRow(
    val txid: String,
    val timeMillis: Long,
    val delta: Long,
    val state: ProofState,
    val height: Int?,
    val seen: Boolean,
)

/**
 * One output of a payment. [scriptHex] is set for an output that is not a plain address (a host's own script): then
 * [address] is empty, there is no [seal], and the screen says "not an address".
 */
data class QuoteOutput(val address: String, val sats: Long, val seal: Seal?, val scriptHex: String? = null) {
    val isAddress: Boolean get() = scriptHex == null
}

/**
 * A proven coin a signer spend leaves out: [PARENT_TOO_BIG] when its parent transaction is over the size limit of a
 * signer request, [PARENT_NOT_HELD] when the phone does not hold that parent now (a refresh brings it).
 */
data class SkippedCoin(val txid: String, val vout: Int, val sats: Long, val reason: SkipReason, val parentBytes: Int = 0)

enum class SkipReason { PARENT_TOO_BIG, PARENT_NOT_HELD }

/**
 * What the user reviews: every output, the fee and the change. [dustToFee] is the remainder too small to be a change
 * output that went to the fee instead (already part of [fee]); the prompt says so. [payMail] is the PayMail name the
 * payment was asked for: a claim of the host that gave the outputs, never a proof of who they belong to.
 */
data class Quote(
    val outputs: List<QuoteOutput>, val fee: Long, val change: QuoteOutput?, val dustToFee: Long = 0, val payMail: String? = null,
    /** Level 3: coins proven but left out of this payment, each with the reason, named so the review can say so. */
    val skipped: List<SkippedCoin> = emptyList(),
    /** Only with the minimum of sources at 1: no second source could be asked about the coins, so this spend needs its own tick. */
    val oneSourceOnly: Boolean = false,
    /** The user ticked "Checked by one source only" for this spend. Never set by the planner, never remembered. */
    val oneSourceTicked: Boolean = false,
    /** The payee is a PayMail host that offers only the basic destination: it is not told about this payment, so the review warns and needs its own tick. */
    val hostNotTold: Boolean = false,
    /** The user ticked "I understand" for a [hostNotTold] payment. Never set by the planner, never remembered. */
    val hostNotToldTicked: Boolean = false,
    /** The PayMail host is a private Tor address (onion): the review says so, since the link is the onion's own encrypted tunnel. */
    val hostOnion: Boolean = false,
    /** The PayMail host was found through the domain's DNS SRV record: the host it named, shown beside the address and its seal. */
    val hostDns: String? = null,
    /** Some coin of this payment is a held one: proven earlier, not re-checked since, and the check before spending could not run for it. The review says so and needs its own tick. */
    val heldCoins: Boolean = false,
    /** The user ticked "I understand" for a [heldCoins] payment. Never set by the planner, never remembered. */
    val heldTicked: Boolean = false,
) {
    /** The quote as the planner froze it: without the user's ticks. */
    fun untickedForm(): Quote = copy(oneSourceTicked = false, hostNotToldTicked = false, heldTicked = false)

    val total: Long get() = outputs.sumOf { it.sats } + fee

    /** The fee as a percentage of what is sent, when it is a tenth of it or more: the review warns. */
    val feeSharePercent: Long? get() = io.github.rexstarbsv.simplysats.core.FeePolicy.warnedSharePercent(fee, outputs.sumOf { it.sats })

    /** An output that is not an address needs its own, second confirm. */
    val hasScriptOutputs: Boolean get() = outputs.any { !it.isAddress }
}

enum class StartFailureCause { STORAGE_UNREADABLE, DATA_DAMAGED, DATA_NEWER, TOR_UNAVAILABLE }

sealed interface StartResult {
    data object FirstRun : StartResult
    data object Ready : StartResult
    data class Failed(val cause: StartFailureCause) : StartResult
}
