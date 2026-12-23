// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.send

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.Bip32
import io.github.rexstarbsv.simplysats.core.Broadcaster
import io.github.rexstarbsv.simplysats.core.ExtendedFormat
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.PreBroadcast
import io.github.rexstarbsv.simplysats.core.paymail.HostAnswer
import io.github.rexstarbsv.simplysats.core.paymail.PayMailFailure
import io.github.rexstarbsv.simplysats.core.paymail.PayMailHost
import io.github.rexstarbsv.simplysats.core.paymail.PayMailName
import io.github.rexstarbsv.simplysats.core.paymail.PayMailOffer
import io.github.rexstarbsv.simplysats.core.paymail.PayMailProblem
import io.github.rexstarbsv.simplysats.core.paymail.PayMailTorRefused
import io.github.rexstarbsv.simplysats.core.paymail.PaymentBeef
import io.github.rexstarbsv.simplysats.core.SpendBuilder
import io.github.rexstarbsv.simplysats.core.SpendSource
import io.github.rexstarbsv.simplysats.core.Tx
import io.github.rexstarbsv.simplysats.core.TxBuilder
import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SealProvider
import io.github.rexstarbsv.simplysats.core.data.SendPlanner
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.ledger.WalletLedger
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.FrozenCoins
import io.github.rexstarbsv.simplysats.core.model.Quote
import io.github.rexstarbsv.simplysats.core.model.QuoteOutput
import io.github.rexstarbsv.simplysats.core.model.SkipReason
import io.github.rexstarbsv.simplysats.core.model.SkippedCoin
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.signer.AnimatedQr
import io.github.rexstarbsv.simplysats.core.signer.ChangeClaim
import io.github.rexstarbsv.simplysats.core.signer.RequestCoin
import io.github.rexstarbsv.simplysats.core.signer.SignerEnrolment
import io.github.rexstarbsv.simplysats.core.signer.SignerWire
import io.github.rexstarbsv.simplysats.core.signer.SignerWireException
import io.github.rexstarbsv.simplysats.core.radio.QuietRadios
import io.github.rexstarbsv.simplysats.core.radio.RadioGuard
import io.github.rexstarbsv.simplysats.core.vault.Refusal
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import io.github.rexstarbsv.simplysats.core.vault.storageProblem
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Opens a level 1 wallet's private account node for one block of work, behind the typed secret and the 25th word. */
interface AccountOpener {
    fun <T> open(walletId: String, secret: String, passphrase: String, block: (Bip32) -> T): VaultOutcome<T>
}

/** What the user reviewed, frozen: the transaction that is signed must match it byte for byte. */
internal class Frozen(
    val address: String,
    /** Every output the payment makes, in order: the one typed address, or all the outputs a PayMail host gave. */
    val payments: List<TxBuilder.Output>,
    val feeSats: Long,
    val changeSats: Long,
    val changeIndex: Long,
    val coins: List<SpendBuilder.SpendableCoin>,
    val quote: Quote,
    val atMs: Long,
    /** The host's offer when the payment was asked of a PayMail host: where the signed transaction is handed back. */
    val offer: PayMailOffer? = null,
    /** The coins of [coins] that are held ones: no second operator is asked about them. */
    val heldOutpoints: Set<Pair<String, Int>> = emptySet(),
    /** This was a "send everything" plan: a re-plan at another fee recomputes the amount, since the fee comes out of it. */
    val max: Boolean = false,
    /** The fee rate (satoshis per 1000 bytes) the plan was built at: the signer reproduces it, so the signed fee is the reviewed fee. */
    val feePerKb: Long = TxBuilder.DEFAULT_FEE_PER_KB,
) {
    val destScript: ByteArray get() = payments[0].scriptPubKey
    val amountSats: Long get() = payments.sumOf { it.valueSats }
    val outpoints: List<Pair<String, Int>> get() = coins.map { it.utxo.txidHex to it.utxo.vout.toInt() }
}

/**
 * Sending from a level 1 wallet, in this order:
 *  1. [prepare]: proven coins only ([SpendSource], 1-sat outputs never), then coin selection ([SpendBuilder.estimate],
 *     keyed by [SelectionSecrets] once unlocked this run), then the plan is frozen as reviewed, then a second operator
 *     is asked about every coin ([SpendCheck]); only then is the quote offered.
 *  2. [send]: the typed secret opens the account, the coins and the change index are set aside, exactly the reviewed
 *     coins are signed and [SpendBuilder.verifyPlanPayments] refuses any difference from the review, then the broadcaster runs
 *     the phone's own check on the signed bytes ([PreBroadcast.check]) and sends.
 * There is no path around either step. A payment that went out, or may have, keeps its coins and change index set
 * aside in the ledger until a pass reports it.
 */
class WalletSpender internal constructor(
    private val infoOf: (String) -> WalletInfo?,
    private val ledgerOf: (String) -> WalletLedger?,
    private val xpubOf: (String) -> String?,
    private val accounts: AccountOpener,
    private val broadcast: (Tx, List<ExtendedFormat.Coin>) -> Broadcaster.Sent,
    private val seals: SealProvider,
    private val addressVersion: Int,
    private val secrets: SelectionSecrets,
    private val spendCheck: SpendCheck,
    private val clock: () -> Long,
    private val builder: (Bip32, Frozen) -> SpendBuilder.Plan,
    private val payMail: PayMailHost? = null,
    private val radios: RadioGuard = QuietRadios,
    /** Level 3: the signer a wallet was enrolled with, and the raw parent transaction of a coin (null when the phone holds none now). */
    private val signerOf: (String) -> SignerEnrolment? = { null },
    private val parentOf: (String, String) -> ByteArray? = { _, _ -> null },
    /** Whether the wallet's saved history cannot be read now: nothing is planned from a missing history. */
    private val unreadable: (String) -> Boolean = { false },
    /** The coins a wallet keeps out of its spends (frozen), read at every plan and before every signing: [FrozenCoins.Unreadable] refuses a spend rather than offer a coin whose freeze cannot be confirmed. */
    private val frozenOf: (String) -> FrozenCoins = { FrozenCoins.Known(emptyList()) },
    /**
     * Whether the session has locked. Read around the key derivation, which is the one step here
     * long enough for a phone to be put down in the middle of it.
     *
     * Opening an account runs Argon2id, and a lock during that window had already run
     * `SelectionSecrets.wipe()` before `derive` below put a fresh secret back in memory, so the
     * wallet's BRC-221 selection secret sat in the heap while the app showed as locked (review
     * finding 3, 2026-12-15). Defaulted to "not locked" so the tests and the paper paths, which
     * have no session at all, are unchanged.
     */
    private val sessionLocked: () -> Boolean = { false },
) : SendPlanner, PaperSpender {

    constructor(
        infoOf: (String) -> WalletInfo?, ledgerOf: (String) -> WalletLedger?, xpubOf: (String) -> String?, accounts: AccountOpener,
        broadcast: (Tx, List<ExtendedFormat.Coin>) -> Broadcaster.Sent, seals: SealProvider, addressVersion: Int,
        secrets: SelectionSecrets, spendCheck: SpendCheck = SecondOperatorCheck, clock: () -> Long = System::currentTimeMillis,
        payMail: PayMailHost? = null, radios: RadioGuard = QuietRadios,
        signerOf: (String) -> SignerEnrolment? = { null }, parentOf: (String, String) -> ByteArray? = { _, _ -> null },
        unreadable: (String) -> Boolean = { false },
        frozenOf: (String) -> FrozenCoins = { FrozenCoins.Known(emptyList()) },
        sessionLocked: () -> Boolean = { false },
    ) : this(infoOf, ledgerOf, xpubOf, accounts, broadcast, seals, addressVersion, secrets, spendCheck, clock, ::signFrozen, payMail, radios,
        signerOf, parentOf, unreadable, frozenOf, sessionLocked)

    private val frozen = ConcurrentHashMap<String, Frozen>()

    /** The wallets whose next plans may take held coins ("spend anyway"): in memory, cleared by the screen that set it. */
    private val heldOn = ConcurrentHashMap.newKeySet<String>()

    override fun spendHeldAnyway(walletId: String, on: Boolean) {
        if (on) heldOn.add(walletId) else {
            heldOn.remove(walletId)
            if (frozen[walletId]?.quote?.heldCoins == true) forget(walletId)      // a review that was made with held coins goes with the choice
        }
    }

    override fun heldSats(walletId: String): Long = ledgerOf(walletId)?.snapshot()?.held?.filter { !it.immature }?.sumOf { it.sats } ?: 0L

    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    /** Level 3: the request built from the frozen plan, in memory only. The transaction in it is the one every signature is checked against. */
    private class Requested(val plan: Frozen, val unsigned: Tx, val coins: List<RequestCoin>, val frames: List<String>) {
        /** When a second operator last answered about the coins (the review is the first answer). */
        @Volatile var askedAtMs: Long = plan.atMs
    }
    private val requests = ConcurrentHashMap<String, Requested>()

    /** Transactions signed from paper and waiting for the network: in memory only, never written anywhere. */
    private class Held(
        val reservation: String, val plan: SpendBuilder.Plan, val offer: PayMailOffer?,
        /** The coins as the second operator was asked about them, and when it last answered. */
        val checkCoins: List<CheckCoin>, @Volatile var askedAtMs: Long,
        /** The user ticked "Checked by one source only" for this spend. */
        val ticked: Boolean = false,
        /** Set while the user is away from the app (the signed transaction holds no secret); null while the screen is shown. */
        @Volatile var absentSinceMs: Long? = null,
    )
    private val held = ConcurrentHashMap<String, Held>()

    private class Spendable(
        val ledger: WalletLedger, val xpub: String, val coins: List<SpendBuilder.SpendableCoin>,
        /** Level 3: the signer, and the proven coins a signer request leaves out. */
        val signer: SignerEnrolment? = null, val skipped: List<SkippedCoin> = emptyList(),
        /** Of [coins], the held ones (only when the user ticked "spend anyway"). */
        val heldOutpoints: Set<Pair<String, Int>> = emptySet(),
    )

    private fun paperWallet(info: WalletInfo) = info.level == ColdLevel.TWO && !info.watchOnly

    private fun signerWallet(info: WalletInfo) = info.level == ColdLevel.THREE && info.signer

    /** A parent is usable when the phone holds it, it is the transaction the coin came from, and it is small enough to send. */
    private fun parentFor(walletId: String, c: SpendBuilder.SpendableCoin): Pair<ByteArray?, SkippedCoin?> {
        fun skip(r: SkipReason, n: Int = 0) = null to SkippedCoin(c.utxo.txidHex, c.utxo.vout.toInt(), c.utxo.valueSats, r, n)
        val raw = parentOf(walletId, c.utxo.txidHex) ?: return skip(SkipReason.PARENT_NOT_HELD)
        val tx = try { Tx.parseExact(raw) } catch (e: Tx.TxError) { return skip(SkipReason.PARENT_NOT_HELD) }
        val out = tx.outputs.getOrNull(c.utxo.vout.toInt())
        if (tx.txidHex() != c.utxo.txidHex || out == null || out.value != c.utxo.valueSats || !out.script.contentEquals(c.utxo.scriptPubKey)) {
            return skip(SkipReason.PARENT_NOT_HELD)
        }
        if (raw.size > MAX_PARENT_BYTES) return skip(SkipReason.PARENT_TOO_BIG, raw.size)
        return raw to null
    }

    /**
     * [paper]: a level 2 wallet is planned like level 1 (it has the network); only its signing differs. A level 3 wallet
     * enrolled with a signer is planned the same way, over the coins whose parent can be sent with the request.
     */
    private fun mayPlan(walletId: String, paper: Boolean): Boolean {
        val info = infoOf(walletId) ?: return false
        return info.holdsWords || (paper && (paperWallet(info) || signerWallet(info)))
    }

    /** What a refused plan says: the history or the frozen set cannot be read (for a wallet that would send), or this wallet does not send. */
    private fun cannotPlan(walletId: String): Prepared =
        if (mayPlan(walletId, paper = true) && (unreadable(walletId) || frozenOutpoints(walletId) == null)) Prepared.HistoryUnavailable else Prepared.NotSupported

    /** The outpoints a wallet has frozen, or null when the frozen record could not be read: a null must refuse a spend, never offer a coin whose freeze is unknown. */
    private fun frozenOutpoints(walletId: String): Set<Pair<String, Int>>? = when (val f = frozenOf(walletId)) {
        is FrozenCoins.Known -> f.coins.mapTo(HashSet()) { it.txid to it.vout }
        FrozenCoins.Unreadable -> null
    }

    /** True when the frozen set cannot be read now, or any coin the reviewed plan would spend is now frozen: either way it must not be signed. */
    private fun frozenNow(walletId: String, plan: Frozen): Boolean {
        val fz = frozenOutpoints(walletId) ?: return true
        return plan.outpoints.any { it in fz }
    }

    private fun spendableOf(walletId: String, paper: Boolean = false): Spendable? {
        if (!mayPlan(walletId, paper)) return null
        val info = infoOf(walletId) ?: return null
        val ledger = ledgerOf(walletId) ?: return null
        val xpub = xpubOf(walletId) ?: return null
        val snap = ledger.snapshot()
        val fz = frozenOutpoints(walletId) ?: return null
        val heldCoins = if (walletId in heldOn) SpendSource.heldCoins(snap.held, xpub, fz) else emptyList()
        val heldKeys = heldCoins.map { it.utxo.txidHex to it.utxo.vout.toInt() }.toSet()
        val all = SpendSource.spendableCoins(snap.state.coins, xpub, fz) + heldCoins
        if (!signerWallet(info)) return Spendable(ledger, xpub, all, heldOutpoints = heldKeys)
        val signer = signerOf(walletId) ?: return null
        val usable = ArrayList<SpendBuilder.SpendableCoin>()
        val skipped = ArrayList<SkippedCoin>()
        for (c in all) parentFor(walletId, c).let { (raw, skip) -> if (raw != null) usable += c else skipped += skip!! }
        return Spendable(ledger, xpub, usable, signer, skipped, heldKeys)
    }

    override fun maxSendable(walletId: String, feePerKb: Long): Long =
        spendableOf(walletId, paper = true)?.let { maxOf(0L, SpendBuilder.maxAmount(it.coins, feePerKb = feePerKb)) } ?: 0L

    override fun requestFrames(quote: Quote): List<String> =
        requests.values.firstOrNull { it.plan.quote == quote && frozen.values.any { f -> f === it.plan } }?.frames ?: emptyList()

    override fun waitingQuote(walletId: String): Quote? {
        val req = requests[walletId] ?: return null
        if (frozen[walletId] !== req.plan || clock() - req.plan.atMs !in 0..SIGNER_MAX_REVIEW_MS) return null
        return req.plan.quote
    }

    private fun forget(walletId: String) {
        frozen.remove(walletId)
        requests.remove(walletId)
    }

    /** Level 3 with every proven coin left out: said with the coins named, never as a plain "not enough". */
    private fun nothingToSpend(have: Spendable): Prepared? =
        if (have.signer != null && have.coins.isEmpty() && have.skipped.isNotEmpty()) Prepared.SignerParents(have.skipped) else null

    override fun prepare(walletId: String, address: String, sats: Long?, feePerKb: Long): Prepared {
        forget(walletId)
        live(walletId)
        val have = spendableOf(walletId, paper = true) ?: return cannotPlan(walletId)
        nothingToSpend(have)?.let { return it }
        val destScript = Address.scriptForP2pkhAddress(address, addressVersion) ?: return Prepared.BadAddress
        val total = have.coins.sumOf { it.utxo.valueSats }
        val amount = sats ?: SpendBuilder.maxAmount(have.coins, destScript, feePerKb)
        if (sats == null && amount <= 0) return Prepared.Insufficient(total, 0)
        if (amount < TxBuilder.DUST_SATS) return Prepared.Dust(TxBuilder.DUST_SATS)
        if (amount > total) return Prepared.Insufficient(total, amount)
        // The address shown is read back from the script that will be paid, not taken from the text typed.
        Address.addressOfP2pkhScript(destScript, addressVersion) ?: return Prepared.BadAddress
        return plan(walletId, have, listOf(TxBuilder.Output(destScript, amount)), max = sats == null, address, null, null, feePerKb)
    }

    /**
     * A PayMail payment: the amount is checked against the proven balance first (a host is not asked for a payment this
     * wallet cannot make), the host gives the outputs, they are checked again here, and then the plan is made and frozen
     * exactly as for an address: every host output is in the review, the second operator checks the coins, and signing
     * has to produce exactly these outputs and the change.
     */
    override fun preparePayMail(walletId: String, handle: String, sats: Long, direct: Boolean, feePerKb: Long): Prepared {
        forget(walletId)
        live(walletId)
        val have = spendableOf(walletId, paper = true) ?: return cannotPlan(walletId)
        nothingToSpend(have)?.let { return it }
        val host = payMail ?: return Prepared.PayMailRefused(PayMailProblem.NO_ROUTE)
        val name = PayMailName.parse(handle) ?: return Prepared.PayMailRefused(PayMailProblem.BAD_NAME)
        val total = have.coins.sumOf { it.utxo.valueSats }
        if (sats < TxBuilder.DUST_SATS) return Prepared.Dust(TxBuilder.DUST_SATS)
        if (sats > total) return Prepared.Insufficient(total, sats)
        val offer = try {
            host.offer(name, sats, direct)
        } catch (e: PayMailTorRefused) {
            return Prepared.PayMailTorRefused
        } catch (e: PayMailFailure) {
            return Prepared.PayMailRefused(e.problem)
        }
        try {
            // The host's answer is held to the rules again here, whoever produced the offer.
            val given = offer.outputs.map { mapOf("script" to Hex.encode(it.script), "satoshis" to it.sats) }
            if (offer.basic) {
                if (offer.outputs.size != 1 || !offer.outputs[0].isAddress || offer.receiveTx != null || offer.receiveBeef != null) {
                    throw PayMailFailure(PayMailProblem.NOT_PLAIN_ADDRESS)
                }
            }
            PayMailHost.checkOutputs(given, sats)
        } catch (e: PayMailFailure) {
            return Prepared.PayMailRefused(e.problem)
        }
        val payments = offer.outputs.map { TxBuilder.Output(it.script, it.sats) }
        return plan(walletId, have, payments, max = false, "", offer, name.text, feePerKb)
    }

    override fun replan(walletId: String, feePerKb: Long): Prepared {
        val cur = frozen[walletId] ?: return Prepared.Stale
        live(walletId)
        val have = spendableOf(walletId, paper = true) ?: return cannotPlan(walletId)
        val total = have.coins.sumOf { it.utxo.valueSats }
        // A "send everything" plan recomputes its amount at the new rate (the fee comes out of it); every other plan keeps
        // exactly the outputs already reviewed, and a PayMail plan keeps the host's offer, so the host is never asked again.
        val payments = if (cur.max) {
            val amount = SpendBuilder.maxAmount(have.coins, cur.destScript, feePerKb)
            if (amount < TxBuilder.DUST_SATS) return Prepared.Insufficient(total, 0)
            listOf(TxBuilder.Output(cur.destScript, amount))
        } else cur.payments
        return plan(walletId, have, payments, cur.max, cur.address, cur.offer, cur.quote.payMail, feePerKb)
    }

    private fun plan(
        walletId: String, have: Spendable, payments: List<TxBuilder.Output>, max: Boolean, typed: String,
        offer: PayMailOffer?, payMailName: String?, feePerKb: Long,
    ): Prepared {
        val total = have.coins.sumOf { it.utxo.valueSats }
        val amount = payments.sumOf { it.valueSats }
        val extra = SpendBuilder.extraBytesOf(payments)
        val dust = TxBuilder.DUST_SATS - 1
        val chosen: List<SpendBuilder.SpendableCoin>
        val selection: TxBuilder.Selection
        try {
            if (max) {
                chosen = have.coins
                selection = SpendBuilder.fixedSelection(chosen.map { it.utxo }, amount, feePerKb, dust, extra)
            } else {
                val secret = secrets.of(walletId)
                val est = try {
                    SpendBuilder.estimate(have.coins, amount, feePerKb = feePerKb, walletSecret = secret,
                        destScript = payments[0].scriptPubKey, dustThresholdSats = dust, alsoScripts = payments.drop(1).map { it.scriptPubKey })
                } finally {
                    secret.fill(0)
                }
                val picked = est.selected.toSet()
                chosen = have.coins.filter { (it.utxo.txidHex to it.utxo.vout) in picked }
                selection = TxBuilder.Selection(chosen.map { it.utxo }, est.feeSats, est.changeSats)
            }
        } catch (e: TxBuilder.InsufficientFunds) {
            return Prepared.Insufficient(total, amount + TxBuilder.feeFor(have.coins.size, 2, feePerKb, extraBytes = extra))
        }
        val changeIndex = if (selection.changeSats > 0) have.ledger.changeIndex() ?: return Prepared.ChangeBlocked else 0L
        val change = if (selection.changeSats > 0) {
            val a = have.ledger.address(1, changeIndex)
            QuoteOutput(a, selection.changeSats, seals.address(a))
        } else null
        val folded = if (change == null) maxOf(0L, selection.feeSats - TxBuilder.feeFor(chosen.size, 1, feePerKb, extraBytes = extra)) else 0L
        val shown = payments.map { quoteOutput(it) ?: return Prepared.BadAddress }
        val quote = Quote(shown, selection.feeSats, change, folded, payMailName, have.skipped, hostNotTold = offer?.basic == true || (offer != null && offer.receiveTx == null && !PaymentBeef.canProve(chosen.map { it.utxo.txidHex }, have.ledger::heldProof, have.ledger::headerAt)), hostOnion = offer?.name?.isOnion == true, hostDns = offer?.viaDns)
        val heldChosen = chosen.map { it.utxo.txidHex to it.utxo.vout.toInt() }.filter { it in have.heldOutpoints }.toSet()
        // no second operator is asked about a held coin (its address could not be read), and the review says so
        val checkCoins = chosen.filter { (it.utxo.txidHex to it.utxo.vout.toInt()) !in heldChosen }
            .map { CheckCoin(it.utxo.txidHex, it.utxo.vout.toInt(), it.utxo.valueSats, have.ledger.address(it.chain, it.index), it.height, have.ledger.reportersOf(it.utxo.txidHex, it.utxo.vout.toInt())) }
        val checked = if (checkCoins.isEmpty()) SpendCheckResult.Clear else spendCheck.check(have.ledger.checkEngine(), checkCoins, have.ledger.heldTip())
        val oneSource = when (val r = checked) {
            SpendCheckResult.Clear -> false
            is SpendCheckResult.Refused -> { have.ledger.markForRecheck(r.coins); return Prepared.CoinSpent }
            SpendCheckResult.CannotCheck -> return Prepared.CannotCheck
            SpendCheckResult.OneSourceOnly -> true
        }
        val reviewed = quote.copy(oneSourceOnly = oneSource, heldCoins = heldChosen.isNotEmpty())
        val plan = Frozen(typed, payments, selection.feeSats, selection.changeSats, changeIndex, chosen, reviewed, clock(), offer, heldChosen, max, feePerKb)
        if (have.signer != null) {
            when (val r = request(walletId, have, have.signer, plan)) {
                is Prepared -> return r
                is Requested -> requests[walletId] = r
            }
        }
        frozen[walletId] = plan
        return Prepared.Ready(reviewed)
    }

    /**
     * Level 3: the request for the frozen plan: the unsigned transaction (payments in order, then the change), EVERY input
     * listed with its key's place under the account, EVERY spent parent and exactly those, and the change ALWAYS claimed.
     * Built once; the transaction in it is the one the answer is checked against. Too many frames for a QR loop is refused here.
     */
    private fun request(walletId: String, have: Spendable, signer: SignerEnrolment, plan: Frozen): Any {
        val node = Vault.parseAccountXpub(have.xpub) ?: return Prepared.NotSupported
        val changeScript = SpendBuilder.changeScriptOf(node, plan.changeIndex)
        val outputs = plan.payments + if (plan.changeSats > 0) listOf(TxBuilder.Output(changeScript, plan.changeSats)) else emptyList()
        val unsigned = TxBuilder.buildUnsigned(plan.coins.map { it.utxo }, outputs)
        val coins = plan.coins.mapIndexed { i, c -> RequestCoin(i, c.utxo.valueSats, c.utxo.scriptPubKey, c.chain, c.index, c.utxo.txidHex) }
        val parents = LinkedHashMap<String, ByteArray>()
        for (c in plan.coins) {
            val (raw, skip) = parentFor(walletId, c)
            if (raw == null) return Prepared.SignerParents(listOf(skip!!))
            parents[c.utxo.txidHex] = raw
        }
        val change = if (plan.changeSats > 0) listOf(ChangeClaim(plan.payments.size, plan.changeIndex, changeScript)) else emptyList()
        val text = SignerWire.requestText(SignerWire.PROFILE_ID, signer.instance, node.pubKey, signer.label, signer.accountRef, unsigned, coins, parents, change)
        val frames = AnimatedQr.frames(text.toByteArray(Charsets.UTF_8))
        if (frames.size > MAX_REQUEST_FRAMES) return Prepared.RequestTooBig(frames.size, MAX_REQUEST_FRAMES)
        return Requested(plan, unsigned, coins, frames)
    }

    /** An output as the review shows it: its address with the address seal, or, for any other script, "not an address" and no seal. */
    private fun quoteOutput(o: TxBuilder.Output): QuoteOutput? {
        if (!PreBroadcast.isP2pkh(o.scriptPubKey)) return QuoteOutput("", o.valueSats, null, Hex.encode(o.scriptPubKey))
        val a = Address.addressOfP2pkhScript(o.scriptPubKey, addressVersion) ?: return null
        return QuoteOutput(a, o.valueSats, seals.address(a))
    }

    /** The signed transaction against what the user reviewed: outputs, coins and their values, the change and the fee. */
    private fun verifyAgainstReview(account: Bip32, signed: SpendBuilder.Plan, plan: Frozen) {
        SpendBuilder.verifyPlanPayments(account, signed, plan.payments, plan.changeIndex, plan.feeSats,
            plan.outpoints.map { it.first to it.second.toLong() }.toSet(),
            reviewedChangeSats = plan.changeSats,
            reviewedCoinValues = plan.coins.associate { (it.utxo.txidHex to it.utxo.vout) to it.utxo.valueSats })
    }

    private sealed interface Built {
        class Signed(val reservation: String, val plan: SpendBuilder.Plan) : Built
        data object Stale : Built
        data object Refused : Built
    }

    override fun send(walletId: String, quote: Quote, secret: String, passphrase: String): SendResult {
        val plan = frozen[walletId]
        if (plan == null || plan.quote != quote.untickedForm() || clock() - plan.atMs !in 0..MAX_REVIEW_MS) {
            frozen.remove(walletId)
            return SendResult.Stale
        }
        if (plan.quote.oneSourceOnly && !quote.oneSourceTicked) return SendResult.OneSourceNotTicked
        if (plan.quote.hostNotTold && !quote.hostNotToldTicked) return SendResult.HostNotToldNotTicked
        if (plan.quote.heldCoins && !quote.heldTicked) return SendResult.HeldNotTicked
        if (frozenNow(walletId, plan)) { frozen.remove(walletId); return SendResult.Stale }
        val have = spendableOf(walletId) ?: return SendResult.Stale
        if (!inFlight.add(walletId)) return SendResult.Stale
        try {
            val delta = -(plan.amountSats + plan.feeSats)
            val opened = accounts.open(walletId, secret, passphrase) { account ->
                // Locked while Argon2id ran: do not derive, do not reserve, do not sign. The spend
                // is Stale and the reader unlocks and starts again.
                if (sessionLocked()) return@open Built.Stale
                secrets.derive(walletId, account)
                val id = have.ledger.reserve(plan.outpoints, plan.changeIndex.takeIf { plan.changeSats > 0 }, plan.changeSats, delta, plan.payments.size, allowHeld = plan.quote.heldCoins)
                    ?: return@open Built.Stale
                try {
                    val signed = builder(account, plan)
                    verifyAgainstReview(account, signed, plan)
                    have.ledger.attach(id, signed.signedTx.txidHex())
                    Built.Signed(id, signed)
                } catch (e: Exception) {
                    have.ledger.release(id)
                    Built.Refused
                }
            }
            val built = when (opened) {
                is VaultOutcome.Done -> opened.value
                VaultOutcome.WrongSecret, is VaultOutcome.Invalid -> return SendResult.WrongSecret
                is VaultOutcome.Throttled -> return SendResult.Throttled(opened.waitSeconds)
                is VaultOutcome.Refused -> return when {
                    opened.reason == Refusal.WRONG_25TH_WORD -> SendResult.WrongPassphrase
                    opened.reason.storageProblem() != null -> SendResult.CannotOpen(opened.reason.storageProblem()!!)
                    else -> SendResult.Refused
                }
            }
            frozen.remove(walletId)
            // Locked between the check above and here: the derive already happened, so put the
            // secret back out of memory rather than leave it behind a locked screen.
            if (sessionLocked()) {
                // Signed but never handed over: free the coins, or they stay held and show as sent.
                if (built is Built.Signed) have.ledger.release(built.reservation)
                secrets.wipe()
                return SendResult.Stale
            }
            return when (built) {
                Built.Stale -> SendResult.Stale
                Built.Refused -> SendResult.Refused
                is Built.Signed -> out(have.ledger, built, plan.offer)
            }
        } finally {
            inFlight.remove(walletId)
        }
    }

    // ---- Level 2: sign from paper -------------------------------------------------------------------------------

    override fun sign(walletId: String, quote: Quote, words: CharArray, passphrase: CharArray): PaperSignResult {
        var account: Bip32? = null
        try {
            val info = infoOf(walletId)
            if (info == null || !paperWallet(info)) return PaperSignResult.NotSupported
            val plan = frozen[walletId]
            if (plan == null || plan.quote != quote.untickedForm() || clock() - plan.atMs !in 0..PAPER_MAX_REVIEW_MS) {
                frozen.remove(walletId)
                return PaperSignResult.Stale
            }
            if (plan.quote.oneSourceOnly && !quote.oneSourceTicked) return PaperSignResult.OneSourceNotTicked
            if (plan.quote.hostNotTold && !quote.hostNotToldTicked) return PaperSignResult.HostNotToldNotTicked
            if (plan.quote.heldCoins && !quote.heldTicked) return PaperSignResult.HeldNotTicked
            if (frozenNow(walletId, plan)) { frozen.remove(walletId); return PaperSignResult.Stale }
            val have = spendableOf(walletId, paper = true) ?: return PaperSignResult.Stale
            val stored = Vault.parseAccountXpub(have.xpub) ?: return PaperSignResult.Stale
            if (!inFlight.add(walletId)) return PaperSignResult.Stale
            try {
                if (held.containsKey(walletId)) return PaperSignResult.Stale
                if (!radios.read().quiet) return PaperSignResult.Aborted
                account = PaperKeys.account(words, passphrase) ?: return PaperSignResult.NotThisWallet
                if (!radios.read().quiet) return PaperSignResult.Aborted
                if (!MessageDigest.isEqual(account.pubKey, stored.pubKey) || !MessageDigest.isEqual(account.chainCode, stored.chainCode)) {
                    return PaperSignResult.NotThisWallet
                }
                val id = have.ledger.reserve(plan.outpoints, plan.changeIndex.takeIf { plan.changeSats > 0 }, plan.changeSats,
                    -(plan.amountSats + plan.feeSats), plan.payments.size, allowHeld = plan.quote.heldCoins) ?: return PaperSignResult.Stale
                var kept = false
                try {
                    val signed = builder(account, plan)
                    verifyAgainstReview(account, signed, plan)
                    PreBroadcast.check(signed.signedTx, signed.coins)
                    // the last look at the radios comes after the last use of a key
                    if (!radios.read().quiet) return PaperSignResult.Aborted
                    have.ledger.attach(id, signed.signedTx.txidHex())
                    frozen.remove(walletId)
                    held[walletId] = Held(id, signed, plan.offer, plan.coins.filter { (it.utxo.txidHex to it.utxo.vout.toInt()) !in plan.heldOutpoints }.map { c ->
                        CheckCoin(c.utxo.txidHex, c.utxo.vout.toInt(), c.utxo.valueSats, have.ledger.address(c.chain, c.index), c.height, have.ledger.reportersOf(c.utxo.txidHex, c.utxo.vout.toInt()))
                    }, plan.atMs, ticked = quote.oneSourceTicked)
                    kept = true
                    return PaperSignResult.Signed(signed.signedTx.txidHex())
                } catch (e: Exception) {
                    return PaperSignResult.Refused
                } finally {
                    if (!kept) have.ledger.release(id)
                }
            } finally {
                inFlight.remove(walletId)
            }
        } finally {
            words.fill('\u0000')
            passphrase.fill('\u0000')
            account = null
        }
    }

    override fun hasSigned(walletId: String): Boolean = live(walletId) != null

    /** The held transaction, unless the user was away longer than [ABSENCE_MS]: then it is dropped and its coins given back. */
    private fun live(walletId: String, mine: Boolean = false): Held? {
        val h = held[walletId] ?: return null
        val since = h.absentSinceMs ?: return h
        if (clock() - since in 0..ABSENCE_MS) return h
        if (!mine && walletId in inFlight) return h
        if (held.remove(walletId, h)) ledgerOf(walletId)?.release(h.reservation)
        return null
    }

    override fun keepThroughAbsence(walletId: String) {
        val h = held[walletId] ?: return discard(walletId)
        forget(walletId)
        h.absentSinceMs = clock()
    }

    override fun signedTxid(walletId: String): String? {
        val h = live(walletId) ?: return null
        h.absentSinceMs = null
        return h.plan.signedTx.txidHex()
    }

    override fun broadcast(walletId: String): SendResult {
        // marked in flight first, so a discard cannot release the reservation while the transaction goes out
        if (!inFlight.add(walletId)) return SendResult.Stale
        try {
            val h = live(walletId, mine = true) ?: return SendResult.Stale
            val ledger = ledgerOf(walletId) ?: return SendResult.Stale
            // the radios come back on only after the keys are gone, and nothing goes out before that
            if (radios.read().quiet) return SendResult.NotSent("The radios are still off.")
            // an answer older than the limit is asked again, of a second operator, before anything leaves
            if (clock() - h.askedAtMs !in 0..PAPER_MAX_REVIEW_MS) {
                when (val c = if (h.checkCoins.isEmpty()) SpendCheckResult.Clear else spendCheck.check(ledger.checkEngine(), h.checkCoins, ledger.heldTip())) {
                    SpendCheckResult.Clear -> h.askedAtMs = clock()
                    is SpendCheckResult.Refused -> {
                        ledger.markForRecheck(c.coins)
                        held.remove(walletId)
                        ledger.release(h.reservation)
                        return SendResult.Refused
                    }
                    SpendCheckResult.CannotCheck -> return SendResult.NotSent("A second source could not be asked about these coins just now.")
                    SpendCheckResult.OneSourceOnly ->
                        if (h.ticked) h.askedAtMs = clock()
                        else return SendResult.NotSent("A second source could not be asked about these coins just now.")
                }
            }
            val r = out(ledger, Built.Signed(h.reservation, h.plan), h.offer, keepOnNotSent = true)
            if (r !is SendResult.NotSent) held.remove(walletId)
            return r
        } finally {
            inFlight.remove(walletId)
        }
    }

    override fun discard(walletId: String) {
        // taking the in-flight mark is the check and the lock in one step: a payment being handed over is never released
        if (!inFlight.add(walletId)) return
        try {
            forget(walletId)
            val h = held.remove(walletId) ?: return
            ledgerOf(walletId)?.release(h.reservation)
        } finally {
            inFlight.remove(walletId)
        }
    }

    // ---- Level 3: sign on the offline signer ----------------------------------------------------------------------

    /**
     * The signer's answer to the request of the reviewed plan. The answer is read and every signature checked first
     * ([SignerWire.readResponse]: one per input and no more, each under the key this phone derives from the xpub, each over
     * the sighash of the transaction this phone froze); a fault is [SendResult.BadAnswer] and changes nothing, the review
     * stands and the same request may be answered again. Then, as for any spend: the coins and the change index are set
     * aside, [SpendBuilder.verifyPlanPayments] compares the signed transaction with the review, the phone's own final check
     * runs on the signed bytes, and [out] sends it through the one broadcast route (a PayMail host included).
     */
    override fun acceptResponse(walletId: String, quote: Quote, response: ByteArray): SendResult {
        val info = infoOf(walletId)
        if (info == null || !signerWallet(info)) return SendResult.Stale
        val plan = frozen[walletId]
        val req = requests[walletId]
        if (plan == null || req == null || req.plan !== plan || plan.quote != quote.untickedForm() || clock() - plan.atMs !in 0..SIGNER_MAX_REVIEW_MS) {
            forget(walletId)
            return SendResult.Stale
        }
        if (plan.quote.oneSourceOnly && !quote.oneSourceTicked) return SendResult.OneSourceNotTicked
        if (plan.quote.hostNotTold && !quote.hostNotToldTicked) return SendResult.HostNotToldNotTicked
        if (plan.quote.heldCoins && !quote.heldTicked) return SendResult.HeldNotTicked
        if (frozenNow(walletId, plan)) { forget(walletId); return SendResult.Stale }
        val ledger = ledgerOf(walletId) ?: return SendResult.Stale
        val xpub = xpubOf(walletId) ?: return SendResult.Stale
        val node = Vault.parseAccountXpub(xpub) ?: return SendResult.Stale
        if (!inFlight.add(walletId)) return SendResult.Stale
        try {
            val signedTx = try {
                SignerWire.readResponse(response, SignerWire.PROFILE_ID, node.pubKey, xpub, req.unsigned, req.coins)
            } catch (e: SignerWireException) {
                return SendResult.BadAnswer(e.problem)
            }
            // a second operator's answer older than the limit is asked again before anything is set aside or sent
            if (clock() - req.askedAtMs !in 0..MAX_REVIEW_MS) {
                val checkCoins = plan.coins.filter { (it.utxo.txidHex to it.utxo.vout.toInt()) !in plan.heldOutpoints }
                    .map { c -> CheckCoin(c.utxo.txidHex, c.utxo.vout.toInt(), c.utxo.valueSats, ledger.address(c.chain, c.index), c.height, ledger.reportersOf(c.utxo.txidHex, c.utxo.vout.toInt())) }
                when (val c = if (checkCoins.isEmpty()) SpendCheckResult.Clear else spendCheck.check(ledger.checkEngine(), checkCoins, ledger.heldTip())) {
                    SpendCheckResult.Clear -> req.askedAtMs = clock()
                    is SpendCheckResult.Refused -> {
                        ledger.markForRecheck(c.coins)
                        forget(walletId)
                        return SendResult.Refused
                    }
                    SpendCheckResult.CannotCheck -> return SendResult.NotSent("A second source could not be asked about these coins just now.")
                    SpendCheckResult.OneSourceOnly ->
                        if (quote.oneSourceTicked) req.askedAtMs = clock()
                        else return SendResult.NotSent("A second source could not be asked about these coins just now.")
                }
            }
            val id = ledger.reserve(plan.outpoints, plan.changeIndex.takeIf { plan.changeSats > 0 }, plan.changeSats,
                -(plan.amountSats + plan.feeSats), plan.payments.size, allowHeld = plan.quote.heldCoins) ?: return SendResult.Stale
            val built = try {
                val coins = plan.coins.map { ExtendedFormat.Coin(it.utxo.valueSats, it.utxo.scriptPubKey) }
                val signed = SpendBuilder.Plan(signedTx, coins, plan.feeSats, plan.changeSats, coins.size)
                SpendBuilder.verifyPlanPayments(node, signed, plan.payments, plan.changeIndex, plan.feeSats,
                    plan.outpoints.map { it.first to it.second.toLong() }.toSet())
                PreBroadcast.check(signed.signedTx, signed.coins)
                ledger.attach(id, signedTx.txidHex())
                Built.Signed(id, signed)
            } catch (e: Exception) {
                ledger.release(id)
                return SendResult.Refused
            }
            forget(walletId)
            return out(ledger, built, plan.offer)
        } finally {
            inFlight.remove(walletId)
        }
    }

    /**
     * What leaves the phone, in this order: the phone's own check of the signed bytes ([PreBroadcast.check], before any
     * request to a host, which would reveal the transaction); for a PayMail payment the host (BEEF route when every
     * input's proof is held, else the raw route); then the wallet's own broadcast, so the payment does not depend on the
     * host. A host that refuses plainly stops it all: nothing is broadcast. A host whose answer is lost does not.
     */
    private fun out(ledger: WalletLedger, built: Built.Signed, offer: PayMailOffer?, keepOnNotSent: Boolean = false): SendResult {
        val tx = built.plan.signedTx
        try {
            PreBroadcast.check(tx, built.plan.coins)
        } catch (e: PreBroadcast.Refused) {
            ledger.release(built.reservation)
            return SendResult.Refused
        }
        if (!ledger.handOver(built.reservation)) return SendResult.Refused
        try {
            return handedOut(ledger, built, offer, keepOnNotSent)
        } finally {
            ledger.settleFlight(built.reservation)
        }
    }

    private fun handedOut(ledger: WalletLedger, built: Built.Signed, offer: PayMailOffer?, keepOnNotSent: Boolean): SendResult {
        val tx = built.plan.signedTx
        var answer: HostAnswer? = null
        if (offer != null && !offer.basic) {
            val host = payMail
            val beef = PaymentBeef.build(tx, ledger::heldProof, ledger::headerAt)
            answer = try {
                host?.submit(offer, tx.txidHex(), tx.toHex(), beef?.let { Hex.encode(it) }) ?: HostAnswer.Lost(false)
            } catch (e: Exception) {
                HostAnswer.Lost(true)
            }
            if (answer is HostAnswer.Rejected) {
                // the host has the signed bytes and may still put them on the network: the coins stay held
                ledger.mayHaveGoneOut(built.reservation)
                return SendResult.HostRejected(answer.said)
            }
        }
        val hostMayHold = answer is HostAnswer.Accepted || (answer is HostAnswer.Lost && answer.mayHold)
        // the P2P host's own answer named this very transaction: it took it and put it on the network first
        val hostNamedOurs = offer != null && !offer.basic && answer is HostAnswer.Accepted && answer.txid == tx.txidHex()
        return broadcastOut(ledger, built, hostConfirmed = offer == null || offer.basic || answer is HostAnswer.Accepted, hostMayHold = hostMayHold,
            hostNamedOurs = hostNamedOurs, keepOnNotSent = keepOnNotSent)
    }

    private fun broadcastOut(
        ledger: WalletLedger, built: Built.Signed, hostConfirmed: Boolean, hostMayHold: Boolean, hostNamedOurs: Boolean, keepOnNotSent: Boolean,
    ): SendResult = try {
        val sent = broadcast(built.plan.signedTx, built.plan.coins)
        // "already known" is only a server's word that it holds it: no node judged the payment, so the coins stay held,
        // unless the recipient's host took this very transaction (named its id) and every operator accepted it or knew it
        if (sent.verdict != null) {
            ledger.mayHaveGoneOut(built.reservation)
            SendResult.MayHaveGoneOut(Broadcaster.said(sent.verdict) ?: "")
        } else if (!sent.judgedByNetwork && !(hostNamedOurs && sent.everyAnswerTaken)) {
            ledger.mayHaveGoneOut(built.reservation)
            SendResult.MayHaveGoneOut("operators only said they already knew the transaction")
        } else {
            ledger.taken(built.reservation)
            SendResult.Sent(sent.txid, sent.judgedByNetwork, hostConfirmed, sent.bridge)
        }
    } catch (e: PreBroadcast.Refused) {
        // a host that took, or may hold, the transaction can put it on the network itself
        if (hostMayHold) {
            ledger.mayHaveGoneOut(built.reservation)
            SendResult.MayHaveGoneOut("")
        } else {
            ledger.release(built.reservation)
            SendResult.Refused
        }
    } catch (e: Broadcaster.Refused) {
        // an operator that refused has the signed bytes, and the recipient's host may too: the coins stay held until a pass settles it
        ledger.mayHaveGoneOut(built.reservation)
        if (hostMayHold) SendResult.MayHaveGoneOut(Broadcaster.said(e.reason) ?: "")
        else SendResult.Rejected(Broadcaster.said(e.reason) ?: "")
    } catch (e: Broadcaster.NotSent) {
        // A host that took, or may hold, the transaction can put it on the network itself.
        if (e.mayHaveGoneOut || hostMayHold) {
            ledger.mayHaveGoneOut(built.reservation)
            SendResult.MayHaveGoneOut(Broadcaster.said(e.message) ?: "")
        } else {
            if (keepOnNotSent) ledger.handBack(built.reservation) else ledger.release(built.reservation)
            SendResult.NotSent(Broadcaster.said(e.message) ?: "")
        }
    } catch (e: Exception) {
        ledger.mayHaveGoneOut(built.reservation)
        SendResult.MayHaveGoneOut("")
    }

    companion object {
        /** A reviewed plan older than this is made again: the second operator's answer would be stale. */
        const val MAX_REVIEW_MS = 5 * 60_000L

        /** A level 2 review waits for the user to fetch the paper and turn the radios off. */
        const val PAPER_MAX_REVIEW_MS = 30 * 60_000L

        /** A signed level 2 transaction (no secret in it) is kept through a short absence from the app, no longer than this. */
        const val ABSENCE_MS = 5 * 60_000L

        /** A level 3 review waits for the user to carry the request to the offline signer and back. */
        const val SIGNER_MAX_REVIEW_MS = 30 * 60_000L

        /**
         * The parent of a coin is sent whole in the request (as hex, so twice its size). A coin whose parent is over 4000
         * bytes is not offered for a signer spend: it would take about 10 frames of the QR loop by itself, and the loop is
         * kept to [MAX_REQUEST_FRAMES] frames of 160 bytes (24000 bytes of request), under two minutes of scanning.
         */
        const val MAX_PARENT_BYTES = 4_000
        const val MAX_REQUEST_FRAMES = 150

        internal fun signFrozen(account: Bip32, f: Frozen): SpendBuilder.Plan =
            SpendBuilder.buildSignedFromPayments(account, f.coins, f.payments, f.changeIndex,
                feePerKb = f.feePerKb, dustThresholdSats = TxBuilder.DUST_SATS - 1)
    }
}
