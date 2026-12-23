// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.Bip32
import io.github.rexstarbsv.simplysats.core.Bip38
import io.github.rexstarbsv.simplysats.core.Bip39List
import io.github.rexstarbsv.simplysats.core.FeePolicy
import io.github.rexstarbsv.simplysats.core.ImportKeys
import io.github.rexstarbsv.simplysats.core.Secp256k1
import io.github.rexstarbsv.simplysats.core.TxBuilder
import io.github.rexstarbsv.simplysats.core.Wif
import io.github.rexstarbsv.simplysats.core.WatchOnlyScan
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.model.Seal
import io.github.rexstarbsv.simplysats.core.sweep.ScanOutcome
import io.github.rexstarbsv.simplysats.core.sweep.SweepBuilder
import io.github.rexstarbsv.simplysats.core.sweep.SweepSender
import io.github.rexstarbsv.simplysats.core.sweep.SweepSession
import io.github.rexstarbsv.simplysats.core.sweep.SweepUnavailable
import java.math.BigInteger

enum class SweepPhase { INPUT, PASSPHRASE, DECRYPTING, LOOKING, REVIEW, SENDING, DONE, UNSEEN }

enum class SweepError {
    KEY_INVALID, OTHER_NETWORK, DAMAGED, WRONG_PASSPHRASE,
    NO_ROUTE, NO_HEADERS, CLOCK, CLOCK_SET, CHECKPOINT, INCOMPLETE, NOT_ENOUGH_SOURCES,
    NOTHING_FOUND, ONLY_REPORTED, TOO_SMALL, REJECTED, CHECK_FAILED, NO_RECEIVE,

    /** The receive address would be a destination of a sweep that has not confirmed: nothing is given out until it does. */
    RECEIVE_WAITING,
    SCAN_WAIT,
    SCAN_RETRY,

    /** The receive addresses moved between the review and the confirm: the review is made again. */
    ADDRESSES_CHANGED,

    /** This app is a copy or runs in an unusual place: no key is taken, nothing is looked up or swept. See [Services.copy]. */
    COPY_REFUSED,
}

/** Why a coin the sources list is not swept. */
enum class LeftWhy { UNCONFIRMED, UNPROVEN, IMMATURE, ONE_SAT, NOT_LISTED }

/** A coin listed and not swept. Never shows its amount or id in a log. */
data class LeftCoin(val sats: Long, val why: LeftWhy) {
    override fun toString(): String = "LeftCoin($why)"
}

internal fun errorOf(n: Notice): SweepError = when (n) {
    Notice.NO_ROUTE -> SweepError.NO_ROUTE
    Notice.NO_HEADERS -> SweepError.NO_HEADERS
    Notice.CLOCK_BEHIND, Notice.CLOCK_AHEAD -> SweepError.CLOCK
    Notice.CLOCK_FAR_BEHIND -> SweepError.CLOCK_SET
    Notice.CHECKPOINT_MISSING -> SweepError.CHECKPOINT
    Notice.NOT_ENOUGH_SOURCES -> SweepError.NOT_ENOUGH_SOURCES
    else -> SweepError.INCOMPLETE
}

internal fun leftOf(c: WatchOnlyScan.Coin): LeftCoin = LeftCoin(c.sats, when {
    c.state == WatchOnlyScan.State.UNCONFIRMED -> LeftWhy.UNCONFIRMED
    c.state == WatchOnlyScan.State.UNPROVEN -> LeftWhy.UNPROVEN
    c.state == WatchOnlyScan.State.IMMATURE -> LeftWhy.IMMATURE
    else -> LeftWhy.ONE_SAT
})

/** A coin that is proven here and worth sweeping (more than 1 satoshi). */
internal fun sweepable(c: WatchOnlyScan.Coin) = c.state == WatchOnlyScan.State.CONFIRMED && SweepBuilder.spendable(c.sats)

private fun be32(k: BigInteger): ByteArray {
    val b = k.toByteArray()
    val out = ByteArray(32)
    System.arraycopy(b, maxOf(0, b.size - 32), out, 32 - minOf(32, b.size), minOf(32, b.size))
    b.fill(0)
    return out
}

// ── Part A: a paper key ─────────────────────────────────────────────────────────────────────────

data class SweepState(
    val key: String = "",
    val passphrase: String = "",
    val phase: SweepPhase = SweepPhase.INPUT,
    val error: SweepError? = null,
    /** The paper key's address, or both addresses of an uncompressed key. */
    val paperAddresses: List<String> = emptyList(),
    val sourcesAsked: Int = 0,
    val sourcesAnswered: Int = 0,
    /** Everything the scan found proven at the key, whatever this round sweeps of it. */
    val provenSats: Long = 0,
    /** What this round sweeps: the coins of the transactions of the review. */
    val sweptSats: Long = 0,
    val feeSats: Long = 0,
    val outputSats: Long = 0,
    val inputCount: Int = 0,
    val left: List<LeftCoin> = emptyList(),
    val receiveAddress: String = "",
    val receiveSeal: Seal? = null,
    val txid: String? = null,
    /** The fee is a tenth of what is swept or more. */
    val feeWarningPercent: Long? = null,
    /** The choice on the review: Keep apart (the default) or One payment. */
    val mode: SweepBuilder.Mode = SweepBuilder.Mode.KEEP_APART,
    /** Each transaction of the chosen mode with its fee, amount and fresh address; the totals of both choices. */
    val review: SweepReview? = null,
    /** The transactions that went out so far. */
    val txids: List<String> = emptyList(),
    /** The transactions of the batch that are not out, each with why. */
    val unsent: List<Unsent> = emptyList(),
) {
    /** Coins this sweep leaves at the old addresses (too small for their own fee) and at how many. */
    val stillSats: Long get() = review?.remainingSats ?: 0
    val stillAddresses: Int get() = review?.remainingGroups ?: 0

    /** Anything is still at the paper key's addresses: the paper must be kept. */
    val anythingLeft: Boolean get() = stillSats > 0 || left.isNotEmpty()

    override fun toString(): String = "SweepState(phase=$phase, error=$error)"
}

/**
 * Sweep a paper key (WIF or BIP 38) into the wallet's current receive address. The key is held as bytes until the
 * sweep is done, or until the screen is left ([wipe]); it is never stored. The calls that wait on the network or on
 * scrypt block: the app runs them off the main thread.
 */
class SweepViewModel(private val s: Services) : Store<SweepState>(SweepState()), Wipeable, Busy {
    override val busy: Boolean get() = state.phase == SweepPhase.SENDING
    private var priv: ByteArray? = null
    private var session: SweepSession? = null
    private var sender: SweepSender? = null
    private var inputs: MutableList<SweepBuilder.Input>? = null
    private var built: Built? = null
    private val held = SendHold()
    private var claimed: Built? = null                                   // the batch claimed at the confirm, until the screen lets go of it
    private var lastRead: BatchRead? = null
    private val id: String get() = s.wallets.currentId()!!

    val canSweep: Boolean get() = state.phase == SweepPhase.REVIEW && s.canReach()

    /** Keep apart or One payment: builds the review again for the coins held. Nothing is looked up. */
    fun setMode(m: SweepBuilder.Mode): Unit = work {
        if (state.phase != SweepPhase.REVIEW || state.mode == m) return@work
        val sess = session ?: return@work
        val list = inputs ?: return@work
        showReview(sess, list, m)
    }

    /** Builds the review of [list] in [m] and puts it on the screen; false when it could not be built (the error is on the screen). */
    private fun showReview(sess: SweepSession, list: MutableList<SweepBuilder.Input>, m: SweepBuilder.Mode): Boolean {
        val b = when (val r = buildSweep(s, id, sess, list, m)) {
            Build.NoReceive -> { fail(SweepError.NO_RECEIVE); return false }
            Build.Waiting -> { fail(SweepError.RECEIVE_WAITING); return false }
            is Build.ScanWait -> { fail(if (r.running) SweepError.SCAN_WAIT else SweepError.SCAN_RETRY); return false }
            is Build.TooSmall -> {
                wipeKey()
                update { it.copy(phase = SweepPhase.INPUT, error = SweepError.TOO_SMALL, provenSats = r.totalSats, feeSats = r.feeSats) }
                return false
            }
            is Build.Ok -> r.built
        }
        if (!keep(b, { it.sender.wipe() }) { sender?.wipe(); sender = it.sender; built = it }) return false
        val rv = b.review
        update {
            it.copy(phase = SweepPhase.REVIEW, error = null, mode = rv.mode, review = rv, sweptSats = rv.totalInSats, feeSats = rv.totalFeeSats,
                outputSats = rv.totalOutSats, inputCount = rv.inputCount, receiveAddress = rv.lines.first().address, receiveSeal = rv.lines.first().seal,
                feeWarningPercent = feeWarning(rv.totalFeeSats, rv.totalInSats))
        }
        return true
    }

    /** For the tests: the held key bytes, to see that they are zeroed. */
    internal val keyBytes: ByteArray? get() = priv

    fun setKey(t: String) {
        release()
        update { if (s.copyGate.refuses) SweepState(error = SweepError.COPY_REFUSED) else SweepState(key = t.trim()) }
    }

    fun setPassphrase(t: String) { if (!copyRefused()) update { it.copy(passphrase = t, error = null) } }

    /** True, with the error set, when this app is flagged as a copy: no key is taken, nothing is looked up or swept. */
    private fun copyRefused(): Boolean {
        if (!s.copyGate.refuses) return false
        release()
        update { SweepState(error = SweepError.COPY_REFUSED) }
        return true
    }

    /** Decodes (asking for the passphrase of a BIP 38 key), looks the address or addresses up, proves the coins and prepares the review. */
    fun lookup() = work { lookupNow() }

    /** Holds [value] in a field only while no wipe has come since this work began; otherwise [drop] lets it go at once. */
    private fun <T> keep(value: T, drop: (T) -> Unit, put: (T) -> Unit): Boolean = synchronized(held) {
        if (stale) { drop(value); false } else { put(value); true }
    }

    private fun lookupNow() {
        if (copyRefused() || state.phase in setOf(SweepPhase.DECRYPTING, SweepPhase.LOOKING, SweepPhase.SENDING)) return
        val askingForPassphrase = state.key.trim().startsWith("6P") && state.passphrase.isEmpty()
        if (!askingForPassphrase && !s.net.ensure(::lookup)) return
        release()
        val st = state
        val text = st.key.trim()
        val net = s.sweepNet
        val decoded: Wif.Key = try {
            if (text.startsWith("6P")) {
                if (st.passphrase.isEmpty()) return update { it.copy(phase = SweepPhase.PASSPHRASE, error = null) }
                update { it.copy(phase = SweepPhase.DECRYPTING, error = null) }
                try {
                    Bip38.decrypt(text, st.passphrase, net.chain.addressVersion)
                } finally {
                    update { it.copy(passphrase = "") }
                }
            } else {
                Wif.decode(text, net.chain)
            }
        } catch (e: Bip38.WrongPassphrase) {
            return update { it.copy(phase = SweepPhase.PASSPHRASE, error = SweepError.WRONG_PASSPHRASE) }
        } catch (e: Bip38.Damaged) {
            return update { it.copy(phase = SweepPhase.INPUT, error = SweepError.DAMAGED) }
        } catch (e: Wif.Refused) {
            return update { it.copy(phase = SweepPhase.INPUT, error = if (e.why == Wif.Why.OTHER_NETWORK) SweepError.OTHER_NETWORK else SweepError.KEY_INVALID) }
        }
        val pubs = decoded.sweepPubKeys()
        val bytes = be32(decoded.privateKey)
        if (!keep(bytes, { it.fill(0) }) { priv = it }) return
        val version = net.chain.addressVersion
        update { it.copy(phase = SweepPhase.LOOKING, error = null, paperAddresses = pubs.map { p -> Address.p2pkh(p, version) }) }

        val opened = try { net.open() } catch (e: SweepUnavailable) { return fail(errorOf(e.notice)) }
        if (!keep(opened, { it.close() }) { session = it }) return
        val outcome = opened.scanKeys(pubs)
        if (stale) return
        if (outcome is ScanOutcome.Unavailable) return fail(errorOf(outcome.notice))
        outcome as ScanOutcome.Done
        val proven = outcome.coins.filter(::sweepable)
        val left = outcome.coins.filterNot(::sweepable).map(::leftOf) + listOfNotNull(outcome.notListedSats.takeIf { it > 0 }?.let { LeftCoin(it, LeftWhy.NOT_LISTED) })
        update { it.copy(sourcesAsked = outcome.asked, sourcesAnswered = outcome.answered, left = left, provenSats = proven.sumOf { c -> c.sats }) }
        if (proven.isEmpty()) return fail(if (outcome.coins.isEmpty()) SweepError.NOTHING_FOUND else SweepError.ONLY_REPORTED)

        val list = proven.map { c ->
            val pub = pubs[c.index.toInt()]
            SweepBuilder.Input(TxBuilder.Utxo(c.txid, c.vout.toLong(), c.sats, TxBuilder.p2pkhScript(pub)),
                SweepBuilder.SigningKey(BigInteger(1, bytes), pub))
        }.toMutableList()
        if (!keep(list, { it.clear() }) { inputs = it }) return
        showReview(opened, list, SweepBuilder.Mode.KEEP_APART)
    }

    private fun fail(e: SweepError) {
        update { it.copy(phase = SweepPhase.INPUT, error = e) }
        wipeKey()
    }

    /**
     * Claims the fresh receive addresses of a Keep apart batch in one step, signs each transaction, runs the final check on
     * the signed bytes and sends each on its own. A lost answer is [SweepPhase.UNSEEN]: the key stays for [retry]. When some
     * went and others did not, the screen says which, and [retry] sends only the rest.
     */
    fun confirm(): Unit = work {
        val snd = sender ?: return@work
        val b = built ?: return@work
        if (copyRefused() || !canSweep || !s.net.ensure(::confirm)) return@work
        if (!updateIf({ it.phase == SweepPhase.REVIEW }) { it.copy(phase = SweepPhase.SENDING, error = null) }) return@work
        val wid = id
        if (wid != b.walletId || (b.batch != null && !s.addresses.reserveReceive(wid, b.batch))) {
            update { it.copy(phase = SweepPhase.REVIEW) }
            val list = inputs; val sess = session
            if (list != null && sess != null && showReview(sess, list, state.mode)) update { it.copy(error = SweepError.ADDRESSES_CHANGED) }
            return@work
        }
        claimed = b
        held.during { snd.sendAll() }.let { finish(it, b) }
    }

    fun retry(): Unit = work {
        val snd = sender ?: return@work
        val b = built ?: return@work
        if (state.phase != SweepPhase.UNSEEN || copyRefused() || !s.net.ensure(::retry)) return@work
        if (!updateIf({ it.phase == SweepPhase.UNSEEN }) { it.copy(phase = SweepPhase.SENDING, error = null) }) return@work
        held.during { snd.retryAll() }.let { finish(it, b) }
    }

    private fun finish(results: List<SweepSender.Result>, b: Built) {
        val wid = b.walletId
        val r = BatchRead(results, b.sender)
        val before = state.txid != null
        if (b.batch != null) {
            lastRead = r
            s.addresses.batchSent(wid, b.batch, r.out(b.sender), r.notOut(all = !r.anyOut && !before))
        }
        s.noteSentTxs(results, b.batch != null, NoteKind.PAPER)
        if (!r.anyOut && !before && b.batch != null) { s.addresses.releaseReceive(wid, b.batch); claimed = null }
        if (stale) return afterWipe(r.anyOut, s, wid)
        val first = r.sent.firstOrNull() ?: r.notSeen.firstOrNull() ?: state.txid
        when {
            r.allSent -> {
                update { it.copy(phase = SweepPhase.DONE, txid = first, txids = r.sent, unsent = emptyList(), error = null, key = "", passphrase = "") }
                release()
            }
            r.anyOut || before -> update { it.copy(phase = SweepPhase.UNSEEN, txid = first, txids = r.sent, unsent = r.unsent, error = r.error) }
            else -> update { it.copy(phase = SweepPhase.REVIEW, unsent = r.unsent, error = r.error) }
        }
        if (r.anyOut) try { s.ledger.refresh(wid) } catch (e: Exception) { }
    }

    private fun wipeKey() {
        priv?.fill(0)
        priv = null
        sender?.wipe()
        sender = null
        built = null
        inputs?.clear()
        inputs = null
    }

    private fun release() {
        wipeKey()
        session?.close()
        session = null
    }

    /**
     * A key being signed with is not zeroed under the signer: a send already running lets go of ITS key, sender and session when
     * it returns. The fields are emptied here, so a lookup started on the reused view model never meets the old send's release.
     */
    override fun wipe() {
        val p: ByteArray?; val snd: SweepSender?; val sess: SweepSession?; val list: MutableList<SweepBuilder.Input>?
        if (state.phase != SweepPhase.SENDING) abandonBatch(s, claimed, lastRead)
        claimed = null; lastRead = null
        synchronized(held) {
            markWiped()
            p = priv; snd = sender; sess = session; list = inputs
            priv = null; sender = null; session = null; inputs = null; built = null
        }
        held.wipe { p?.fill(0); snd?.wipe(); sess?.close(); list?.clear() }
        reset(SweepState())
    }
}

// ── Part B: an old SimplyCash wallet ────────────────────────────────────────────────────────────

enum class ImportPhase { INPUT, CONFIRM, SCANNING, RESULT, SENDING, DONE, UNSEEN }

/** What one set of keys held: proven coins to sweep and coins left behind. */
data class BranchResult(
    val path: ImportKeys.PathKind,
    val standard: Boolean,
    val trimmedPassphrase: Boolean,
    val foundSats: Long,
    val leftSats: Long,
    val leftCoins: Int,
    /** False when the sources could not be read for this set. */
    val read: Boolean,
    /** The word list of the reading, set when the input reads more than one way; null otherwise. */
    val list: Bip39List? = null,
    /** The path the account was read at, for words read under BIP 39; null for the other kinds. */
    val pathText: String? = null,
) {
    override fun toString(): String = "BranchResult($path, standard=$standard, read=$read)"
}

/** What one reading of an ambiguous phrase holds, proven. */
data class ReadingFound(val group: ImportKeys.Group, val sats: Long) {
    override fun toString(): String = "ReadingFound($group)"
}

data class ImportState(
    val box: String = "",
    val pathField: String = "",
    val passphraseField: String = "",
    val phase: ImportPhase = ImportPhase.INPUT,
    val refused: ImportKeys.Why? = null,
    val error: SweepError? = null,
    /** Shown before sweeping: "The words were read as: ...". Empty for an account key. */
    val readAs: String = "",
    val completed: Boolean = false,
    /** The word list the words were read under, and the other readings of the same input under other lists. */
    val list: Bip39List = Bip39List.ENGLISH,
    val alsoReadAs: List<ImportKeys.Reading> = emptyList(),
    val isKey: Boolean = false,
    /** The ways the input reads: BIP 39 words, Electrum or ElectrumSV words, old Electrum words. More than one is an ambiguous phrase, scanned every way. */
    val readings: Set<ImportKeys.Group> = emptySet(),
    /** After a scan that found proven coins under more than one reading: what each holds, for the user to pick one. Empty otherwise. */
    val choices: List<ReadingFound> = emptyList(),
    /** The reading the review is made for; null while a choice is waiting. */
    val picked: ImportKeys.Group? = null,
    val path: String = "",
    val hasPassphrase: Boolean = false,
    val alsoTrimmed: Boolean = false,
    val depthWarning: Boolean = false,
    val pathMWarning: Boolean = false,
    val acknowledged: Boolean = false,
    val gap: Int = ImportViewModel.GAPS[0],
    /** A path was typed: only it is scanned. Otherwise the three common paths are. */
    val pathTyped: Boolean = false,
    val canScanDeeper: Boolean = true,
    val branches: List<BranchResult> = emptyList(),
    val incomplete: Boolean = false,
    /** An old Electrum wallet has more than [ImportViewModel.MAX_FIXED] addresses to check on a chain: only the first were. Scan deeper cannot go further. */
    val capped: Boolean = false,
    /** Everything the scan found proven, whatever this round sweeps of it. */
    val provenSats: Long = 0,
    /** What this round sweeps: the coins of the transactions of the review. */
    val sweptSats: Long = 0,
    val feeSats: Long = 0,
    val outputSats: Long = 0,
    val inputCount: Int = 0,
    val receiveAddress: String = "",
    val receiveSeal: Seal? = null,
    val txid: String? = null,
    /** The choice on the review: Keep apart (the default) or One payment. */
    val mode: SweepBuilder.Mode = SweepBuilder.Mode.KEEP_APART,
    /** Each transaction of the chosen mode with its fee, amount and fresh address; the totals of both choices. */
    val review: SweepReview? = null,
    /** The transactions that went out so far. */
    val txids: List<String> = emptyList(),
    /** The transactions of the batch that are not out, each with why. */
    val unsent: List<Unsent> = emptyList(),
) {
    /** What the branches left at the old addresses of the reading that is swept (not proven here, too new, or 1 satoshi or less). */
    val branchLeftSats: Long get() = branches.sumOf { it.leftSats }

    /** Coins found under the readings of the words that were NOT picked: they stay where they are until the import is run again for them. */
    val otherReadingSats: Long get() = picked?.let { p -> choices.filter { it.group != p }.sumOf { it.sats } } ?: 0

    /** Everything this import leaves under the old words. */
    val leftSats: Long get() = branchLeftSats + otherReadingSats

    /** Coins this sweep leaves at the old addresses (too small for their own fee) and at how many. */
    val stillSats: Long get() = review?.remainingSats ?: 0
    val stillAddresses: Int get() = review?.remainingGroups ?: 0

    /** Anything is still under the old words: they must be kept. */
    val anythingLeft: Boolean get() = stillSats > 0 || leftSats > 0

    /** After a sweep that moved every coin: the old words are not the new wallet's words, and when they can be retired. Never while anything is left or the scan did not finish. */
    val showNextStep: Boolean get() = phase == ImportPhase.DONE && outputSats > 0 && !anythingLeft && !incomplete && !capped

    /** The fee is a tenth of what is swept or more. */
    val feeSharePercent: Long? get() = FeePolicy.warnedSharePercent(feeSats, sweptSats)
    override fun toString(): String = "ImportState(phase=$phase, error=$error)"
}

/**
 * Sweep what a SimplyCash wallet's words (or its account key) hold into the current wallet: BSV only, both
 * derivations, gap 30 with "scan deeper", proven coins only, outputs of 1 satoshi or less never spent.
 */
class ImportViewModel(private val s: Services) : Store<ImportState>(ImportState()), Wipeable, Busy {
    override val busy: Boolean get() = state.phase == ImportPhase.SENDING
    private var recovery: ImportKeys.Recovery? = null
    private var branches: List<ImportKeys.Branch> = emptyList()
    private var session: SweepSession? = null
    private var sender: SweepSender? = null
    private var inputs: MutableList<SweepBuilder.Input>? = null
    private var groupInputs: Map<ImportKeys.Group, MutableList<SweepBuilder.Input>> = emptyMap()   // the coins of each reading; [inputs] is the picked one
    private var built: Built? = null
    private var level = 0
    private val depths = HashMap<String, Pair<Long, Long>>()               // key set -> the depth its last scan reached, carried to the next try
    private val id: String get() = s.wallets.currentId()!!
    private val held = SendHold()
    private var claimed: Built? = null                                   // the batch claimed at the confirm, until the screen lets go of it
    private var lastRead: BatchRead? = null

    private fun <T> keep(value: T, drop: (T) -> Unit, put: (T) -> Unit): Boolean = synchronized(held) {
        if (stale) { drop(value); false } else { put(value); true }
    }

    /** For the tests: whether the keys of the coins found are still held. */
    internal val keysHeld: Boolean get() = sender != null

    val canSweep: Boolean get() = state.phase == ImportPhase.RESULT && sender != null && s.canReach()

    fun setBox(t: String) { if (!copyRefused()) update { it.copy(box = t, refused = null, phase = ImportPhase.INPUT) } }
    fun setPath(t: String) { if (!copyRefused()) update { it.copy(pathField = t, refused = null, phase = ImportPhase.INPUT) } }
    fun setPassphrase(t: String) { if (!copyRefused()) update { it.copy(passphraseField = t, refused = null, phase = ImportPhase.INPUT) } }

    /** True, with the error set, when this app is flagged as a copy: no words or keys are taken, nothing is scanned or swept. */
    private fun copyRefused(): Boolean {
        if (!s.copyGate.refuses) return false
        release()
        update { ImportState(error = SweepError.COPY_REFUSED) }
        return true
    }

    /** Reads the input and shows what it was read as; nothing is looked up yet. */
    fun read() = work { readNow() }

    private fun readNow() {
        if (copyRefused()) return
        val st = state
        release()
        val rec = try {
            ImportKeys.parse(st.box, st.pathField, st.passphraseField)
        } catch (e: ImportKeys.Refused) {
            return update { it.copy(refused = e.why, phase = ImportPhase.INPUT) }
        }
        if (!keep(rec, {}) { recovery = it }) return
        level = 0
        update {
            when (rec) {
                is ImportKeys.Recovery.Words -> it.copy(
                    phase = ImportPhase.CONFIRM, refused = null, error = null, readAs = rec.words, completed = rec.completed, list = rec.list, alsoReadAs = rec.alsoReadAs, isKey = false,
                    readings = readingsOf(rec.electrum, bip39 = true), choices = emptyList(), picked = null,
                    path = rec.path, pathTyped = rec.pathTyped, hasPassphrase = rec.passphrase.isNotEmpty(), alsoTrimmed = rec.trimmedPassphrase != null,
                    depthWarning = false, pathMWarning = ImportKeys.pathSteps(rec.path).isEmpty(), acknowledged = false,
                    gap = GAPS[0], canScanDeeper = true, branches = emptyList(), incomplete = false)
                is ImportKeys.Recovery.Electrum -> it.copy(
                    phase = ImportPhase.CONFIRM, refused = null, error = null, readAs = rec.read.text, completed = false, list = Bip39List.ENGLISH, alsoReadAs = emptyList(), isKey = false,
                    readings = readingsOf(rec.read, bip39 = false), choices = emptyList(), picked = null,
                    path = "", hasPassphrase = rec.passphrase.isNotEmpty(), alsoTrimmed = false,
                    depthWarning = false, pathMWarning = false, acknowledged = false,
                    gap = GAPS[0], canScanDeeper = true, branches = emptyList(), incomplete = false)
                is ImportKeys.Recovery.AccountKey -> it.copy(
                    phase = ImportPhase.CONFIRM, refused = null, error = null, readAs = "", completed = false, list = Bip39List.ENGLISH, alsoReadAs = emptyList(), isKey = true,
                    readings = emptySet(), choices = emptyList(), picked = null,
                    path = "", hasPassphrase = false, alsoTrimmed = false, depthWarning = rec.node.depth != 3, pathMWarning = false,
                    acknowledged = false, gap = GAPS[0], canScanDeeper = true, branches = emptyList(), incomplete = false)
            }
        }
    }

    private fun readingsOf(e: ImportKeys.ElectrumRead?, bip39: Boolean): Set<ImportKeys.Group> = buildSet {
        if (bip39) add(ImportKeys.Group.BIP39)
        if (e?.standard != null) add(ImportKeys.Group.ELECTRUM)
        if (e?.oldHex != null) add(ImportKeys.Group.ELECTRUM_OLD)
    }

    /** A warning shown before the scan (an account key not at depth 3, the path `m`) has been read and accepted. */
    fun acknowledge() = update { it.copy(acknowledged = true) }

    val canScan: Boolean get() = state.phase == ImportPhase.CONFIRM && (!(state.depthWarning || state.pathMWarning) || state.acknowledged)

    fun scan(): Unit = work {
        if (copyRefused() || !canScan || !s.net.ensure(::scan)) return@work
        level = 0
        depths.clear()
        runScan()
    }

    /** A larger gap, from the depth each key set already reached; at the largest gap, on from where an unfinished scan stopped. */
    fun scanDeeper(): Unit = work {
        if (copyRefused() || state.phase != ImportPhase.RESULT || !state.canScanDeeper || !s.net.ensure(::scanDeeper)) return@work
        level = minOf(level + 1, GAPS.size - 1)
        runScan()
    }

    private fun runScan() {
        val rec = recovery ?: return
        releaseSweep()
        val gap = GAPS[level]
        update { it.copy(phase = ImportPhase.SCANNING, error = null, gap = gap, canScanDeeper = level < GAPS.size - 1, branches = emptyList(), incomplete = false, capped = false) }
        val net = s.sweepNet
        val opened = try { net.open() } catch (e: SweepUnavailable) { return back(errorOf(e.notice)) }
        if (!keep(opened, { it.close() }) { session = it }) return
        if (branches.isEmpty() && !keep(ImportKeys.branches(rec), {}) { branches = it }) return
        val results = ArrayList<BranchResult>()
        class Found(val coin: WatchOnlyScan.Coin, val key: SweepBuilder.SigningKey, val group: ImportKeys.Group)
        val proven = ArrayList<Found>()
        var firstError: SweepError? = null
        val seen = HashSet<String>()
        var noRoute = false
        var capped = false
        for (b in branches) {
            if (stale) return
            if (noRoute) break
            val handle = b.path == ImportKeys.PathKind.HANDLE
            val old = b.oldWallet
            class Unit(val outcome: ScanOutcome, val keyOf: (WatchOnlyScan.Coin) -> SweepBuilder.SigningKey)
            val units = ArrayList<Unit>()
            if (old != null) {
                // An old Electrum wallet has no account node: each chain is listed (up to MAX_FIXED keys) and asked for as fixed keys,
                // with the window moved out to [gap] past the last used index, as the account scan does.
                val before = depths[b.label] ?: (-1L to -1L)
                var usedBoth = before
                for (chain in 0..1) {
                    val keys = ArrayList<Pair<BigInteger, ByteArray>>()
                    var used = if (chain == 0) before.first else before.second
                    var window = minOf(MAX_FIXED, maxOf(gap, (used + gap + 1).toInt()))
                    var outcome: ScanOutcome
                    while (true) {
                        if (stale) return
                        while (keys.size < window) keys += old.privateKey(chain, keys.size) to old.publicKey(chain, keys.size)
                        outcome = opened.scanKeys(keys.take(window).map { it.second })
                        val coins = when (val o = outcome) { is ScanOutcome.Done -> o.coins; is ScanOutcome.Unavailable -> o.coins }
                        val known = when (val o = outcome) { is ScanOutcome.Done -> o.known.first; is ScanOutcome.Unavailable -> o.known.first }
                        used = maxOf(used, known, coins.maxOfOrNull { it.index } ?: -1L)
                        val need = minOf(MAX_FIXED, (used + gap + 1).toInt())
                        if (outcome is ScanOutcome.Unavailable) break
                        if ((used + gap + 1) > MAX_FIXED && window >= MAX_FIXED) capped = true
                        if (need <= window) break
                        window = need
                    }
                    usedBoth = if (chain == 0) used to usedBoth.second else usedBoth.first to used
                    units += Unit(outcome) { c -> keys[c.index.toInt()].let { (k, pub) -> SweepBuilder.SigningKey(k, pub) } }
                    if (outcome is ScanOutcome.Unavailable && outcome.notice == Notice.NO_ROUTE) break
                }
                carry(b.label, usedBoth)
            } else if (handle) {
                units += Unit(opened.scanKeys(listOf(b.node.pubKey))) { SweepBuilder.SigningKey(requireNotNull(b.node.privKey), b.node.pubKey) }
            } else {
                val outcome = opened.scanAccount(b.node.xpub(), gap, depths[b.label] ?: (-1L to -1L))
                when (outcome) {
                    is ScanOutcome.Done -> carry(b.label, outcome.known)
                    is ScanOutcome.Unavailable -> carry(b.label, outcome.known)
                }
                units += Unit(outcome) { c -> b.node.child(c.chain).child(c.index).let { SweepBuilder.SigningKey(requireNotNull(it.privKey), it.pubKey) } }
            }
            if (stale) return
            var found = 0L; var left = 0L; var leftN = 0; var read = true
            for (u in units) {
                val outcome = u.outcome
                if (outcome is ScanOutcome.Unavailable) {
                    // What a scan that stopped short did prove stays: the proven coins it found.
                    read = false
                    firstError = firstError ?: errorOf(outcome.notice)
                    for (c in outcome.coins) if (sweepable(c) && seen.add("${c.txid}:${c.vout}")) { found += c.sats; proven += Found(c, u.keyOf(c), b.group) }
                    if (outcome.notice == Notice.NO_ROUTE) noRoute = true
                } else {
                    outcome as ScanOutcome.Done
                    left += outcome.notListedSats; leftN += outcome.notListedCount
                    for (c in outcome.coins) {
                        if (sweepable(c) && seen.add("${c.txid}:${c.vout}")) {
                            found += c.sats
                            proven += Found(c, u.keyOf(c), b.group)
                        } else if (!sweepable(c)) {
                            left += c.sats; leftN++
                        }
                    }
                }
            }
            results += BranchResult(b.path, b.standard, b.trimmedPassphrase, found, if (read) left else 0, if (read) leftN else 0, read, b.list, b.pathText)
        }
        if (stale) return
        val unfinished = results.any { r -> !r.read }
        val byGroup = proven.groupBy { it.group }
        val lists: Map<ImportKeys.Group, MutableList<SweepBuilder.Input>> = byGroup.mapValues { (_, found) ->
            found.map { f ->
                SweepBuilder.Input(TxBuilder.Utxo(f.coin.txid, f.coin.vout.toLong(), f.coin.sats, TxBuilder.p2pkhScript(f.key.publicKey)), f.key)
            }.toMutableList()
        }
        // One reading holds coins: it is swept. More than one: each is shown with what it holds and the user picks.
        val only = byGroup.keys.singleOrNull()
        val choices = if (byGroup.size > 1) byGroup.map { (g, f) -> ReadingFound(g, f.sumOf { it.coin.sats }) } else emptyList()
        update { it.copy(phase = ImportPhase.RESULT, branches = results, incomplete = unfinished, capped = capped, error = firstError, canScanDeeper = (level < GAPS.size - 1 && !(capped && gap >= MAX_FIXED)) || unfinished,
            provenSats = if (only != null) byGroup.getValue(only).sumOf { f -> f.coin.sats } else proven.sumOf { f -> f.coin.sats },
            sweptSats = 0, feeSats = 0, outputSats = 0, inputCount = 0, review = null, unsent = emptyList(), choices = choices, picked = only) }
        if (proven.isEmpty()) return
        if (!keep(lists, { m -> m.values.forEach { l -> l.clear() } }) { groupInputs = it; inputs = if (only != null) it.getValue(only) else null }) return
        if (only != null) showReview(opened, groupInputs.getValue(only), SweepBuilder.Mode.KEEP_APART)
    }

    /** An ambiguous phrase held coins under more than one reading: the review is made for the one the user picked. */
    fun pick(g: ImportKeys.Group): Unit = work {
        if (state.phase != ImportPhase.RESULT || state.choices.none { it.group == g }) return@work
        val sess = session ?: return@work
        val list = groupInputs[g] ?: return@work
        inputs = list
        update { it.copy(picked = g, provenSats = it.choices.first { c -> c.group == g }.sats, error = null) }
        showReview(sess, list, SweepBuilder.Mode.KEEP_APART)
    }

    /** Keep apart or One payment: builds the review again for the coins held. Nothing is scanned. */
    fun setMode(m: SweepBuilder.Mode): Unit = work {
        if (state.phase != ImportPhase.RESULT || state.mode == m) return@work
        val sess = session ?: return@work
        val list = inputs ?: return@work
        showReview(sess, list, m)
    }

    /** Builds the review of [list] in [m] and puts it on the screen; false when it could not be built (the error is on the screen). */
    private fun showReview(sess: SweepSession, list: MutableList<SweepBuilder.Input>, m: SweepBuilder.Mode): Boolean {
        val b = when (val r = buildSweep(s, id, sess, list, m)) {
            Build.NoReceive -> { update { it.copy(error = SweepError.NO_RECEIVE) }; return false }
            Build.Waiting -> { update { it.copy(error = SweepError.RECEIVE_WAITING) }; return false }
            is Build.ScanWait -> { update { it.copy(error = if (r.running) SweepError.SCAN_WAIT else SweepError.SCAN_RETRY) }; return false }
            is Build.TooSmall -> { update { it.copy(error = SweepError.TOO_SMALL, provenSats = r.totalSats, feeSats = r.feeSats) }; return false }
            is Build.Ok -> r.built
        }
        if (!keep(b, { it.sender.wipe() }) { sender?.wipe(); sender = it.sender; built = it }) return false
        val rv = b.review
        update {
            it.copy(error = null, mode = rv.mode, review = rv, sweptSats = rv.totalInSats, feeSats = rv.totalFeeSats, outputSats = rv.totalOutSats,
                inputCount = rv.inputCount, receiveAddress = rv.lines.first().address, receiveSeal = rv.lines.first().seal)
        }
        return true
    }

    private fun carry(label: String, known: Pair<Long, Long>) {
        val before = depths[label] ?: (-1L to -1L)
        depths[label] = maxOf(before.first, known.first) to maxOf(before.second, known.second)
    }

    private fun back(e: SweepError) = update { it.copy(phase = ImportPhase.CONFIRM, error = e) }

    /** Claims the fresh receive addresses of a Keep apart batch in one step, then signs and sends each transaction on its own. */
    fun confirm(): Unit = work {
        val snd = sender ?: return@work
        val b = built ?: return@work
        if (copyRefused() || !canSweep || !s.net.ensure(::confirm)) return@work
        if (!updateIf({ it.phase == ImportPhase.RESULT }) { it.copy(phase = ImportPhase.SENDING, error = null) }) return@work
        val wid = id
        if (wid != b.walletId || (b.batch != null && !s.addresses.reserveReceive(wid, b.batch))) {
            update { it.copy(phase = ImportPhase.RESULT) }
            val list = inputs; val sess = session
            if (list != null && sess != null && showReview(sess, list, state.mode)) update { it.copy(error = SweepError.ADDRESSES_CHANGED) }
            return@work
        }
        claimed = b
        held.during { snd.sendAll() }.let { finish(it, b) }
    }

    /** Sends only the transactions that did not go; those that went are never sent again. */
    fun retry(): Unit = work {
        val snd = sender ?: return@work
        val b = built ?: return@work
        if (state.phase != ImportPhase.UNSEEN || copyRefused() || !s.net.ensure(::retry)) return@work
        if (!updateIf({ it.phase == ImportPhase.UNSEEN }) { it.copy(phase = ImportPhase.SENDING, error = null) }) return@work
        held.during { snd.retryAll() }.let { finish(it, b) }
    }

    private fun finish(results: List<SweepSender.Result>, b: Built) {
        val wid = b.walletId
        val r = BatchRead(results, b.sender)
        val before = state.txid != null
        if (b.batch != null) {
            lastRead = r
            s.addresses.batchSent(wid, b.batch, r.out(b.sender), r.notOut(all = !r.anyOut && !before))
        }
        s.noteSentTxs(results, b.batch != null, when (state.picked) {
            ImportKeys.Group.ELECTRUM -> NoteKind.IMPORT_ELECTRUM
            ImportKeys.Group.ELECTRUM_OLD -> NoteKind.IMPORT_ELECTRUM_OLD
            else -> NoteKind.IMPORT
        })
        if (!r.anyOut && !before && b.batch != null) { s.addresses.releaseReceive(wid, b.batch); claimed = null }
        if (stale) return afterWipe(r.anyOut, s, wid)
        val first = r.sent.firstOrNull() ?: r.notSeen.firstOrNull() ?: state.txid
        when {
            r.allSent -> {
                update { it.copy(phase = ImportPhase.DONE, txid = first, txids = r.sent, unsent = emptyList(), error = null, box = "", pathField = "", passphraseField = "") }
                release()
            }
            r.anyOut || before -> update { it.copy(phase = ImportPhase.UNSEEN, txid = first, txids = r.sent, unsent = r.unsent, error = r.error) }
            else -> update { it.copy(phase = ImportPhase.RESULT, unsent = r.unsent, error = r.error) }
        }
        if (r.anyOut) try { s.ledger.refresh(wid) } catch (e: Exception) { }
    }

    private fun releaseSweep() {
        sender?.wipe()
        sender = null
        built = null
        inputs?.clear()
        inputs = null
        groupInputs.values.forEach { it.clear() }
        groupInputs = emptyMap()
        session?.close()
        session = null
    }

    private fun release() {
        releaseSweep()
        recovery = null
        branches = emptyList()
        depths.clear()
    }

    override fun wipe() {
        val snd: SweepSender?; val sess: SweepSession?; val list: MutableList<SweepBuilder.Input>?; val groups: Map<ImportKeys.Group, MutableList<SweepBuilder.Input>>
        if (state.phase != ImportPhase.SENDING) abandonBatch(s, claimed, lastRead)
        claimed = null; lastRead = null
        synchronized(held) {
            markWiped()
            snd = sender; sess = session; list = inputs
            sender = null; session = null; inputs = null; built = null; recovery = null; branches = emptyList(); depths.clear()
            groups = groupInputs; groupInputs = emptyMap()
        }
        held.wipe { snd?.wipe(); sess?.close(); list?.clear(); groups.values.forEach { it.clear() } }
        reset(ImportState())
    }

    companion object {
        /** The gap of each scan: 30, then deeper. The scan holds at most 100. */
        val GAPS = listOf(30, 60, 100)

        /** The most keys one lookup of fixed keys holds (an old Electrum wallet's receive or change chain). */
        const val MAX_FIXED = 100
    }
}

/**
 * The keys of a sweep are signed with on a worker thread. A wipe from the main thread must not zero them under the signer, so
 * while a send runs the wipe hands over what it detached, and the send lets exactly that go when it returns.
 */
internal class SendHold {
    private var sending = false
    private var pending: (() -> Unit)? = null

    /** Runs [send] and returns its result. A wipe that came while it ran lets what it detached go here, once it has returned. */
    fun <R> during(send: () -> R): R {
        synchronized(this) { sending = true }
        val r = try { send() } finally {
            synchronized(this) {
                sending = false
                pending?.let { pending = null; it() }
            }
        }
        return r
    }

    fun wipe(release: () -> Unit) = synchronized(this) {
        if (sending) {
            val prev = pending
            pending = { prev?.invoke(); release() }
        } else release()
    }
}

/**
 * The screen lets go of a batch it claimed: a transaction of it that is not out and can no longer be sent (its signed bytes go with the
 * wipe) frees its address, which is no longer on its way. One that went out, or may have, stays held until a proof settles it.
 */
internal fun abandonBatch(s: Services, b: Built?, last: BatchRead?) {
    val batch = b?.batch ?: return
    if (last == null) return
    val notOut = batch.entries.indices.filter { i -> last.results.getOrNull(i).let { it !is SweepSender.Result.Sent && it !is SweepSender.Result.NotSeen } && b.sender.handedTxid(i) == null }
    if (notOut.isNotEmpty()) try { s.addresses.batchSent(b.walletId, batch, emptyList(), notOut) } catch (e: Exception) { }
}

/**
 * A send that returned after a wipe writes nothing to the wiped screen. A sweep that was broadcast went to the user's own
 * receive address, so the ledger is still refreshed for the wallet it was made for and the coins show up where they landed.
 */
private fun afterWipe(anyOut: Boolean, s: Services, wid: String) {
    if (anyOut) try { s.ledger.refresh(wid) } catch (e: Exception) { }
}

/**
 * Labels every transaction that went out in History, as soon as the send ends, so a partial batch is labelled too. A transaction whose
 * answer was lost is not labelled: it may never exist. Send again labels it when it is found to be out.
 */
internal fun Services.noteSentTxs(results: List<SweepSender.Result>, apart: Boolean, kind: NoteKind) {
    results.forEachIndexed { i, r ->
        val id = (r as? SweepSender.Result.Sent)?.txid ?: return@forEachIndexed
        try { autoNote(id, kind, if (apart && results.size > 1) i + 1 else 0, results.size) } catch (e: Exception) { }
    }
}
