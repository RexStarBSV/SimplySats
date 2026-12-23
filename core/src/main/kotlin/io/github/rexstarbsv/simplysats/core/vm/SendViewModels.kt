// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.data.current
import io.github.rexstarbsv.simplysats.core.model.AmountInput
import io.github.rexstarbsv.simplysats.core.model.AmountProblem
import io.github.rexstarbsv.simplysats.core.model.AmountUnit
import io.github.rexstarbsv.simplysats.core.model.Amounts
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.FeeRate
import io.github.rexstarbsv.simplysats.core.model.PaymentInput
import io.github.rexstarbsv.simplysats.core.model.PaymentRefusal
import io.github.rexstarbsv.simplysats.core.model.Quote
import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.paymail.PayMailProblem
import io.github.rexstarbsv.simplysats.core.radio.Radio
import io.github.rexstarbsv.simplysats.core.model.SkippedCoin
import io.github.rexstarbsv.simplysats.core.send.PaperSignResult
import io.github.rexstarbsv.simplysats.core.signer.AnimatedQr
import io.github.rexstarbsv.simplysats.core.signer.Collected
import io.github.rexstarbsv.simplysats.core.signer.FrameCollector
import io.github.rexstarbsv.simplysats.core.signer.SignerProblem

/**
 * Level 2 goes EDIT, PAPER (turn the radios off), PAPER_WORDS (type the words), SIGNED (keys wiped, radios may come
 * back, waiting for the network), DONE.
 */
enum class SendPhase { EDIT, CONFIRM, CONFIRM_SCRIPTS, UNLOCK, PAPER, PAPER_WORDS, SIGNED, REQUEST, DONE }

enum class SendError {
    /** A wallet of this app was chosen but no receive address could be read for it. */
    OWN_WALLET_NO_ADDRESS,
    OWN_WALLET_SCAN_WAIT,

    ADDRESS_INVALID, PEERPAY_CODE, PUBLIC_KEY, PAYMAIL_REFUSED, PAYMAIL_TOR_REFUSED, AMOUNT_INVALID, AMOUNT_COMMA, AMOUNT_DECIMALS, AMOUNT_WHOLE, INSUFFICIENT, DUST, COIN_SPENT, CANNOT_CHECK, CHANGE_BLOCKED, NOT_SUPPORTED,
    PASSWORD_WRONG, PASSPHRASE_WRONG, THROTTLED, STALE, REFUSED, REJECTED, HOST_REJECTED, BROADCAST_FAILED, STORAGE,

    /** "Checked by one source only" was not ticked for this spend. */
    ONE_SOURCE_UNTICKED,

    /** The payee's PayMail host is not told of this payment, and "I understand" was not ticked for this spend. */
    HOST_NOT_TOLD_UNTICKED,

    /** The payment spends held coins and "I understand" was not ticked for this spend. */
    HELD_UNTICKED,

    /** Level 2: a radio is on. Nothing is typed or signed until every one is off. */
    RADIOS_ON,

    /** Level 2: the words do not give this wallet's key. Says nothing about which word. */
    PAPER_MISMATCH,

    /** Level 2: not every word (or the 25th word) is typed yet. */
    PAPER_INCOMPLETE,

    /** Level 3: every proven coin was left out of a signer spend ([SendState.skipped] names them). */
    SIGNER_PARENTS,

    /** Level 3: the request would need more QR frames than a loop keeps ([SendState.tooBigFrames]). */
    REQUEST_TOO_BIG,

    /** Level 3: the signer's answer does not match the reviewed payment ([SendState.answerProblem] says how). Nothing was signed or sent. */
    ANSWER_BAD,

    /** Level 3: a scanned frame is not one of this answer ([SendState.answerProblem] is null; [SendState.frameProblem] says why). */
    FRAME_BAD,

    /** This app is a copy or runs in an unusual place: nothing is planned, typed, signed or sent. See [Services.copy]. */
    COPY_REFUSED,

    /** The wallet's saved history cannot be read now: no coin is known, so nothing is planned. Retry on Home or History reads it again. */
    HISTORY_UNAVAILABLE,
}

/** How a payment that was started ended, for a screen that was rebuilt meanwhile. */
enum class SendOutcome { SENT, SENT_HOST_UNCONFIRMED, MAY_HAVE_GONE_OUT, FAILED }

/** Where the app keeps what became of a payment, so a rebuilt screen can show it and does not offer a second payment. */
interface SpendReport {
    fun started(walletId: String)
    fun finished(walletId: String, outcome: SendOutcome, detail: String)

    /** It stopped without an outcome to show (a wrong password: the same screen asks again). */
    fun stopped(walletId: String)

    companion object {
        val None = object : SpendReport {
            override fun started(walletId: String) {}
            override fun finished(walletId: String, outcome: SendOutcome, detail: String) {}
            override fun stopped(walletId: String) {}
        }
    }
}

data class SendState(
    val level: ColdLevel,
    val unit: AmountUnit,
    val input: String = "",
    val amountText: String = "",
    /** "Send max" was pressed and the amount has not been typed over since: the planner sweeps every proven coin. */
    val max: Boolean = false,
    /** The network fee rate this payment is planned at: the app-wide default, until the review overrides it for this payment only. */
    val feeRate: FeeRate = FeeRate.DEFAULT,
    val phase: SendPhase = SendPhase.EDIT,
    val quote: Quote? = null,
    /** This spend's tick for "Checked by one source only": per spend, cleared with the quote, never remembered. */
    val oneSourceTick: Boolean = false,
    /** This spend's tick for "I understand" on a payment the PayMail host is not told of: per review, cleared with the quote, never remembered. */
    val hostNotToldTick: Boolean = false,
    /** "Spend held coins anyway" is on: this wallet's plans may take its held coins. Per screen, never remembered. */
    val spendHeld: Boolean = false,
    /** This spend's tick for "I understand" on a payment of held coins: per review, cleared with the quote, never remembered. */
    val heldTick: Boolean = false,
    /**
     * The wallet of this app the payment is going to, when it was chosen from the picker rather than
     * typed. Kept so the review can name the destination instead of showing thirty-four characters
     * nobody verifies. Cleared the moment the address field is edited by hand.
     */
    /** This wallet's own name, so the linking warning can name both sides. */
    val fromName: String = "",
    val ownDestination: OwnWallets.Destination? = null,
    /** The other wallets of this app to send to; null while they are being read. */
    val ownList: List<OwnWallets.Destination>? = null,
    /** A destination chosen but not yet agreed to, while the on-chain linking warning is up. */
    val pendingOwnDestination: OwnWallets.Destination? = null,
    /** The address was taken from what this app last saw, because the index could not be refreshed. */
    val ownAddressUnrefreshed: Boolean = false,
    val password: String = "",
    /** The 25th word, asked at the unlock of a wallet that has one. */
    val passphrase: String = "",
    val frames: List<String> = emptyList(),
    val frame: Int = 0,
    val error: SendError? = null,
    /** Why the PayMail host's answer was not used, for [SendError.PAYMAIL_REFUSED]. */
    val payMailProblem: PayMailProblem? = null,
    val waitSeconds: Int = 0,
    /** The numbers of an [SendError.INSUFFICIENT] refusal: the proven spendable balance and what the payment needs. */
    val spendableSats: Long = 0,
    val wantedSats: Long = 0,
    /** Choosing coins and asking the second operator, or signing and sending, is going on. */
    val working: Boolean = false,
    val outcome: SendOutcome? = null,
    val txid: String = "",
    /** Level 2: the radios that are on now. */
    val radiosOn: List<Radio> = emptyList(),
    /** Level 2: how many of the words are typed, and whether the 25th word is. Never the words themselves. */
    val paperFilled: Int = 0,
    val paperPassphraseFilled: Boolean = false,
    /** What the user says the words are, when the wallet's record is wrong (null: as recorded). Set on the paper words step only. */
    val paperCount: Int? = null,
    val paperUses25: Boolean? = null,
    /** What the user's relay bridge answered to a sent payment (the detail line), when one is set. */
    val bridge: io.github.rexstarbsv.simplysats.core.bridge.BridgeBroadcast? = null,
    /** Level 3: how many frames of the signer's answer are collected, of how many. */
    val answerHave: Int = 0,
    /** Level 3: the camera is open for the signer's answer (the request loop is hidden meanwhile). */
    val answerScanning: Boolean = false,
    val answerTotal: Int = 0,
    val answerProblem: SignerProblem? = null,
    val frameProblem: AnimatedQr.Problem? = null,
    /** Level 3: the proven coins a signer spend left out, and how many frames a too big request needed. */
    val skipped: List<SkippedCoin> = emptyList(),
    val tooBigFrames: Int = 0,
) {
    val frameLabel: String get() = if (frames.isEmpty()) "" else "${frame + 1}/${frames.size}"

    override fun toString(): String = "SendState(phase=$phase, error=$error)"
}

class SendViewModel(
    private val s: Services,
    settings: SettingsViewModel,
    private val report: SpendReport = SpendReport.None,
) : Store<SendState>(
    SendState(
        s.wallets.current()?.level ?: ColdLevel.ONE, settings.state.unit, feeRate = settings.state.feeRate,
        fromName = s.wallets.current()?.title.orEmpty(),
    ),
), Wipeable, Busy {
    /** A payment is being built, signed or sent. */
    override val busy: Boolean get() = state.working

    private val id: String get() = s.wallets.currentId()!!

    init {
        s.wallets.currentId()?.let { s.send.spendHeldAnyway(it, false) }       // "spend anyway" is a choice of this screen, never carried over
        // A signed level 2 payment kept through a short absence (it holds no secret) is offered again: no words to retype.
        val wallet = s.wallets.currentId()
        if (state.level == ColdLevel.TWO && wallet != null) {
            s.paper.signedTxid(wallet)?.let { txid -> update { it.copy(phase = SendPhase.SIGNED, txid = txid, error = null) } }
        }
    }

    // Level 2: the typed words, one char array each, and the 25th word. Never in the state, never a String here.
    private val paperWords = arrayOfNulls<CharArray>(MAX_WORDS)
    private var paperPassphrase: CharArray? = null

    // Level 3: the frames of the signer's answer as the camera sees them, and the answer once complete.
    private val collector = FrameCollector()
    private var answer: ByteArray? = null

    val canSend: Boolean get() = s.canReach()

    /** True, with the error set, when this app is flagged as a copy: no payment is planned, no words are taken, nothing is signed or sent. */
    private fun copyRefused(): Boolean {
        if (!s.copyGate.refuses) return false
        update { it.copy(error = SendError.COPY_REFUSED) }
        return true
    }

    /** On Android before 11 the words of a one-time spend from paper are typed into a phone with weaker key protection. */
    val oldPhoneWarning: Boolean get() = !s.wallets.mayHoldKeys()

    /** The most that can be sent now; null when the wallet's saved history cannot be read (never a number then). */
    val maxSats: Long? get() = if (historyUnavailable) null else s.send.maxSendable(id, state.feeRate.perKb)

    /** The saved history of this wallet cannot be read now: sends are refused with a plain message. */
    val historyUnavailable: Boolean get() = s.wallets.balance(id) == null

    /** Retry: the saved history is asked again at once; the refusal goes when it reads. */
    fun retryHistory() {
        s.ledger.retryHistory(id)
        if (!historyUnavailable && state.error == SendError.HISTORY_UNAVAILABLE) update { it.copy(error = null) }
    }

    /** The wallet has a 25th word, which the unlock asks for again (it is never stored). */
    val needsPassphrase: Boolean get() = s.wallets.current()?.hasPassphrase == true

    fun setInput(text: String) {
        ownPick.incrementAndGet()
        val parsed = PaymentInput.parse(text)
        update {
            val uriAmount = parsed is PaymentInput.Uri && parsed.sats != null
            val amount = if (parsed is PaymentInput.Uri && parsed.sats != null) Amounts.formatPlain(parsed.sats, it.unit) else it.amountText
            // Editing the field by hand drops the named destination: the review must never name a
            // wallet the address no longer belongs to.
            val sameAddress = it.ownDestination?.address == text.trim()
            it.copy(
                input = text.trim(), amountText = amount, max = it.max && !uriAmount, error = null,
                ownDestination = if (sameAddress) it.ownDestination else null,
                ownAddressUnrefreshed = if (sameAddress) it.ownAddressUnrefreshed else false,
            )
        }
    }

    /** The other wallets of this app, each with an address to pay and the figures last seen for it. */
    fun ownDestinations(): List<OwnWallets.Destination> =
        try { OwnWallets.destinations(s, id) } catch (e: io.github.rexstarbsv.simplysats.core.ledger.LoadGuardViolation) { throw e } catch (e: Exception) { emptyList() }

    /**
     * Reads the other wallets' saved histories into [SendState.ownList]. Each one is opened with a Keystore call, so this
     * runs off the drawing thread; until it is done the screen says Loading.
     */
    /** More than this wallet is held (counted from the list of wallets, which opens no history). */
    fun hasOtherWallets(): Boolean = s.wallets.wallets().any { it.id != id && it.backupPassed }

    fun loadOwnDestinations() {
        val list = s.wallets.batched { ownDestinations() }
        update { it.copy(ownList = list) }
    }

    /**
     * A wallet was chosen from the picker. The first transfer between a given pair raises the on-chain
     * linking warning and nothing is filled in until it is agreed to; afterwards the review carries the
     * short line instead.
     */
    fun chooseOwnWallet(d: OwnWallets.Destination) {
        if (d.scanWait) return update { it.copy(error = SendError.OWN_WALLET_SCAN_WAIT) }
        if (d.address == null) return update { it.copy(error = SendError.OWN_WALLET_NO_ADDRESS) }
        if (OwnWallets.linkWarningNeeded(linkWarningSeen, id, d.id)) {
            return update { it.copy(pendingOwnDestination = d, error = null) }
        }
        applyOwnWallet(d)
    }

    /** The linking warning was agreed to. */
    fun confirmOwnWallet() {
        val d = state.pendingOwnDestination ?: return
        linkWarningSeen = linkWarningSeen + OwnWallets.pairKey(id, d.id)
        update { it.copy(pendingOwnDestination = null) }
        applyOwnWallet(d)
    }

    /** The linking warning was refused: nothing is filled in. */
    fun cancelOwnWallet() = update { it.copy(pendingOwnDestination = null) }

    /**
     * Blocking when online (a full pass of the destination wallet): the app runs it off the main thread. The form shows
     * busy meanwhile, and a pick or an edit made while it runs wins: the late result writes nothing.
     */
    private fun applyOwnWallet(d: OwnWallets.Destination): Unit = work {
        val address = d.address ?: return@work
        val pick = ownPick.incrementAndGet()
        // Online, the destination's own index is refreshed first so the address it offers is one the
        // wallet has not handed out. Offline the app uses what it last saw and says so: no money is at
        // risk either way, and refusing a transfer in an app built to run offline would be worse
        // (operator, 2026-12-15).
        val online = runCatching { s.net.state.mode.online }.getOrDefault(false)
        var refreshed = false
        if (online) {
            ownRefreshing.incrementAndGet()
            update { it.copy(working = true) }
            try {
                refreshed = refreshedOk(d.id)
            } finally {
                if (ownRefreshing.decrementAndGet() == 0) update { it.copy(working = false) }
            }
        }
        if (ownPick.get() != pick) return@work
        val fresh = if (refreshed) runCatching { OwnWallets.destinations(s, id).firstOrNull { it.id == d.id } }.getOrNull() ?: d else d
        val chosen = fresh.address ?: address
        update {
            it.copy(
                input = chosen, ownDestination = fresh, ownAddressUnrefreshed = !refreshed,
                pendingOwnDestination = null, error = null,
            )
        }
    }

    /** True only when a pass that began now completed: a failed or skipped pass returns normally and says so in its status. */
    private fun refreshedOk(walletId: String): Boolean = runCatching {
        val began = System.currentTimeMillis()
        s.ledger.refresh(walletId)
        val st = s.ledger.status(walletId)
        val age = st.ageMillis
        st.notice in REFRESH_OK && age != null && age <= System.currentTimeMillis() - began
    }.getOrDefault(false)

    /** The latest pick of an own wallet, so a refresh that finishes after another pick or an edit changes nothing. */
    private val ownPick = java.util.concurrent.atomic.AtomicInteger()
    private val ownRefreshing = java.util.concurrent.atomic.AtomicInteger()

    /** Pairs already warned about in this run of the app. Deliberately not stored: see the dialog's wording. */
    private var linkWarningSeen: Set<String> = emptySet()

    fun setAmount(text: String) = update {
        val edit = AmountInput.edit(it.amountText, text, it.unit)
        val problem = when (edit.problem) {
            AmountProblem.TOO_MANY_DECIMALS -> SendError.AMOUNT_DECIMALS
            AmountProblem.NOT_WHOLE -> SendError.AMOUNT_WHOLE
            AmountProblem.COMMA_USE -> SendError.AMOUNT_COMMA
            else -> if (Amounts.hasComma(edit.text)) SendError.AMOUNT_COMMA else null
        }
        it.copy(amountText = edit.text, max = if (edit.problem != null) it.max else false, error = problem)
    }

    fun toggleUnit() {
        val cur = Amounts.parse(state.amountText, state.unit)
        update {
            val next = if (it.unit == AmountUnit.BSV) AmountUnit.SATS else AmountUnit.BSV
            it.copy(unit = next, amountText = cur?.let { v -> Amounts.formatPlain(v, next) } ?: "")
        }
    }

    fun sendMax() {
        val max = maxSats ?: return update { it.copy(error = SendError.HISTORY_UNAVAILABLE) }
        update { it.copy(amountText = Amounts.formatPlain(max, it.unit), max = true, error = null) }
    }

    /**
     * The Send button: checks the fields, chooses the coins, asks a second operator about each of them, and moves on to
     * the step that fits the cold level. Blocking; the app runs it off the main thread.
     */
    @Synchronized
    fun send() {
        if (copyRefused() || !s.net.ensure(::send)) return
        start(direct = false)
    }

    /**
     * After "the host does not accept Tor": the user chose to ask that host without Tor for this payment, knowing the host
     * then sees the phone's address. Only valid right after that refusal; the choice is not kept.
     */
    @Synchronized
    fun sendWithoutTor() {
        if (state.error != SendError.PAYMAIL_TOR_REFUSED || copyRefused()) return
        start(direct = true)
    }

    private fun start(direct: Boolean) {
        val st = state
        if (st.working || copyRefused()) return
        if (historyUnavailable) return fail(SendError.HISTORY_UNAVAILABLE)
        if (!st.max && Amounts.hasComma(st.amountText)) return fail(SendError.AMOUNT_COMMA)
        val parsed = PaymentInput.parse(st.input)
        val sats: Long? = if (st.max) null else Amounts.parse(st.amountText, st.unit)?.takeIf { it > 0 }
        if (parsed is PaymentInput.PayMail) {
            // A host is asked for the outputs of an amount, so a PayMail payment needs one typed: no "send max".
            if (parsed.handle.isEmpty()) return fail(SendError.ADDRESS_INVALID)
            if (st.max) return update { it.copy(error = SendError.PAYMAIL_REFUSED, payMailProblem = PayMailProblem.NEEDS_AMOUNT) }
            if (sats == null) return fail(SendError.AMOUNT_INVALID)
        }
        val address = when (parsed) {
            is PaymentInput.Address -> parsed.address
            is PaymentInput.Uri -> parsed.address
            is PaymentInput.PayMail -> ""
            PaymentInput.Invalid -> return fail(
                when (PaymentInput.refusalFor(st.input)) {
                    PaymentRefusal.PEERPAY_CODE -> SendError.PEERPAY_CODE
                    PaymentRefusal.PUBLIC_KEY -> SendError.PUBLIC_KEY
                    null -> SendError.ADDRESS_INVALID
                },
            )
        }
        if (parsed !is PaymentInput.PayMail && sats == null && !st.max) return fail(SendError.AMOUNT_INVALID)
        update { it.copy(working = true, error = null, payMailProblem = null) }
        val prepared = try {
            if (parsed is PaymentInput.PayMail) s.send.preparePayMail(id, parsed.handle, sats!!, direct, st.feeRate.perKb) else s.send.prepare(id, address, sats, st.feeRate.perKb)
        } catch (e: RuntimeException) {
            update { it.copy(working = false) }
            throw e
        }
        update { it.copy(working = false) }
        applyPrepared(st.level, prepared)
    }

    private fun applyPrepared(level: ColdLevel, prepared: Prepared) {
        when (prepared) {
            is Prepared.PayMailRefused -> update { it.copy(error = SendError.PAYMAIL_REFUSED, payMailProblem = prepared.problem) }
            Prepared.PayMailTorRefused -> fail(SendError.PAYMAIL_TOR_REFUSED)
            is Prepared.Ready -> ready(level, prepared.quote)
            is Prepared.Insufficient -> update { it.copy(error = SendError.INSUFFICIENT, spendableSats = prepared.spendableSats, wantedSats = prepared.wantedSats) }
            is Prepared.Dust -> fail(SendError.DUST)
            Prepared.CoinSpent -> fail(SendError.COIN_SPENT)
            Prepared.CannotCheck -> fail(SendError.CANNOT_CHECK)
            Prepared.ChangeBlocked -> fail(SendError.CHANGE_BLOCKED)
            Prepared.BadAddress -> fail(SendError.ADDRESS_INVALID)
            Prepared.NotSupported -> fail(SendError.NOT_SUPPORTED)
            Prepared.HistoryUnavailable -> fail(SendError.HISTORY_UNAVAILABLE)
            is Prepared.SignerParents -> update { it.copy(error = SendError.SIGNER_PARENTS, skipped = prepared.skipped) }
            is Prepared.RequestTooBig -> update { it.copy(error = SendError.REQUEST_TOO_BIG, tooBigFrames = prepared.frames) }
            Prepared.Stale -> fail(SendError.STALE)
        }
    }

    /**
     * Change the fee rate for this payment. On an open review (level 1 confirm or the level 2 paper review) it re-plans at
     * the new rate at once, reusing exactly the outputs reviewed and, for a PayMail payment, the host's offer already
     * received; blocking, so the screen runs it off the main thread. On the edit screen it just takes effect for the next plan.
     */
    fun setFeeRate(rate: FeeRate) {
        if (rate == state.feeRate) return
        val level = state.level
        val onReview = state.phase == SendPhase.CONFIRM || state.phase == SendPhase.PAPER
        update { it.copy(feeRate = rate) }
        if (!onReview) return
        update { it.copy(working = true, error = null) }
        val prepared = try {
            s.send.replan(id, rate.perKb)
        } catch (e: RuntimeException) {
            update { it.copy(working = false) }
            throw e
        }
        update { it.copy(working = false) }
        applyPrepared(level, prepared)
    }

    private fun ready(level: ColdLevel, quote: Quote) {
        when (level) {
            ColdLevel.ONE -> update { it.copy(quote = quote, oneSourceTick = false, hostNotToldTick = false, heldTick = false, phase = SendPhase.CONFIRM, error = null) }
            // an output that is a script the host chose needs its separate confirm at level 2 too, before the paper steps
            ColdLevel.TWO -> update {
                it.copy(quote = quote, oneSourceTick = false, hostNotToldTick = false, heldTick = false, phase = if (quote.hasScriptOutputs) SendPhase.CONFIRM_SCRIPTS else SendPhase.PAPER, error = null)
            }
            // the review (with the note on addresses and PayMail names) comes first; the request follows the confirm
            ColdLevel.THREE -> update {
                it.copy(quote = quote, oneSourceTick = false, hostNotToldTick = false, heldTick = false, phase = SendPhase.CONFIRM, skipped = quote.skipped, error = null)
            }
        }
    }

    /** Level 3: the reviewed plan's request as the animated QR loop. */
    private fun toRequest() {
        val quote = state.quote ?: return
        val frames = s.send.requestFrames(quote)
        if (frames.isEmpty()) return failed(id, SendError.STALE)
        resetAnswer()
        update { it.copy(phase = SendPhase.REQUEST, frames = frames, frame = 0, error = null) }
    }

    private fun resetAnswer() {
        collector.reset()
        answer = null
        update { it.copy(answerHave = 0, answerTotal = 0, answerProblem = null, frameProblem = null, answerScanning = false) }
    }

    /** Level 3: the signer shows its answer now; the camera opens for it. The request loop stays available behind a button. */
    fun startScanning() {
        if (state.phase != SendPhase.REQUEST || state.working) return
        collector.reset()
        answer = null
        update { it.copy(answerScanning = true, answerHave = 0, answerTotal = 0, error = null, answerProblem = null, frameProblem = null) }
    }

    /**
     * A frame of the signer's answer was scanned from Home: if a request of this wallet still waits for its answer, the
     * review and the camera come back and the frame is counted. False when nothing is waiting. Blocking like [answerFrame].
     */
    fun openWaiting(frame: String): Boolean {
        if (state.working) return false
        if (state.phase != SendPhase.REQUEST) {
            val quote = s.send.waitingQuote(id) ?: return false
            val frames = s.send.requestFrames(quote)
            if (frames.isEmpty()) return false
            // a payment the PayMail host is not told of needs its tick again before the signer's answer is taken: the review
            // comes first, and the frame scanned now is not counted (the signer's answer is scanned again after the tick)
            if (quote.hostNotTold) {
                update { it.copy(quote = quote, phase = SendPhase.CONFIRM, hostNotToldTick = false, heldTick = false, oneSourceTick = false, frames = emptyList(), frame = 0, error = null) }
                return true
            }
            update { it.copy(quote = quote, phase = SendPhase.REQUEST, frames = frames, frame = 0, error = null) }
        }
        if (!state.answerScanning) startScanning()
        answerFrame(frame)
        return true
    }

    /** Back to the request loop (the signer wants to read it again). */
    fun stopScanning() {
        if (state.phase != SendPhase.REQUEST || state.working) return
        resetAnswer()
        update { it.copy(error = null) }
    }

    private fun fail(e: SendError) = update { it.copy(error = e) }

    // ---- Level 2: spend from paper -------------------------------------------------------------------------------

    /** How many words the wallet has: the screen shows that many fields. */
    val paperWordCount: Int get() = (state.paperCount ?: s.wallets.current()?.wordCount ?: 24).coerceIn(12, MAX_WORDS)

    /** Whether the paper words step asks for a 25th word: the user's answer there, else what the wallet's record says. */
    val paperNeedsPassphrase: Boolean get() = state.paperUses25 ?: (s.wallets.current()?.hasPassphrase == true)

    /** The record of the word count may be wrong: the words step lets the user say how many there are (12, 15, 18, 21 or 24). Typed words are wiped. */
    fun setPaperWordCount(n: Int) {
        if (state.phase != SendPhase.PAPER_WORDS || state.working || n !in io.github.rexstarbsv.simplysats.core.vault.Vault.WORD_COUNTS) return
        wipePaper()
        update { it.copy(paperCount = n, error = null) }
    }

    /** As [setPaperWordCount], for the 25th word. */
    fun setPaperUses25(on: Boolean) {
        if (state.phase != SendPhase.PAPER_WORDS || state.working) return
        paperPassphrase?.fill('\u0000')
        paperPassphrase = null
        update { it.copy(paperUses25 = on, paperPassphraseFilled = false, error = null) }
    }

    /**
     * Reads the radios (the screen calls it about twice a second on the paper steps). A radio that comes on while the
     * words are being typed wipes them and sends the user back to the "turn the radios off" step. While signing runs the
     * signer's own checks abort it; this only records what is on.
     */
    fun radioTick() {
        val on = s.radios.read().on()
        if (on != state.radiosOn) update { it.copy(radiosOn = on) }
        if (on.isNotEmpty() && state.phase == SendPhase.PAPER_WORDS && !state.working) {
            wipePaper()
            update { it.copy(phase = SendPhase.PAPER, error = SendError.RADIOS_ON) }
        }
    }

    /** From "turn the radios off" to typing the words, only with every radio off. */
    fun paperNext() {
        if (state.phase != SendPhase.PAPER || state.working || copyRefused()) return
        if (untickedOneSource()) return fail(SendError.ONE_SOURCE_UNTICKED)
        if (untickedHostNotTold()) return fail(SendError.HOST_NOT_TOLD_UNTICKED)
        if (untickedHeld()) return fail(SendError.HELD_UNTICKED)
        val on = s.radios.read().on()
        update {
            if (on.isEmpty()) it.copy(phase = SendPhase.PAPER_WORDS, radiosOn = on, paperFilled = 0, paperPassphraseFilled = false, error = null)
            else it.copy(radiosOn = on, error = SendError.RADIOS_ON)
        }
    }

    /** Takes [chars] as word number [index]. The argument is wiped; the copy lives in this view model until signing or leaving. */
    fun setPaperWord(index: Int, chars: CharArray) {
        var from = 0
        var to = chars.size
        while (from < to && chars[from].isWhitespace()) from++
        while (to > from && chars[to - 1].isWhitespace()) to--
        val trimmed = chars.copyOfRange(from, to)
        chars.fill('\u0000')
        if (s.copyGate.refuses || state.phase != SendPhase.PAPER_WORDS || state.working || index !in 0 until paperWordCount) {
            trimmed.fill('\u0000')
            return
        }
        paperWords[index]?.fill('\u0000')
        paperWords[index] = trimmed
        update { it.copy(paperFilled = (0 until paperWordCount).count { i -> paperWords[i]?.isNotEmpty() == true }, error = null) }
    }

    /** The 25th word, exactly as typed (a space inside or at an end is part of it). The argument is wiped. */
    fun setPaperPassphrase(chars: CharArray) {
        if (s.copyGate.refuses || state.phase != SendPhase.PAPER_WORDS || state.working) {
            chars.fill('\u0000')
            return
        }
        paperPassphrase?.fill('\u0000')
        paperPassphrase = chars.copyOf()
        chars.fill('\u0000')
        update { it.copy(paperPassphraseFilled = paperPassphrase!!.isNotEmpty(), error = null) }
    }

    private fun wipePaper() {
        for (i in paperWords.indices) {
            paperWords[i]?.fill('\u0000')
            paperWords[i] = null
        }
        paperPassphrase?.fill('\u0000')
        paperPassphrase = null
        update { it.copy(paperFilled = 0, paperPassphraseFilled = false) }
    }

    /**
     * Signs the reviewed plan with the typed words (blocking: the screen runs it off the main thread). The view model's
     * own copies are wiped before the signer starts; the signer wipes the copies it was given. Only when it has
     * returned, with every key and word gone, does the phase become SIGNED ("you can turn the radios back on").
     */
    @Synchronized
    fun signPaper() {
        val st = state
        val quote = st.quote ?: return
        if (st.phase != SendPhase.PAPER_WORDS || st.working) return
        if (copyRefused()) return wipePaper()
        val n = paperWordCount
        val usesWord = paperNeedsPassphrase
        if ((0 until n).any { paperWords[it]?.isNotEmpty() != true } || (usesWord && paperPassphrase?.isNotEmpty() != true)) {
            return fail(SendError.PAPER_INCOMPLETE)
        }
        if (s.radios.read().on().isNotEmpty()) {
            wipePaper()
            return update { it.copy(phase = SendPhase.PAPER, error = SendError.RADIOS_ON) }
        }
        val phrase = CharArray(n - 1 + (0 until n).sumOf { paperWords[it]!!.size })
        var at = 0
        for (i in 0 until n) {
            if (i > 0) phrase[at++] = ' '
            paperWords[i]!!.copyInto(phrase, at)
            at += paperWords[i]!!.size
        }
        val pass = if (usesWord) paperPassphrase?.copyOf() ?: CharArray(0) else CharArray(0)
        wipePaper()
        update { it.copy(working = true, error = null) }
        val wallet = id
        val r = try {
            s.paper.sign(wallet, ticked(quote), phrase, pass)
        } catch (e: RuntimeException) {
            phrase.fill('\u0000')
            pass.fill('\u0000')
            s.paper.discard(wallet)
            update { it.copy(working = false, phase = SendPhase.EDIT, quote = null, oneSourceTick = false, hostNotToldTick = false, heldTick = false, error = SendError.REFUSED) }
            return
        }
        when (r) {
            is PaperSignResult.Signed -> {
                // the words gave this wallet's key, so the count and the 25th-word answer are the true ones
                s.wallets.correctWordShape(wallet, n, usesWord)
                update { it.copy(phase = SendPhase.SIGNED, working = false, txid = r.txid, error = null, paperCount = null, paperUses25 = null) }
            }
            PaperSignResult.NotThisWallet -> update { it.copy(working = false, error = SendError.PAPER_MISMATCH) }
            PaperSignResult.Aborted -> update { it.copy(working = false, phase = SendPhase.PAPER, error = SendError.RADIOS_ON) }
            PaperSignResult.Stale -> stopPaper(SendError.STALE)
            PaperSignResult.Refused -> stopPaper(SendError.REFUSED)
            PaperSignResult.NotSupported -> stopPaper(SendError.NOT_SUPPORTED)
            PaperSignResult.OneSourceNotTicked -> stopPaper(SendError.ONE_SOURCE_UNTICKED)
            PaperSignResult.HostNotToldNotTicked -> stopPaper(SendError.HOST_NOT_TOLD_UNTICKED)
            PaperSignResult.HeldNotTicked -> stopPaper(SendError.HELD_UNTICKED)
        }
    }

    /** Nothing was signed that can be kept: back to the form. */
    private fun stopPaper(e: SendError) {
        s.paper.discard(id)
        update { it.copy(phase = SendPhase.EDIT, working = false, quote = null, oneSourceTick = false, hostNotToldTick = false, heldTick = false, error = e, txid = "") }
    }

    /** The transaction is signed, the keys are gone, and the network is back: the broadcast may start. */
    val canBroadcastPaper: Boolean get() = state.phase == SendPhase.SIGNED && !state.working && s.wallets.route() != RouteState.NONE

    /** Sends the held transaction through the one broadcast route. Blocking; only in SIGNED and only with a route. */
    @Synchronized
    fun broadcastPaper() {
        if (!canBroadcastPaper || copyRefused()) return
        val wallet = id
        update { it.copy(working = true, error = null) }
        report.started(wallet)
        val r = try {
            s.paper.broadcast(wallet)
        } catch (e: RuntimeException) {
            update { it.copy(working = false) }
            report.finished(wallet, SendOutcome.MAY_HAVE_GONE_OUT, "")
            throw e
        }
        when (r) {
            is SendResult.Sent -> done(wallet, if (r.hostConfirmed) SendOutcome.SENT else SendOutcome.SENT_HOST_UNCONFIRMED, r.txid)
            is SendResult.HostRejected -> held(wallet, SendError.HOST_REJECTED)
            is SendResult.MayHaveGoneOut -> done(wallet, SendOutcome.MAY_HAVE_GONE_OUT, "")
            // nothing may be out and the signed transaction is still held: the same button tries again
            is SendResult.NotSent -> { update { it.copy(working = false, error = SendError.BROADCAST_FAILED) }; report.stopped(wallet) }
            is SendResult.Rejected -> held(wallet, SendError.REJECTED)
            SendResult.Stale -> failed(wallet, SendError.STALE)
            else -> failed(wallet, SendError.REFUSED)
        }
    }

    /** Leaving the screen, going to the background or locking: typed words are wiped and a transaction not yet sent is discarded. */
    override fun wipe() {
        markWiped()
        ownPick.incrementAndGet()
        if (ownRefreshing.get() > 0) update { it.copy(working = false) }
        wipePaper()
        // A signed transaction waiting for the network holds no secret and is kept through a short absence; any other step is dropped.
        s.wallets.currentId()?.let { if (state.phase == SendPhase.SIGNED && !state.working) s.paper.keepThroughAbsence(it) else s.paper.discard(it) }
        resetAnswer()
        if (!state.working && state.phase != SendPhase.DONE) {
            update { it.copy(phase = SendPhase.EDIT, quote = null, oneSourceTick = false, hostNotToldTick = false, heldTick = false, frames = emptyList(), frame = 0, password = "", passphrase = "", error = null, txid = "") }
        } else {
            // The typed secrets go EVEN WHILE WORKING. This branch used to leave them in state for
            // the length of an Argon2id derivation, so a screen that went off in that window left
            // the password and passphrase in memory while the app showed as locked (review finding
            // 3, 2026-12-15). The derivation already holds its own copy of what it needs, so
            // clearing them here costs the run nothing; what it costs is a reader who comes back to
            // a half-filled form, which is the right price. The phase is left alone: a signed
            // transaction waiting for the network is still waiting.
            update { it.copy(password = "", passphrase = "") }
        }
    }

    fun cancel() {
        if (state.working) return
        wipePaper()
        s.wallets.currentId()?.let { s.paper.discard(it) }
        resetAnswer()
        update {
            it.copy(phase = SendPhase.EDIT, quote = null, oneSourceTick = false, hostNotToldTick = false, heldTick = false, frames = emptyList(), frame = 0, password = "", passphrase = "", error = null,
                outcome = null, txid = "")
        }
    }

    /** The tick of "Checked by one source only", for this spend alone. */
    fun setOneSourceTick(on: Boolean) = update { it.copy(oneSourceTick = on, error = null) }

    /** The quote as the planner is given it: with this spend's tick. */
    private fun ticked(quote: Quote): Quote = quote.copy(oneSourceTicked = state.oneSourceTick, hostNotToldTicked = state.hostNotToldTick, heldTicked = state.heldTick)

    private fun untickedOneSource(): Boolean = state.quote?.oneSourceOnly == true && !state.oneSourceTick

    /** The tick of "I understand" for a payment the PayMail host is not told of, for this review alone. */
    fun setHostNotToldTick(on: Boolean) = update { it.copy(hostNotToldTick = on, error = null) }

    fun setHeldTick(on: Boolean) = update { it.copy(heldTick = on, error = null) }

    private fun untickedHeld(): Boolean = state.quote?.heldCoins == true && !state.heldTick

    /** What the wallet's held coins add up to: when above 0 the form offers "Spend held coins anyway". */
    val heldSats: Long get() = s.send.heldSats(id)

    /** "Spend held coins anyway": from the next plan on, the wallet's held coins may be taken, with their own review and tick. */
    fun setSpendHeld(on: Boolean) {
        s.send.spendHeldAnyway(id, on)
        update { it.copy(spendHeld = on, heldTick = false, error = null, quote = if (!on && it.phase == SendPhase.EDIT) null else it.quote) }
    }

    private fun untickedHostNotTold(): Boolean = state.quote?.hostNotTold == true && !state.hostNotToldTick

    /** The review is accepted. A payment with an output that is not an address needs a second, separate confirm first. */
    fun confirm() {
        val st = state
        if (st.phase != SendPhase.CONFIRM || copyRefused()) return
        if (untickedOneSource()) return fail(SendError.ONE_SOURCE_UNTICKED)
        if (untickedHostNotTold()) return fail(SendError.HOST_NOT_TOLD_UNTICKED)
        if (untickedHeld()) return fail(SendError.HELD_UNTICKED)
        if (st.quote?.hasScriptOutputs == true) update { it.copy(phase = SendPhase.CONFIRM_SCRIPTS, error = null) }
        else if (st.level == ColdLevel.THREE) toRequest()
        else update { it.copy(phase = SendPhase.UNLOCK, password = "", passphrase = "", error = null) }
    }

    /** The second confirm: the user read that an output is a script the host chose, not an address. */
    fun confirmScripts() {
        if (state.phase != SendPhase.CONFIRM_SCRIPTS || copyRefused()) return
        when (state.level) {
            ColdLevel.TWO -> update { it.copy(phase = SendPhase.PAPER, error = null) }
            ColdLevel.THREE -> toRequest()
            ColdLevel.ONE -> update { it.copy(phase = SendPhase.UNLOCK, password = "", passphrase = "", error = null) }
        }
    }

    fun setPassword(t: String) = update { it.copy(password = t, error = null) }

    fun setPassphrase(t: String) = update { it.copy(passphrase = t, error = null) }

    /** Level 1: unlock with the typed secret, sign exactly what was reviewed, check the signed bytes and broadcast. Blocking. */
    @Synchronized
    fun unlock() {
        val st = state
        val quote = st.quote ?: return
        if (st.phase != SendPhase.UNLOCK || st.working || copyRefused()) return
        if (needsPassphrase && st.passphrase.isEmpty()) return update { it.copy(error = SendError.PASSPHRASE_WRONG) }
        if (!s.net.ensure(::unlock)) return
        run { wallet -> s.send.send(wallet, ticked(quote), st.password, st.passphrase) }
    }

    fun tickFrame() {
        if (state.phase != SendPhase.REQUEST || state.frames.isEmpty()) return
        update { it.copy(frame = (it.frame + 1) % it.frames.size) }
    }

    /**
     * Level 3: one scanned QR text, a frame of the signer's answer. Frames are collected in any order; one of another
     * code, a repeated position with other bytes, a broken frame or a hash that does not fit starts the collection again
     * and says why. When every frame is here the answer is checked and, if it matches the reviewed payment, sent
     * ([submitAnswer]). Blocking once the answer is complete: the screen runs it off the main thread.
     */
    @Synchronized
    fun answerFrame(text: String) {
        if (state.phase != SendPhase.REQUEST || state.working || answer != null || copyRefused()) return
        if (untickedHostNotTold()) return fail(SendError.HOST_NOT_TOLD_UNTICKED)
        if (untickedHeld()) return fail(SendError.HELD_UNTICKED)
        when (val r = collector.add(text)) {
            is Collected.Progress -> update { it.copy(answerHave = r.have, answerTotal = r.total, error = null, answerProblem = null, frameProblem = null) }
            is Collected.Rejected -> {
                // a stray QR that is not of this transport is ignored; the rest start the collection again
                if (r.problem == AnimatedQr.Problem.NOT_A_FRAME) return
                update { it.copy(answerHave = 0, answerTotal = 0, error = SendError.FRAME_BAD, frameProblem = r.problem) }
            }
            is Collected.Complete -> {
                answer = r.payload
                update { it.copy(answerHave = it.answerTotal, error = null, frameProblem = null) }
                submitAnswer()
            }
        }
    }

    /** Level 3: checks the collected answer against the frozen review, then the final check and the broadcast. Blocking. */
    @Synchronized
    fun submitAnswer() {
        val quote = state.quote ?: return
        val bytes = answer ?: return
        if (state.phase != SendPhase.REQUEST || state.working || copyRefused() || !s.net.ensure(::submitAnswer)) return
        run { wallet -> s.send.acceptResponse(wallet, ticked(quote), bytes) }
    }

    /** A screen rebuilt while a payment went out: what became of it, from the app's record. */
    fun restoreOutcome(outcome: SendOutcome, detail: String) {
        if (state.phase != SendPhase.EDIT || state.working) return
        when (outcome) {
            SendOutcome.SENT, SendOutcome.SENT_HOST_UNCONFIRMED ->
                update { it.copy(phase = SendPhase.DONE, outcome = outcome, txid = detail, quote = null, oneSourceTick = false, hostNotToldTick = false, heldTick = false, error = null) }
            SendOutcome.MAY_HAVE_GONE_OUT -> update { st ->
                st.copy(phase = SendPhase.DONE, outcome = outcome, quote = null, oneSourceTick = false, hostNotToldTick = false, heldTick = false, error = SendError.values().firstOrNull { it.name == detail })
            }
            SendOutcome.FAILED -> update { st -> st.copy(error = SendError.values().firstOrNull { it.name == detail }) }
        }
    }

    private fun run(call: (String) -> SendResult) {
        val wallet = id
        update { it.copy(working = true, error = null) }
        report.started(wallet)
        val r = try {
            call(wallet)
        } catch (e: RuntimeException) {
            update { it.copy(working = false, password = "", passphrase = "") }
            report.finished(wallet, SendOutcome.MAY_HAVE_GONE_OUT, "")
            throw e
        }
        when (r) {
            is SendResult.Sent -> {
                update { it.copy(bridge = r.bridge) }
                done(wallet, if (r.hostConfirmed) SendOutcome.SENT else SendOutcome.SENT_HOST_UNCONFIRMED, r.txid)
            }
            is SendResult.HostRejected -> held(wallet, SendError.HOST_REJECTED)
            is SendResult.MayHaveGoneOut -> done(wallet, SendOutcome.MAY_HAVE_GONE_OUT, "")
            SendResult.WrongSecret -> retry(wallet, SendError.PASSWORD_WRONG)
            SendResult.WrongPassphrase -> retry(wallet, SendError.PASSPHRASE_WRONG)
            is SendResult.Throttled -> { retry(wallet, SendError.THROTTLED); update { it.copy(waitSeconds = r.waitSeconds) } }
            is SendResult.CannotOpen -> retry(wallet, SendError.STORAGE)
            SendResult.Stale -> failed(wallet, SendError.STALE)
            SendResult.Refused -> failed(wallet, SendError.REFUSED)
            SendResult.OneSourceNotTicked -> failed(wallet, SendError.ONE_SOURCE_UNTICKED)
            SendResult.HostNotToldNotTicked -> failed(wallet, SendError.HOST_NOT_TOLD_UNTICKED)
            SendResult.HeldNotTicked -> failed(wallet, SendError.HELD_UNTICKED)
            is SendResult.Rejected -> held(wallet, SendError.REJECTED)
            is SendResult.NotSent -> failed(wallet, SendError.BROADCAST_FAILED)
            is SendResult.BadAnswer -> {
                // nothing was signed or sent: the review stands and the same request can be answered again
                answer = null
                update { it.copy(working = false, error = SendError.ANSWER_BAD, answerProblem = r.problem, answerHave = 0, answerTotal = 0) }
                report.stopped(wallet)
            }
        }
    }

    private fun done(wallet: String, outcome: SendOutcome, txid: String) {
        answer = null
        update { it.copy(phase = SendPhase.DONE, working = false, outcome = outcome, txid = txid, password = "", passphrase = "", error = null) }
        report.finished(wallet, outcome, txid)
    }

    /** A party that refused the payment has the signed bytes: the coins stay held, and the done screen says so with the refusal's own words. */
    private fun held(wallet: String, e: SendError) {
        resetAnswer()
        update { it.copy(phase = SendPhase.DONE, working = false, outcome = SendOutcome.MAY_HAVE_GONE_OUT, quote = null, oneSourceTick = false, hostNotToldTick = false, heldTick = false,
            frames = emptyList(), frame = 0, password = "", passphrase = "", error = e, txid = "") }
        report.finished(wallet, SendOutcome.MAY_HAVE_GONE_OUT, e.name)
    }

    /** The same prompt asks again: nothing was signed. */
    private fun retry(wallet: String, e: SendError) {
        update { it.copy(working = false, error = e, password = "", passphrase = if (e == SendError.PASSPHRASE_WRONG) "" else it.passphrase) }
        report.stopped(wallet)
    }

    /** Nothing went out: back to the form, and a new plan (and a new check of the coins) is needed. */
    private fun failed(wallet: String, e: SendError) {
        resetAnswer()
        update { it.copy(phase = SendPhase.EDIT, working = false, quote = null, oneSourceTick = false, hostNotToldTick = false, heldTick = false, frames = emptyList(), frame = 0, password = "", passphrase = "", error = e) }
        report.finished(wallet, SendOutcome.FAILED, e.name)
    }

    private companion object {
        const val MAX_WORDS = 24

        /** The notices a finished pass can carry: a wrong clock or set-aside items ride along a pass that read the index. */
        val REFRESH_OK = setOf(
            io.github.rexstarbsv.simplysats.core.ledger.Notice.NONE, io.github.rexstarbsv.simplysats.core.ledger.Notice.PARTIAL,
            io.github.rexstarbsv.simplysats.core.ledger.Notice.CLOCK_BEHIND, io.github.rexstarbsv.simplysats.core.ledger.Notice.CLOCK_AHEAD,
        )
    }
}

