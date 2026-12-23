// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.FeePolicy
import io.github.rexstarbsv.simplysats.core.data.ReceiveBatch
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.model.AddressEntry
import io.github.rexstarbsv.simplysats.core.model.Seal
import io.github.rexstarbsv.simplysats.core.sweep.SweepBuilder
import io.github.rexstarbsv.simplysats.core.sweep.SweepSender
import io.github.rexstarbsv.simplysats.core.sweep.SweepSession

/** One transaction of the reviewed sweep: what it carries in, its own fee, what it pays and the fresh address (with its seal) it pays. */
data class SweepLine(val inSats: Long, val feeSats: Long, val outSats: Long, val inputCount: Int, val address: String, val seal: Seal?) {
    override fun toString(): String = "SweepLine($inputCount inputs)"
}

/** What one choice would do with the coins found: how many transactions, the total fee, the total paid. [available] is false when the choice cannot be made. */
data class SweepChoice(val mode: SweepBuilder.Mode, val available: Boolean, val txCount: Int, val feeSats: Long, val outSats: Long)

/** A group of coins not swept: [sats] at one old address do not cover the fee of their own transaction. */
data class SweepLeft(val sats: Long, val feeSats: Long)

/**
 * What the review shows for the chosen mode: a line for each transaction, the groups left apart, and the totals of both choices
 * so the user sees the fee of each before confirming.
 */
data class SweepReview(
    val mode: SweepBuilder.Mode,
    val lines: List<SweepLine>,
    val choices: List<SweepChoice>,
    /** Groups that do not cover their own fee (Keep apart): not swept, never merged into another group. */
    val uncovered: List<SweepLeft>,
    /** The old addresses held coins in more than one place, so the choice means something. */
    val groupCount: Int,
) {
    val totalFeeSats: Long get() = lines.sumOf { it.feeSats }
    val totalOutSats: Long get() = lines.sumOf { it.outSats }
    val totalInSats: Long get() = lines.sumOf { it.inSats }
    val inputCount: Int get() = lines.sumOf { it.inputCount }
    val choiceShown: Boolean get() = groupCount > 1

    /** What this sweep leaves at old addresses (groups too small for their fee), and at how many addresses. */
    val remainingSats: Long get() = uncovered.sumOf { it.sats }
    val remainingGroups: Int get() = uncovered.size
    override fun toString(): String = "SweepReview($mode, ${lines.size} transactions)"
}

/** Where a sweep transaction came from, for its automatic History note. */
enum class NoteKind { IMPORT, IMPORT_ELECTRUM, IMPORT_ELECTRUM_OLD, PAPER }

/** Why a transaction of a batch did not go out. */
enum class UnsentWhy {
    REFUSED, CHECK_FAILED, ANSWER_LOST, NO_ROUTE, WAITING,

    /** Not tried, and sending again can never get it out: a refused or failed transaction before it leaves 20 unused addresses in a row. */
    BLOCKED,
}

/** A transaction of the batch that is not out: its place in the list, and why. Only a lost answer or a missing route is cured by sending again. */
data class Unsent(val number: Int, val total: Int, val why: UnsentWhy) {
    val canSendAgain: Boolean get() = why == UnsentWhy.ANSWER_LOST || why == UnsentWhy.NO_ROUTE || why == UnsentWhy.WAITING
}

/**
 * A prepared sweep: the sender with its signed-to-be transactions, the review of it, and the reservation it needs at confirm.
 * [walletId] is the wallet the review was made for: a confirm for another wallet is refused.
 */
internal class Built(
    val sender: SweepSender,
    val review: SweepReview,
    val walletId: String,
    /** The addresses Keep apart claims at the confirm (one for each transaction, even one); null for One payment, which claims nothing. */
    val batch: ReceiveBatch?,
)

internal sealed interface Build {
    class Ok(val built: Built) : Build
    data object NoReceive : Build

    /** No receive address can be given now: the one it would be belongs to a sweep that has not confirmed. */
    data object Waiting : Build

    /** No receive address can be given now: the restore check of this wallet has not completed. [running]: it is running now. */
    class ScanWait(val running: Boolean) : Build
    class TooSmall(val totalSats: Long, val feeSats: Long) : Build
}

/**
 * Plans the sweep of [inputs] in the mode asked, and in the other to show both; takes the destination addresses (the current
 * receive address for one transaction, [Services.addresses] peeked fresh ones for several); builds the sender. A mode that
 * cannot be made (every group too small for its own fee) is shown as unavailable and the other is taken instead. Nothing is
 * moved or reserved here.
 */
internal fun buildSweep(s: Services, wid: String, session: SweepSession, inputs: List<SweepBuilder.Input>, want: SweepBuilder.Mode): Build {
    val version = session.chain.addressVersion
    fun planOf(m: SweepBuilder.Mode): SweepBuilder.Plan? = try { SweepBuilder.plan(inputs, m) } catch (e: SweepBuilder.TooSmall) { null }
    val one = planOf(SweepBuilder.Mode.ONE_PAYMENT)
    // Keep apart is one round: every destination is a receive address of this wallet in a row, all paid by this batch
    var apartBatch: ReceiveBatch? = null
    val apart = planOf(SweepBuilder.Mode.KEEP_APART)?.let { p ->
        // a group whose coins an earlier, aged-out sweep was to take is paid to that same address again
        val lapsed = s.addresses.lapsedHolds(wid)
        val wanted = p.parts.map { part -> val keys = part.inputs.map { "${it.utxo.txidHex}:${it.utxo.vout}" }.toSet(); lapsed.entries.firstOrNull { e -> e.value.any { it in keys } }?.key }
        val prefer = wanted.filterNotNull().toSet()
        s.addresses.peekReceive(wid, p.parts.size, prefer)?.also { apartBatch = it }?.let { b ->
            val slots = arrayOfNulls<SweepBuilder.Part>(p.parts.size)
            val rest = ArrayList<SweepBuilder.Part>()
            p.parts.forEachIndexed { n, part ->
                val at = wanted[n]?.let { w -> b.entries.indexOfFirst { it.index == w } } ?: -1
                if (at >= 0 && slots[at] == null) slots[at] = part else rest += part
            }
            val queue = rest.iterator()
            SweepBuilder.Plan(p.mode, slots.map { it ?: queue.next() }, p.uncovered)
        }
    }
    val choices = listOf(SweepBuilder.Mode.KEEP_APART to apart, SweepBuilder.Mode.ONE_PAYMENT to one).map { (m, p) ->
        SweepChoice(m, p != null, p?.parts?.size ?: 0, p?.feeSats ?: 0, p?.outputSats ?: 0)
    }
    val chosen = (if (want == SweepBuilder.Mode.KEEP_APART) apart ?: one else one ?: apart)
        ?: return try { SweepBuilder.estimate(inputs); Build.NoReceive } catch (e: SweepBuilder.TooSmall) { Build.TooSmall(e.totalSats, e.feeSats) }
    val apartChosen = chosen.mode == SweepBuilder.Mode.KEEP_APART
    val batch: ReceiveBatch? = if (apartChosen) apartBatch else null
    val entries: List<AddressEntry> = (batch?.entries ?: s.addresses.receiveAddress(wid)?.let { listOf(it) })
        ?: return if (s.addresses.gap(wid).scanWait) Build.ScanWait(runCatching { s.ledger.status(wid).running }.getOrDefault(false))
            else if (s.addresses.gap(wid).waiting) Build.Waiting else Build.NoReceive
    if (entries.size != chosen.parts.size) return Build.NoReceive
    val dests = entries.map { Address.scriptForP2pkhAddress(it.address, version) ?: return Build.NoReceive }
    val sender = if (batch != null) SweepSender(session, chosen, dests, entries.map { it.index.toLong() }, batch.usedBefore) else SweepSender(session, chosen, dests)
    val lines = chosen.parts.mapIndexed { i, p ->
        SweepLine(p.estimate.totalSats, p.estimate.feeSats, p.estimate.outputSats, p.estimate.inputCount, entries[i].address, entries[i].seal)
    }
    val review = SweepReview(chosen.mode, lines, choices, chosen.uncovered.map { SweepLeft(it.totalSats, it.feeSats) }, SweepBuilder.groups(inputs).size)
    return Build.Ok(Built(sender, review, wid, batch))
}

/** The places of the batch that went out or may have (a lost answer), with the id and old coins of each, for the ledger. */
internal fun BatchRead.out(sender: SweepSender): List<io.github.rexstarbsv.simplysats.core.data.BatchOut> = results.mapIndexedNotNull { i, r ->
    val id = (r as? SweepSender.Result.Sent)?.txid ?: (r as? SweepSender.Result.NotSeen)?.txid ?: sender.handedTxid(i)
    id?.let { io.github.rexstarbsv.simplysats.core.data.BatchOut(i, it, sender.spendsOf(i)) }
}

/** The places that certainly did not go and will not: refused or failed the final check, or nothing was sent at all. */
internal fun BatchRead.notOut(all: Boolean): List<Int> = results.indices.filter {
    !handed[it] && (all && results[it] !is SweepSender.Result.Sent && results[it] !is SweepSender.Result.NotSeen ||
        results[it] == SweepSender.Result.Rejected || results[it] == SweepSender.Result.CheckFailed)
}

/** The result of the sends of a batch, read for the screen. */
internal class BatchRead(val results: List<SweepSender.Result>, sender: SweepSender? = null) {
    private val could: List<Boolean>? = sender?.canStillSend(results)

    val sent: List<String> = results.filterIsInstance<SweepSender.Result.Sent>().map { it.txid }
    val notSeen: List<String> = results.filterIsInstance<SweepSender.Result.NotSeen>().map { it.txid }
    /** Whether the transaction at each place was ever handed to the network with a possibly-out answer: its hold ends only by proof, never by a later failed try. */
    val handed: List<Boolean> = results.indices.map { sender?.handedTxid(it) != null }

    val allSent: Boolean get() = sent.size == results.size

    /** Each transaction that is not out, with its place in the batch and why. */
    val unsent: List<Unsent> = results.mapIndexedNotNull { i, r ->
        when (r) {
            is SweepSender.Result.Sent -> null
            is SweepSender.Result.NotSeen -> Unsent(i + 1, results.size, UnsentWhy.ANSWER_LOST)
            SweepSender.Result.Rejected -> Unsent(i + 1, results.size, UnsentWhy.REFUSED)
            SweepSender.Result.CheckFailed -> Unsent(i + 1, results.size, UnsentWhy.CHECK_FAILED)
            SweepSender.Result.NoRoute -> Unsent(i + 1, results.size, UnsentWhy.NO_ROUTE)
            SweepSender.Result.Waiting -> Unsent(i + 1, results.size, if (could?.getOrNull(i) == false) UnsentWhy.BLOCKED else UnsentWhy.WAITING)
        }
    }
    val anyOut: Boolean get() = sent.isNotEmpty() || notSeen.isNotEmpty() || handed.any { it }

    /** The first failure that is not a lost answer, as the error to show. */
    val error: SweepError? = results.firstNotNullOfOrNull {
        when (it) {
            SweepSender.Result.Rejected -> SweepError.REJECTED
            SweepSender.Result.CheckFailed -> SweepError.CHECK_FAILED
            SweepSender.Result.NoRoute -> SweepError.NO_ROUTE
            else -> null
        }
    }
}

internal fun feeWarning(feeSats: Long, totalSats: Long): Long? =
    (FeePolicy.shareWarning(feeSats, totalSats) as? FeePolicy.ShareWarning.Percent)?.percent
