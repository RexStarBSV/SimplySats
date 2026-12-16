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
    val provenSats: Long = 0,
    val feeSats: Long = 0,
    val outputSats: Long = 0,
    val inputCount: Int = 0,
    val left: List<LeftCoin> = emptyList(),
    val receiveAddress: String = "",
    val receiveSeal: Seal? = null,
    val txid: String? = null,
    /** The fee is a tenth of what is swept or more. */
    val feeWarningPercent: Long? = null,
) {
    override fun toString(): String = "SweepState(phase=$phase, error=$error)"
}

/**
 * Sweep a paper key (WIF or BIP 38) into the wallet's current receive address. The key is held as bytes until the
 * sweep is done, or until the screen is left ([wipe]); it is never stored. The calls that wait on the network or on
 * scrypt block: the app runs them off the main thread.
 */
class SweepViewModel(private val s: Services) : Store<SweepState>(SweepState()), Wipeable {
    private var priv: ByteArray? = null
    private var session: SweepSession? = null
    private var sender: SweepSender? = null
    private val held = SendHold()
    private val id: String get() = s.wallets.currentId()!!

    val canSweep: Boolean get() = state.phase == SweepPhase.REVIEW && s.canReach()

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
        update { it.copy(sourcesAsked = outcome.asked, sourcesAnswered = outcome.answered, left = left) }
        if (proven.isEmpty()) return fail(if (outcome.coins.isEmpty()) SweepError.NOTHING_FOUND else SweepError.ONLY_REPORTED)

        val entry = s.addresses.receiveAddress(id) ?: return fail(SweepError.NO_RECEIVE)
        val dest = Address.scriptForP2pkhAddress(entry.address, version) ?: return fail(SweepError.NO_RECEIVE)
        val inputs = proven.map { c ->
            val pub = pubs[c.index.toInt()]
            SweepBuilder.Input(TxBuilder.Utxo(c.txid, c.vout.toLong(), c.sats, TxBuilder.p2pkhScript(pub)),
                SweepBuilder.SigningKey(BigInteger(1, bytes), pub))
        }
        val prepared = try {
            SweepSender(opened, inputs, dest)
        } catch (e: SweepBuilder.TooSmall) {
            wipeKey()
            return update { it.copy(phase = SweepPhase.INPUT, error = SweepError.TOO_SMALL, provenSats = e.totalSats, feeSats = e.feeSats) }
        }
        if (!keep(prepared, { it.wipe() }) { sender = it }) return
        val e = prepared.estimate
        update {
            it.copy(phase = SweepPhase.REVIEW, error = null, provenSats = e.totalSats, feeSats = e.feeSats, outputSats = e.outputSats,
                inputCount = e.inputCount, receiveAddress = entry.address, receiveSeal = entry.seal,
                feeWarningPercent = (FeePolicy.shareWarning(e.feeSats, e.totalSats) as? FeePolicy.ShareWarning.Percent)?.percent)
        }
    }

    private fun fail(e: SweepError) {
        update { it.copy(phase = SweepPhase.INPUT, error = e) }
        wipeKey()
    }

    /** Signs, runs the final check on the signed bytes and sends. A lost answer is [SweepPhase.UNSEEN]: the key stays for [retry]. */
    fun confirm(): Unit = work {
        val snd = sender ?: return@work
        if (copyRefused() || !canSweep || !s.net.ensure(::confirm)) return@work
        update { it.copy(phase = SweepPhase.SENDING, error = null) }
        val wid = id
        held.during { snd.send() }.let { finish(it, wid) }
    }

    fun retry(): Unit = work {
        val snd = sender ?: return@work
        if (state.phase != SweepPhase.UNSEEN || copyRefused() || !s.net.ensure(::retry)) return@work
        update { it.copy(phase = SweepPhase.SENDING, error = null) }
        val wid = id
        held.during { snd.retry() }.let { finish(it, wid) }
    }

    private fun finish(r: SweepSender.Result, wid: String) {
        if (stale) return afterWipe(r, s, wid)
        when (r) {
            is SweepSender.Result.Sent -> {
                update { it.copy(phase = SweepPhase.DONE, txid = r.txid, key = "", passphrase = "") }
                release()
                try { s.ledger.refresh(wid) } catch (e: Exception) { }
            }
            is SweepSender.Result.NotSeen -> update { it.copy(phase = SweepPhase.UNSEEN, txid = r.txid) }
            SweepSender.Result.Rejected -> update { it.copy(phase = SweepPhase.REVIEW, error = SweepError.REJECTED) }
            SweepSender.Result.CheckFailed -> update { it.copy(phase = SweepPhase.REVIEW, error = SweepError.CHECK_FAILED) }
            SweepSender.Result.NoRoute -> update { it.copy(phase = if (state.txid != null) SweepPhase.UNSEEN else SweepPhase.REVIEW, error = SweepError.NO_ROUTE) }
        }
    }

    private fun wipeKey() {
        priv?.fill(0)
        priv = null
        sender?.wipe()
        sender = null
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
        val p: ByteArray?; val snd: SweepSender?; val sess: SweepSession?
        synchronized(held) {
            markWiped()
            p = priv; snd = sender; sess = session
            priv = null; sender = null; session = null
        }
        held.wipe { p?.fill(0); snd?.wipe(); sess?.close() }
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
) {
    override fun toString(): String = "BranchResult($path, standard=$standard, read=$read)"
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
    val path: String = "",
    val hasPassphrase: Boolean = false,
    val alsoTrimmed: Boolean = false,
    val depthWarning: Boolean = false,
    val pathMWarning: Boolean = false,
    val acknowledged: Boolean = false,
    val gap: Int = ImportViewModel.GAPS[0],
    val canScanDeeper: Boolean = true,
    val branches: List<BranchResult> = emptyList(),
    val incomplete: Boolean = false,
    val provenSats: Long = 0,
    val feeSats: Long = 0,
    val outputSats: Long = 0,
    val inputCount: Int = 0,
    val receiveAddress: String = "",
    val receiveSeal: Seal? = null,
    val txid: String? = null,
) {
    val leftSats: Long get() = branches.sumOf { it.leftSats }

    /** After a sweep that moved coins: the old words are not the new wallet's words, and when they can be retired. */
    val showNextStep: Boolean get() = phase == ImportPhase.DONE && outputSats > 0

    /** The fee is a tenth of what is swept or more. */
    val feeSharePercent: Long? get() = FeePolicy.warnedSharePercent(feeSats, provenSats)
    override fun toString(): String = "ImportState(phase=$phase, error=$error)"
}

/**
 * Sweep what a SimplyCash wallet's words (or its account key) hold into the current wallet: BSV only, both
 * derivations, gap 30 with "scan deeper", proven coins only, outputs of 1 satoshi or less never spent.
 */
class ImportViewModel(private val s: Services) : Store<ImportState>(ImportState()), Wipeable {
    private var recovery: ImportKeys.Recovery? = null
    private var branches: List<ImportKeys.Branch> = emptyList()
    private var session: SweepSession? = null
    private var sender: SweepSender? = null
    private var level = 0
    private val depths = HashMap<String, Pair<Long, Long>>()               // key set -> the depth its last scan reached, carried to the next try
    private val id: String get() = s.wallets.currentId()!!
    private val held = SendHold()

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
                    path = rec.path, hasPassphrase = rec.passphrase.isNotEmpty(), alsoTrimmed = rec.trimmedPassphrase != null,
                    depthWarning = false, pathMWarning = ImportKeys.pathSteps(rec.path).isEmpty(), acknowledged = false,
                    gap = GAPS[0], canScanDeeper = true, branches = emptyList(), incomplete = false)
                is ImportKeys.Recovery.AccountKey -> it.copy(
                    phase = ImportPhase.CONFIRM, refused = null, error = null, readAs = "", completed = false, list = Bip39List.ENGLISH, alsoReadAs = emptyList(), isKey = true,
                    path = "", hasPassphrase = false, alsoTrimmed = false, depthWarning = rec.node.depth != 3, pathMWarning = false,
                    acknowledged = false, gap = GAPS[0], canScanDeeper = true, branches = emptyList(), incomplete = false)
            }
        }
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
        update { it.copy(phase = ImportPhase.SCANNING, error = null, gap = gap, canScanDeeper = level < GAPS.size - 1, branches = emptyList(), incomplete = false) }
        val net = s.sweepNet
        val opened = try { net.open() } catch (e: SweepUnavailable) { return back(errorOf(e.notice)) }
        if (!keep(opened, { it.close() }) { session = it }) return
        if (branches.isEmpty() && !keep(ImportKeys.branches(rec), {}) { branches = it }) return
        val results = ArrayList<BranchResult>()
        val proven = ArrayList<Pair<WatchOnlyScan.Coin, Bip32>>()
        var firstError: SweepError? = null
        val seen = HashSet<String>()
        for (b in branches) {
            if (stale) return
            val handle = b.path == ImportKeys.PathKind.HANDLE
            val outcome = if (handle) opened.scanKeys(listOf(b.node.pubKey)) else opened.scanAccount(b.node.xpub(), gap, depths[b.label] ?: (-1L to -1L))
            if (stale) return
            if (outcome is ScanOutcome.Unavailable) {
                firstError = firstError ?: errorOf(outcome.notice)
                // What a scan that stopped short did prove stays: the depth it reached for the next try, and the proven coins it found.
                if (!handle) carry(b.label, outcome.known)
                var found = 0L
                for (c in outcome.coins) {
                    if (sweepable(c) && seen.add("${c.txid}:${c.vout}")) {
                        found += c.sats
                        proven += c to (if (handle) b.node else b.node.child(c.chain).child(c.index))
                    }
                }
                results += BranchResult(b.path, b.standard, b.trimmedPassphrase, found, 0, 0, false, b.list)
                if (outcome.notice == Notice.NO_ROUTE) break
                continue
            }
            if (!handle) carry(b.label, (outcome as ScanOutcome.Done).known)
            outcome as ScanOutcome.Done
            var found = 0L; var left = outcome.notListedSats; var leftN = outcome.notListedCount
            for (c in outcome.coins) {
                if (sweepable(c) && seen.add("${c.txid}:${c.vout}")) {
                    found += c.sats
                    proven += c to (if (handle) b.node else b.node.child(c.chain).child(c.index))
                } else if (!sweepable(c)) {
                    left += c.sats; leftN++
                }
            }
            results += BranchResult(b.path, b.standard, b.trimmedPassphrase, found, left, leftN, true, b.list)
        }
        if (stale) return
        val unfinished = results.any { r -> !r.read }
        update { it.copy(phase = ImportPhase.RESULT, branches = results, incomplete = unfinished, error = firstError, canScanDeeper = level < GAPS.size - 1 || unfinished) }
        if (proven.isEmpty()) return
        val entry = s.addresses.receiveAddress(id) ?: return update { it.copy(error = SweepError.NO_RECEIVE) }
        val dest = Address.scriptForP2pkhAddress(entry.address, net.chain.addressVersion) ?: return update { it.copy(error = SweepError.NO_RECEIVE) }
        val inputs = proven.map { (c, node) ->
            SweepBuilder.Input(TxBuilder.Utxo(c.txid, c.vout.toLong(), c.sats, TxBuilder.p2pkhScript(node.pubKey)),
                SweepBuilder.SigningKey(requireNotNull(node.privKey), node.pubKey))
        }
        val prepared = try {
            SweepSender(opened, inputs, dest)
        } catch (e: SweepBuilder.TooSmall) {
            return update { it.copy(error = SweepError.TOO_SMALL, provenSats = e.totalSats, feeSats = e.feeSats) }
        }
        if (!keep(prepared, { it.wipe() }) { sender = it }) return
        val est = prepared.estimate
        update {
            it.copy(provenSats = est.totalSats, feeSats = est.feeSats, outputSats = est.outputSats, inputCount = est.inputCount,
                receiveAddress = entry.address, receiveSeal = entry.seal)
        }
    }

    private fun carry(label: String, known: Pair<Long, Long>) {
        val before = depths[label] ?: (-1L to -1L)
        depths[label] = maxOf(before.first, known.first) to maxOf(before.second, known.second)
    }

    private fun back(e: SweepError) = update { it.copy(phase = ImportPhase.CONFIRM, error = e) }

    fun confirm(): Unit = work {
        val snd = sender ?: return@work
        if (copyRefused() || !canSweep || !s.net.ensure(::confirm)) return@work
        update { it.copy(phase = ImportPhase.SENDING, error = null) }
        val wid = id
        held.during { snd.send() }.let { finish(it, wid) }
    }

    fun retry(): Unit = work {
        val snd = sender ?: return@work
        if (state.phase != ImportPhase.UNSEEN || copyRefused() || !s.net.ensure(::retry)) return@work
        update { it.copy(phase = ImportPhase.SENDING, error = null) }
        val wid = id
        held.during { snd.retry() }.let { finish(it, wid) }
    }

    private fun finish(r: SweepSender.Result, wid: String) {
        if (stale) return afterWipe(r, s, wid)
        when (r) {
            is SweepSender.Result.Sent -> {
                update { it.copy(phase = ImportPhase.DONE, txid = r.txid, box = "", pathField = "", passphraseField = "") }
                release()
                try { s.ledger.refresh(wid) } catch (e: Exception) { }
            }
            is SweepSender.Result.NotSeen -> update { it.copy(phase = ImportPhase.UNSEEN, txid = r.txid) }
            SweepSender.Result.Rejected -> update { it.copy(phase = ImportPhase.RESULT, error = SweepError.REJECTED) }
            SweepSender.Result.CheckFailed -> update { it.copy(phase = ImportPhase.RESULT, error = SweepError.CHECK_FAILED) }
            SweepSender.Result.NoRoute -> update { it.copy(phase = if (state.txid != null) ImportPhase.UNSEEN else ImportPhase.RESULT, error = SweepError.NO_ROUTE) }
        }
    }

    private fun releaseSweep() {
        sender?.wipe()
        sender = null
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
        val snd: SweepSender?; val sess: SweepSession?
        synchronized(held) {
            markWiped()
            snd = sender; sess = session
            sender = null; session = null; recovery = null; branches = emptyList(); depths.clear()
        }
        held.wipe { snd?.wipe(); sess?.close() }
        reset(ImportState())
    }

    companion object {
        /** The gap of each scan: 30, then deeper. The scan holds at most 100. */
        val GAPS = listOf(30, 60, 100)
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
 * A send that returned after a wipe writes nothing to the wiped screen. A sweep that was broadcast went to the user's own
 * receive address, so the ledger is still refreshed for the wallet it was made for and the coins show up where they landed.
 */
private fun afterWipe(r: SweepSender.Result, s: Services, wid: String) {
    if (r is SweepSender.Result.Sent || r is SweepSender.Result.NotSeen) try { s.ledger.refresh(wid) } catch (e: Exception) { }
}
